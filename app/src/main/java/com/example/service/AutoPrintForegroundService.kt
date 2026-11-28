package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.CloudSyncException
import com.example.data.PrintRepository
import com.example.model.CloudSyncStatus
import com.example.model.JobStatus
import com.example.printer.PrintJobExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AutoPrintForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repository: PrintRepository
    private var monitorJob: Job? = null
    private var pollJob: Job? = null
    private var printedCount = 0

    override fun onCreate() {
        super.onCreate()
        repository = PrintRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBridge()
            return START_NOT_STICKY
        }

        val notification = buildNotification("In ascolto coda CITAQ H10-3...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        _isRunning.value = true
        startMonitoring()
        startCloudPolling()
        return START_STICKY
    }

    private fun startMonitoring() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            combine(
                repository.observePrinterConfig(),
                repository.observePrintJobs()
            ) { config, jobs ->
                Pair(config, jobs)
            }
                .catch { error ->
                    Log.w(TAG, "Queue listener error: ${error.message}")
                }
                .collect { (config, jobs) ->
                    if (!config.autoPrintEnabled) return@collect
                    val pendingJobs = jobs
                        .filter { it.resolvedStatus == JobStatus.PENDING && it.id.isNotBlank() }
                        .sortedBy { it.createdAtMillis }

                    // Sequential execution: print -> ack one by one in FIFO order
                    for (job in pendingJobs) {
                        val execResult = PrintJobExecutor.processPendingJob(
                            context = applicationContext,
                            repository = repository,
                            config = config,
                            job = job
                        )
                        if (execResult != null) {
                            if (execResult.success) {
                                printedCount++
                                updateNotification("Stampato '${job.title}' (${execResult.transportLabel}) • Tot: $printedCount")
                            } else {
                                updateNotification("Errore stampa '${job.title}': ${execResult.message}")
                            }
                        }
                    }
                }
        }
    }

    private fun startCloudPolling() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            while (isActive) {
                val cfg = try {
                    repository.getPrinterConfig()
                } catch (_: Exception) {
                    null
                }
                var nextDelayMs = (cfg?.cloudPollIntervalSec ?: 10L).coerceIn(2L, 300L) * 1000L

                if (cfg != null && cfg.cloudPollEnabled && cfg.cloudEndpointUrl.isNotBlank()) {
                    val syncRes = repository.syncFromCloudEndpoint()
                    syncRes.fold(
                        onSuccess = { added ->
                            val msg = if (added > 0) {
                                "Ricevuti $added nuovi ordini da Pizz'Orto!"
                            } else {
                                "Connesso a Pizz'Orto • Nessun nuovo ordine."
                            }
                            _cloudStatus.value = CloudSyncStatus(
                                lastSyncMillis = System.currentTimeMillis(),
                                lastMessage = msg,
                                isError = false,
                                pulledCount = added
                            )
                        },
                        onFailure = { err ->
                            val cloudErr = err as? CloudSyncException
                            val msg = cloudErr?.message ?: "Errore Cloud: ${err.message ?: "Connessione fallita"}"
                            if (cloudErr?.isAuthFailure == true) {
                                repository.savePrinterConfig(cfg.copy(cloudPollEnabled = false))
                                _cloudStatus.value = CloudSyncStatus(
                                    lastSyncMillis = System.currentTimeMillis(),
                                    lastMessage = msg,
                                    isError = true,
                                    authPaused = true
                                )
                                updateNotification("Errore 401: verifica chiave X-POS-Key")
                            } else {
                                val retryAfterSec = cloudErr?.retryAfterSeconds
                                val backoffUntil = if (retryAfterSec != null) {
                                    nextDelayMs = retryAfterSec * 1000L
                                    System.currentTimeMillis() + nextDelayMs
                                } else {
                                    0L
                                }
                                _cloudStatus.value = CloudSyncStatus(
                                    lastSyncMillis = System.currentTimeMillis(),
                                    lastMessage = msg,
                                    isError = true,
                                    backoffUntilMillis = backoffUntil
                                )
                            }
                        }
                    )
                }
                delay(nextDelayMs)
            }
        }
    }

    private fun stopBridge() {
        monitorJob?.cancel()
        pollJob?.cancel()
        _isRunning.value = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        _isRunning.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openPending = PendingIntent.getActivity(this, 0, openIntent, piFlags)

        val stopIntent = Intent(this, AutoPrintForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(this, 1, stopIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Ferma", stopPending)
            .build()
    }

    companion object {
        private const val TAG = "AutoPrintService"
        private const val CHANNEL_ID = "citaq_autoprint_channel"
        private const val NOTIFICATION_ID = 4103
        private const val ACTION_STOP = "com.aistudio.citaqprint.ACTION_STOP_BRIDGE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _cloudStatus = MutableStateFlow<CloudSyncStatus?>(null)
        val cloudStatus: StateFlow<CloudSyncStatus?> = _cloudStatus.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, AutoPrintForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AutoPrintForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
