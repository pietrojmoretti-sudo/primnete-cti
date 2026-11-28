package com.example.portal

import android.util.Log
import com.example.model.JobSource
import com.example.model.JobType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

class LocalWebPortalServer(
    private val port: Int = DEFAULT_PORT,
    private val apiKeyProvider: () -> String,
    private val onPrintRequest: suspend (
        title: String,
        content: String,
        jobType: JobType,
        copies: Long,
        cutPaper: Boolean,
        qrPayload: String?,
        remoteJobId: String?
    ) -> Result<String>,
    private val statusProvider: () -> JSONObject
) {
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null

    val isRunning: Boolean
        get() = serverJob?.isActive == true && serverSocket?.isClosed == false

    fun start(scope: CoroutineScope): Result<Int> {
        if (isRunning) return Result.success(port)
        return try {
            val socket = ServerSocket(port)
            serverSocket = socket
            serverJob = scope.launch(Dispatchers.IO) {
                while (isActive && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        launch(Dispatchers.IO) {
                            handleClient(client)
                        }
                    } catch (e: Exception) {
                        if (isActive && !socket.isClosed) {
                            Log.w(TAG, "Accept error: ${e.message}")
                        }
                    }
                }
            }
            Result.success(port)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start local portal server on port $port", e)
            Result.failure(e)
        }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private suspend fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 5000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val headerBytes = ByteArrayOutputStream()
            var prev3 = 0
            var prev2 = 0
            var prev1 = 0
            var totalRead = 0
            while (totalRead < 16384) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                totalRead++
                if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                    break
                }
                prev3 = prev2
                prev2 = prev1
                prev1 = b
            }

            val rawHeaders = headerBytes.toString(Charsets.UTF_8.name())
            val lines = rawHeaders.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase() ?: "GET"
            val path = parts.getOrNull(1)?.substringBefore("?") ?: "/"

            var contentLength = 0
            val headerMap = mutableMapOf<String, String>()
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim().lowercase()
                    val value = line.substring(idx + 1).trim()
                    headerMap[key] = value
                    if (key == "content-length") {
                        contentLength = value.toIntOrNull()?.coerceIn(0, 65536) ?: 0
                    }
                }
            }

            val bodyString = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var readCount = 0
                while (readCount < contentLength) {
                    val r = input.read(buf, readCount, contentLength - readCount)
                    if (r <= 0) break
                    readCount += r
                }
                String(buf, 0, readCount, Charsets.UTF_8)
            } else {
                ""
            }

            when {
                method == "OPTIONS" -> {
                    writeResponse(output, 204, "text/plain; charset=utf-8", "")
                }

                method == "GET" && (path == "/" || path == "/index.html") -> {
                    writeResponse(output, 200, "text/html; charset=utf-8", buildLanPortalHtml())
                }

                method == "GET" && path == "/api/status" -> {
                    val statusJson = statusProvider().apply {
                        put("portalSource", JobSource.LAN_WEBHOOK.wire)
                    }
                    writeResponse(output, 200, "application/json; charset=utf-8", statusJson.toString())
                }

                method == "POST" && path == "/api/print" -> {
                    val expectedKey = apiKeyProvider().trim()
                    if (expectedKey.isNotEmpty()) {
                        val providedKey = headerMap["x-pos-key"]
                            ?: headerMap["authorization"]?.removePrefix("Bearer ")?.trim()
                        if (providedKey != expectedKey) {
                            writeResponse(
                                output,
                                401,
                                "application/json; charset=utf-8",
                                """{"ok":false,"error":"Chiave X-POS-Key non valida"}"""
                            )
                            return
                        }
                    }

                    try {
                        val json = JSONObject(bodyString)
                        val title = json.optString("title", "Consuntivo Pizz'Orto").ifBlank { "Consuntivo Pizz'Orto" }
                        val content = json.optString("content", "")
                        if (content.isBlank()) {
                            writeResponse(
                                output,
                                400,
                                "application/json; charset=utf-8",
                                """{"ok":false,"error":"Il campo 'content' è obbligatorio"}"""
                            )
                            return
                        }
                        val jobType = JobType.fromWire(json.optString("jobType", "text"))
                        val copies = json.optLong("copies", 1L).coerceIn(1L, 5L)
                        val cutPaper = json.optBoolean("cutPaper", true)
                        val qrPayload = json.optString("qrPayload", "").takeIf { it.isNotBlank() }
                        val remoteJobId = json.optString("jobId", "").takeIf { it.isNotBlank() }

                        val result = onPrintRequest(
                            title, content, jobType, copies, cutPaper, qrPayload, remoteJobId
                        )
                        result.fold(
                            onSuccess = { jobId ->
                                val okJson = JSONObject().apply {
                                    put("ok", true)
                                    put("jobId", jobId)
                                    put("status", "queued")
                                }
                                writeResponse(output, 200, "application/json; charset=utf-8", okJson.toString())
                            },
                            onFailure = { err ->
                                val errJson = JSONObject().apply {
                                    put("ok", false)
                                    put("error", err.message ?: "Errore accodamento stampa")
                                }
                                writeResponse(output, 500, "application/json; charset=utf-8", errJson.toString())
                            }
                        )
                    } catch (e: Exception) {
                        val errJson = JSONObject().apply {
                            put("ok", false)
                            put("error", "JSON non valido: ${e.message}")
                        }
                        writeResponse(output, 400, "application/json; charset=utf-8", errJson.toString())
                    }
                }

                else -> {
                    writeResponse(
                        output,
                        404,
                        "application/json; charset=utf-8",
                        """{"ok":false,"error":"Endpoint non trovato"}"""
                    )
                }
            }
        }
    }

    private fun writeResponse(
        output: java.io.OutputStream,
        statusCode: Int,
        contentType: String,
        body: String
    ) {
        val statusText = when (statusCode) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Internal Server Error"
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type, X-POS-Key, Authorization\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        if (bodyBytes.isNotEmpty()) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    private fun buildLanPortalHtml(): String = """
        <!doctype html>
        <html lang="it">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>CITAQ H10-3 • Portale Stampa Pizz'Orto</title>
          <style>
            :root { color-scheme: dark; }
            body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#070b14; color:#f8fafc; padding:24px; }
            .wrap { max-width: 720px; margin: 0 auto; background:#0f172a; border:1px solid #1e293b; border-radius:16px; padding:24px; }
            h1 { margin:0 0 6px; font-size:22px; color:#38bdf8; }
            p.sub { margin:0 0 20px; color:#94a3b8; font-size:14px; }
            label { display:block; font-size:13px; font-weight:600; color:#cbd5e1; margin:14px 0 6px; }
            input, select, textarea { width:100%; box-sizing:border-box; padding:11px 12px; border-radius:10px; border:1px solid #334155; background:#1e293b; color:#f8fafc; font-size:14px; }
            textarea { min-height: 200px; font-family: ui-monospace, monospace; }
            .row { display:grid; grid-template-columns: 1fr 1fr; gap:12px; }
            button { margin-top:20px; width:100%; padding:14px; border:none; border-radius:12px; background:#0ea5e9; color:#070b14; font-weight:700; font-size:15px; cursor:pointer; }
            .status { margin-top:14px; padding:12px; border-radius:10px; font-size:13px; display:none; }
            .ok { display:block; background:#064e3b; color:#d1fae5; }
            .err { display:block; background:#7f1d1d; color:#fee2e2; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <h1>CITAQ H10-3 • Portale Stampa 80mm</h1>
            <p class="sub">Invia consuntivi laboratorio o comande alla stampante seriale da 80 mm (Android 5.1).</p>
            <label>Titolo Stampa</label>
            <input id="title" value="Consuntivo Laboratorio Pizz'Orto" />
            <div class="row">
              <div>
                <label>Formato Stampa</label>
                <select id="jobType">
                  <option value="text" selected>Consuntivo / Testo</option>
                  <option value="receipt">Scontrino 80mm</option>
                  <option value="kitchen_order">Comanda Cucina (Testo Grande)</option>
                </select>
              </div>
              <div>
                <label>Copie</label>
                <input id="copies" type="number" min="1" max="5" value="1" />
              </div>
            </div>
            <label>Chiave X-POS-Key (se configurata sul POS)</label>
            <input id="apiKey" placeholder="Opzionale" />
            <label>Contenuto Ricevuta (48 colonne per riga)</label>
            <textarea id="content">CONSUNTIVO PRODUZIONE LABORATORIO
Ritiro 30 novembre 2026
Ambito: Tutte le Sedi (Cesate · Garbagnate · Arese)
Stato: Finestra cuscinetto 18:00-19:00
Totale ordini confermati: 0 | Pezzi totali: 0</textarea>
            <button onclick="sendPrint()">Stampa su CITAQ H10-3</button>
            <div id="msg" class="status"></div>
          </div>
          <script>
            async function sendPrint() {
              const msg = document.getElementById('msg');
              msg.className = 'status';
              msg.textContent = 'Invio in corso...';
              msg.style.display = 'block';
              const headers = { 'Content-Type': 'application/json' };
              const key = document.getElementById('apiKey').value.trim();
              if (key) headers['X-POS-Key'] = key;
              try {
                const res = await fetch('/api/print', {
                  method: 'POST',
                  headers,
                  body: JSON.stringify({
                    title: document.getElementById('title').value,
                    jobType: document.getElementById('jobType').value,
                    copies: parseInt(document.getElementById('copies').value || '1', 10),
                    content: document.getElementById('content').value,
                    cutPaper: true
                  })
                });
                const data = await res.json();
                if (data.ok) {
                  msg.className = 'status ok';
                  msg.textContent = 'Stampa inviata al terminale CITAQ H10-3 (Job ID: ' + data.jobId + ')';
                } else {
                  msg.className = 'status err';
                  msg.textContent = 'Errore: ' + (data.error || 'Richiesta rifiutata');
                }
              } catch (e) {
                msg.className = 'status err';
                msg.textContent = 'Errore di rete: ' + e.message;
              }
            }
          </script>
        </body>
        </html>
    """.trimIndent()

    companion object {
        private const val TAG = "LocalWebPortalServer"
        const val DEFAULT_PORT = 8088

        fun getLocalIpAddress(): String {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                interfaces
                    .filter { !it.isLoopback && it.isUp }
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    ?.hostAddress ?: "127.0.0.1"
            } catch (_: Exception) {
                "127.0.0.1"
            }
        }
    }
}
