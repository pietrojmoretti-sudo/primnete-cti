package com.example.data

import android.util.Log
import com.example.model.JobType
import com.example.model.PrinterConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RemotePrintPayload(
    val remoteJobId: String,
    val title: String,
    val content: String,
    val jobType: JobType,
    val copies: Long,
    val cutPaper: Boolean,
    val qrPayload: String?
)

class CloudSyncException(
    val httpCode: Int? = null,
    val retryAfterSeconds: Long? = null,
    val isAuthFailure: Boolean = false,
    override val message: String
) : Exception(message)

class CloudPrintSyncClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun fetchPendingJobs(config: PrinterConfig): Result<List<RemotePrintPayload>> =
        withContext(Dispatchers.IO) {
            val url = resolveQueueUrl(config)
                ?: return@withContext Result.failure(
                    CloudSyncException(message = "URL Endpoint Cloud mancante.")
                )
            try {
                val requestBuilder = Request.Builder()
                    .url(url)
                    .addHeader("Accept", "application/json")
                    .get()
                val key = config.cloudApiKey.trim()
                if (key.isNotEmpty()) {
                    requestBuilder.addHeader("X-POS-Key", key)
                    requestBuilder.addHeader("Authorization", "Bearer $key")
                }
                client.newCall(requestBuilder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            buildHttpError(
                                code = response.code,
                                retryAfterHeader = response.header("Retry-After"),
                                bodyStr = bodyStr
                            )
                        )
                    }
                    if (bodyStr.isBlank()) {
                        return@withContext Result.success(emptyList())
                    }
                    Result.success(parseFlexibleJobsJson(bodyStr))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cloud fetch failed: ${e.message}")
                Result.failure(
                    CloudSyncException(
                        message = e.message ?: "Errore di rete verso Pizz'Orto"
                    )
                )
            }
        }

    suspend fun acknowledgeJob(
        config: PrinterConfig,
        remoteJobId: String,
        printed: Boolean,
        printedAtMillis: Long = System.currentTimeMillis(),
        errorMessage: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val ackUrl = resolveAckUrl(config)
            ?: return@withContext Result.failure(
                CloudSyncException(message = "URL ACK Cloud mancante.")
            )
        try {
            val payload = JSONObject().apply {
                put("jobId", remoteJobId)
                put("status", if (printed) "printed" else "failed")
                if (printed) {
                    put("printedAt", printedAtMillis)
                } else {
                    put(
                        "errorMessage",
                        (errorMessage ?: "Errore stampa sconosciuto").trim().take(1000)
                    )
                }
            }
            val body = payload.toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val reqBuilder = Request.Builder()
                .url(ackUrl)
                .addHeader("Accept", "application/json")
                .post(body)
            val key = config.cloudApiKey.trim()
            if (key.isNotEmpty()) {
                reqBuilder.addHeader("X-POS-Key", key)
                reqBuilder.addHeader("Authorization", "Bearer $key")
            }
            client.newCall(reqBuilder.build()).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        buildHttpError(
                            code = response.code,
                            retryAfterHeader = response.header("Retry-After"),
                            bodyStr = respBody
                        )
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ack failed for $remoteJobId: ${e.message}")
            Result.failure(
                CloudSyncException(
                    message = e.message ?: "Invio ACK fallito"
                )
            )
        }
    }

    private fun buildHttpError(
        code: Int,
        retryAfterHeader: String?,
        bodyStr: String
    ): CloudSyncException {
        return when (code) {
            401 -> CloudSyncException(
                httpCode = 401,
                isAuthFailure = true,
                message = "Chiave X-POS-Key mancante o errata (401). Polling messo in pausa per evitare il blocco IP."
            )

            429 -> {
                val retrySec = retryAfterHeader?.trim()?.toLongOrNull()?.coerceIn(10L, 600L) ?: 60L
                CloudSyncException(
                    httpCode = 429,
                    retryAfterSeconds = retrySec,
                    message = "Troppi tentativi dal POS (429). Attesa automatica di ${retrySec}s (Retry-After)."
                )
            }

            503 -> CloudSyncException(
                httpCode = 503,
                retryAfterSeconds = 60L,
                message = "Chiave POS_PRINT_API_KEY non ancora configurata sul server Pizz'Orto (503)."
            )

            else -> CloudSyncException(
                httpCode = code,
                message = "HTTP $code: ${bodyStr.take(140)}"
            )
        }
    }

    private fun resolveQueueUrl(config: PrinterConfig): String? {
        val raw = config.cloudEndpointUrl.trim().trimEnd('/')
        if (raw.isBlank()) return null
        return if (raw.contains("/api/")) {
            raw
        } else {
            "$raw/api/pos/print-queue"
        }
    }

    private fun resolveAckUrl(config: PrinterConfig): String? {
        val explicit = config.cloudAckUrl.trim()
        if (explicit.isNotBlank()) return explicit
        val queueUrl = resolveQueueUrl(config)?.substringBefore("?") ?: return null
        return if (queueUrl.endsWith("/")) "${queueUrl}ack" else "$queueUrl/ack"
    }

    private fun parseFlexibleJobsJson(raw: String): List<RemotePrintPayload> {
        val trimmed = raw.trim()
        val array = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val obj = JSONObject(trimmed)
                when {
                    obj.has("jobs") -> obj.optJSONArray("jobs") ?: JSONArray()
                    obj.has("items") -> obj.optJSONArray("items") ?: JSONArray()
                    obj.has("data") && obj.opt("data") is JSONArray -> obj.getJSONArray("data")
                    obj.has("content") -> JSONArray().put(obj)
                    else -> JSONArray()
                }
            }
            else -> JSONArray()
        }

        val results = mutableListOf<RemotePrintPayload>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val content = item.optString("content", "").trim()
            if (content.isEmpty()) continue
            val remoteId = item.optString("id", "").ifBlank {
                item.optString("jobId", "").ifBlank {
                    "hash_${(item.optString("title") + content).hashCode()}"
                }
            }
            val title = item.optString("title", "Ordine Pizz'Orto").ifBlank { "Ordine Pizz'Orto" }
            val jobType = JobType.fromWire(item.optString("jobType", "text"))
            val copies = item.optLong("copies", 1L).coerceIn(1L, 10L)
            val cutPaper = item.optBoolean("cutPaper", true)
            val qr = if (item.isNull("qrPayload")) {
                null
            } else {
                item.optString("qrPayload", "").takeIf { it.isNotBlank() && it != "null" }
            }

            results.add(
                RemotePrintPayload(
                    remoteJobId = remoteId,
                    title = title.take(120),
                    content = content.take(16000),
                    jobType = jobType,
                    copies = copies,
                    cutPaper = cutPaper,
                    qrPayload = qr?.take(500)
                )
            )
        }
        return results
    }

    private companion object {
        const val TAG = "CloudPrintSyncClient"
    }
}
