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

class CloudPrintSyncClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    suspend fun fetchPendingJobs(config: PrinterConfig): Result<List<RemotePrintPayload>> =
        withContext(Dispatchers.IO) {
            val url = config.cloudEndpointUrl.trim()
            if (url.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("URL Endpoint Cloud mancante."))
            }
            try {
                val requestBuilder = Request.Builder().url(url).get()
                if (config.cloudApiKey.isNotBlank()) {
                    requestBuilder.addHeader("X-POS-Key", config.cloudApiKey.trim())
                    requestBuilder.addHeader("Authorization", "Bearer ${config.cloudApiKey.trim()}")
                }
                client.newCall(requestBuilder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("HTTP ${response.code}: ${bodyStr.take(120)}")
                        )
                    }
                    if (bodyStr.isBlank()) {
                        return@withContext Result.success(emptyList())
                    }
                    Result.success(parseFlexibleJobsJson(bodyStr))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cloud fetch failed: ${e.message}")
                Result.failure(e)
            }
        }

    suspend fun acknowledgeJob(
        config: PrinterConfig,
        remoteJobId: String,
        printed: Boolean,
        errorMessage: String? = null
    ) = withContext(Dispatchers.IO) {
        val ackUrl = resolveAckUrl(config) ?: return@withContext
        try {
            val payload = JSONObject().apply {
                put("jobId", remoteJobId)
                put("status", if (printed) "printed" else "failed")
                put("printedAt", System.currentTimeMillis())
                if (!errorMessage.isNullOrBlank()) {
                    put("errorMessage", errorMessage.take(300))
                }
            }
            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val reqBuilder = Request.Builder().url(ackUrl).post(body)
            if (config.cloudApiKey.isNotBlank()) {
                reqBuilder.addHeader("X-POS-Key", config.cloudApiKey.trim())
                reqBuilder.addHeader("Authorization", "Bearer ${config.cloudApiKey.trim()}")
            }
            client.newCall(reqBuilder.build()).execute().close()
        } catch (e: Exception) {
            Log.w(TAG, "Ack failed for $remoteJobId: ${e.message}")
        }
    }

    private fun resolveAckUrl(config: PrinterConfig): String? {
        val explicit = config.cloudAckUrl.trim()
        if (explicit.isNotBlank()) return explicit
        val base = config.cloudEndpointUrl.trim().substringBefore("?")
        if (base.isBlank()) return null
        return if (base.endsWith("/")) "${base}ack" else "$base/ack"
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
            val copies = item.optLong("copies", 1L).coerceIn(1L, 5L)
            val cutPaper = item.optBoolean("cutPaper", true)
            val qr = item.optString("qrPayload", "").takeIf { it.isNotBlank() }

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
