package com.example.viewmodel

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CloudSyncException
import com.example.data.PrintRepository
import com.example.model.CloudSyncStatus
import com.example.model.JobSource
import com.example.model.JobStatus
import com.example.model.JobType
import com.example.model.PrintExecutionResult
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import com.example.model.SerialPortProbe
import com.example.model.UiState
import com.example.portal.LocalWebPortalServer
import com.example.printer.CitaqPrinterDriver
import com.example.printer.EscPosBuilder
import com.example.printer.PrintJobExecutor
import com.example.service.AutoPrintForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

class PrintDashboardViewModel(
    private val repository: PrintRepository,
    appContext: Context
) : ViewModel() {

    private val context = appContext.applicationContext

    val printerConfigState: StateFlow<UiState<PrinterConfig>> = repository.observePrinterConfig()
        .map<PrinterConfig, UiState<PrinterConfig>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing config", error)
            emit(UiState.Error(error.message ?: "Errore caricamento configurazione"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val jobsState: StateFlow<UiState<List<PrintJob>>> = repository.observePrintJobs()
        .map<List<PrintJob>, UiState<List<PrintJob>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing jobs", error)
            emit(UiState.Error(error.message ?: "Errore caricamento coda stampe"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _serialPorts = MutableStateFlow<List<SerialPortProbe>>(emptyList())
    val serialPorts: StateFlow<List<SerialPortProbe>> = _serialPorts.asStateFlow()

    private val _usbDevices = MutableStateFlow<List<UsbDevice>>(emptyList())
    val usbDevices: StateFlow<List<UsbDevice>> = _usbDevices.asStateFlow()

    private val _lanServerRunning = MutableStateFlow(false)
    val lanServerRunning: StateFlow<Boolean> = _lanServerRunning.asStateFlow()

    private val _lanPortalUrl = MutableStateFlow(
        "http://${LocalWebPortalServer.getLocalIpAddress()}:${LocalWebPortalServer.DEFAULT_PORT}"
    )
    val lanPortalUrl: StateFlow<String> = _lanPortalUrl.asStateFlow()

    private val _cloudSyncStatus = MutableStateFlow(CloudSyncStatus())
    val cloudSyncStatus: StateFlow<CloudSyncStatus> = _cloudSyncStatus.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _previewReceipt = MutableStateFlow<Pair<PrintJob, String>?>(null)
    val previewReceipt: StateFlow<Pair<PrintJob, String>?> = _previewReceipt.asStateFlow()

    val lastExecution: StateFlow<PrintExecutionResult?> = PrintJobExecutor.lastExecution
    val foregroundServiceRunning: StateFlow<Boolean> = AutoPrintForegroundService.isRunning

    private val localWebPortalServer = LocalWebPortalServer(
        port = LocalWebPortalServer.DEFAULT_PORT,
        apiKeyProvider = { currentConfigOrDefault().cloudApiKey },
        onPrintRequest = { title, content, jobType, copies, cutPaper, qrPayload, remoteJobId ->
            repository.enqueuePrintJob(
                title = title,
                content = content,
                jobType = jobType,
                source = JobSource.LAN_WEBHOOK,
                copies = copies,
                cutPaper = cutPaper,
                qrPayload = qrPayload,
                remoteJobId = remoteJobId
            )
        },
        statusProvider = {
            val cfg = currentConfigOrDefault()
            val jobs = (jobsState.value as? UiState.Success)?.data.orEmpty()
            JSONObject().apply {
                put("model", cfg.model)
                put("deviceName", cfg.deviceName)
                put("transport", cfg.transportType)
                put("serialPort", cfg.serialPort)
                put("baudRate", cfg.baudRate)
                put("paperWidthMm", cfg.paperWidthMm)
                put("autoPrintEnabled", cfg.autoPrintEnabled)
                put("pendingCount", jobs.count { it.resolvedStatus == JobStatus.PENDING })
                put("printedCount", jobs.count { it.resolvedStatus == JobStatus.PRINTED })
            }
        }
    )

    init {
        scanHardwareInterfaces()
        observeAndAutoPrintInForeground()
        startForegroundCloudPolling()
        observeServiceCloudStatus()
    }

    private fun observeServiceCloudStatus() {
        viewModelScope.launch {
            AutoPrintForegroundService.cloudStatus.collect { serviceStatus ->
                if (serviceStatus != null && AutoPrintForegroundService.isRunning.value) {
                    _cloudSyncStatus.value = serviceStatus
                }
            }
        }
    }

    private fun observeAndAutoPrintInForeground() {
        viewModelScope.launch {
            combine(printerConfigState, jobsState) { cfgState, jobListState ->
                Pair(cfgState, jobListState)
            }.collect { (cfgState, jobListState) ->
                if (AutoPrintForegroundService.isRunning.value) return@collect
                val config = (cfgState as? UiState.Success)?.data ?: return@collect
                if (!config.autoPrintEnabled) return@collect
                val jobs = (jobListState as? UiState.Success)?.data ?: return@collect

                val pending = jobs
                    .filter { it.resolvedStatus == JobStatus.PENDING && it.id.isNotBlank() }
                    .sortedBy { it.createdAtMillis }

                // Sequential print -> ack one by one
                for (job in pending) {
                    val exec = PrintJobExecutor.processPendingJob(
                        context = context,
                        repository = repository,
                        config = config,
                        job = job
                    )
                    if (exec != null && !exec.success) {
                        _snackbarMessage.value = exec.message
                    }
                }
            }
        }
    }

    private fun startForegroundCloudPolling() {
        viewModelScope.launch {
            while (isActive) {
                val cfg = currentConfigOrDefault()
                var delayMs = cfg.cloudPollIntervalSec.coerceIn(2L, 300L) * 1000L
                val now = System.currentTimeMillis()
                val backoffUntil = _cloudSyncStatus.value.backoffUntilMillis
                if (!AutoPrintForegroundService.isRunning.value &&
                    cfg.cloudPollEnabled &&
                    cfg.cloudEndpointUrl.isNotBlank() &&
                    now >= backoffUntil
                ) {
                    val nextBackoffMs = performCloudSync(showSnackbar = false)
                    if (nextBackoffMs > 0L) {
                        delayMs = nextBackoffMs
                    }
                }
                delay(delayMs)
            }
        }
    }

    private fun currentConfigOrDefault(): PrinterConfig {
        return (printerConfigState.value as? UiState.Success)?.data ?: PrinterConfig()
    }

    fun scanHardwareInterfaces() {
        viewModelScope.launch {
            _serialPorts.value = CitaqPrinterDriver.probeSerialPorts()
            _usbDevices.value = CitaqPrinterDriver.listUsbDevices(context)
            _lanPortalUrl.value =
                "http://${LocalWebPortalServer.getLocalIpAddress()}:${LocalWebPortalServer.DEFAULT_PORT}"
        }
    }

    fun syncCloudNow() {
        viewModelScope.launch {
            performCloudSync(showSnackbar = true)
        }
    }

    private suspend fun performCloudSync(showSnackbar: Boolean): Long {
        val cfg = currentConfigOrDefault()
        if (cfg.cloudEndpointUrl.isBlank()) {
            _cloudSyncStatus.value = CloudSyncStatus(
                lastSyncMillis = System.currentTimeMillis(),
                lastMessage = "Inserisci l'URL Endpoint Cloud di Pizz'Orto.",
                isError = true
            )
            if (showSnackbar) _snackbarMessage.value = _cloudSyncStatus.value.lastMessage
            return 0L
        }

        var suggestedBackoffMs = 0L
        repository.syncFromCloudEndpoint().fold(
            onSuccess = { added ->
                val msg = if (added > 0) {
                    "Ricevuti $added nuovi ordini da Pizz'Orto!"
                } else {
                    "Connesso a Pizz'Orto • Nessun nuovo ordine."
                }
                _cloudSyncStatus.value = CloudSyncStatus(
                    lastSyncMillis = System.currentTimeMillis(),
                    lastMessage = msg,
                    isError = false,
                    pulledCount = added
                )
                if (showSnackbar) _snackbarMessage.value = msg
            },
            onFailure = { err ->
                val cloudErr = err as? CloudSyncException
                val msg = cloudErr?.message ?: "Errore Cloud: ${err.message ?: "Connessione fallita"}"
                if (cloudErr?.isAuthFailure == true) {
                    repository.savePrinterConfig(cfg.copy(cloudPollEnabled = false))
                    _cloudSyncStatus.value = CloudSyncStatus(
                        lastSyncMillis = System.currentTimeMillis(),
                        lastMessage = msg,
                        isError = true,
                        authPaused = true
                    )
                } else {
                    val retryAfterSec = cloudErr?.retryAfterSeconds
                    val backoffUntil = if (retryAfterSec != null) {
                        suggestedBackoffMs = retryAfterSec * 1000L
                        System.currentTimeMillis() + suggestedBackoffMs
                    } else {
                        0L
                    }
                    _cloudSyncStatus.value = CloudSyncStatus(
                        lastSyncMillis = System.currentTimeMillis(),
                        lastMessage = msg,
                        isError = true,
                        backoffUntilMillis = backoffUntil
                    )
                }
                if (showSnackbar) _snackbarMessage.value = msg
            }
        )
        return suggestedBackoffMs
    }

    fun toggleLanPortalServer(enable: Boolean) {
        if (enable) {
            val res = localWebPortalServer.start(viewModelScope)
            res.fold(
                onSuccess = { port ->
                    _lanServerRunning.value = true
                    val ip = LocalWebPortalServer.getLocalIpAddress()
                    _lanPortalUrl.value = "http://$ip:$port"
                    _snackbarMessage.value = "Portale Web LAN attivo su http://$ip:$port"
                },
                onFailure = { err ->
                    _lanServerRunning.value = false
                    _snackbarMessage.value = "Impossibile avviare server LAN: ${err.message}"
                }
            )
        } else {
            localWebPortalServer.stop()
            _lanServerRunning.value = false
            _snackbarMessage.value = "Portale Web LAN arrestato."
        }
    }

    fun toggleForegroundService(enable: Boolean) {
        if (enable) {
            AutoPrintForegroundService.start(context)
            _snackbarMessage.value = "Servizio automatico in background avviato."
        } else {
            AutoPrintForegroundService.stop(context)
            _snackbarMessage.value = "Servizio automatico in background arrestato."
        }
    }

    fun savePrinterConfig(updated: PrinterConfig) {
        viewModelScope.launch {
            repository.savePrinterConfig(updated).fold(
                onSuccess = {
                    _snackbarMessage.value = "Configurazione salvata sul POS CITAQ H10-3."
                },
                onFailure = { err ->
                    _snackbarMessage.value = "Errore salvataggio: ${err.message}"
                }
            )
        }
    }

    fun enqueuePrintJob(
        title: String,
        content: String,
        jobType: JobType,
        source: JobSource,
        copies: Long = 1L,
        cutPaper: Boolean = true,
        qrPayload: String? = null
    ) {
        viewModelScope.launch {
            repository.enqueuePrintJob(
                title = title,
                content = content,
                jobType = jobType,
                source = source,
                copies = copies,
                cutPaper = cutPaper,
                qrPayload = qrPayload
            ).fold(
                onSuccess = {
                    _snackbarMessage.value = "Stampa inviata in coda."
                },
                onFailure = { err ->
                    _snackbarMessage.value = "Errore invio stampa: ${err.message}"
                }
            )
        }
    }

    fun sendDiagnosticTestPrint() {
        val cfg = currentConfigOrDefault()
        val sampleBody = buildString {
            appendLine("CONSUNTIVO PRODUZIONE LABORATORIO")
            appendLine("Ritiro 30 novembre 2026")
            appendLine("Ambito: Tutte le Sedi (Cesate · Garbagnate · Arese)")
            appendLine("Stato: Finestra cuscinetto 18:00–19:00")
            appendLine("Totale ordini confermati: 0 | Pezzi totali: 0")
            appendLine("------------------------------------------------")
            appendLine("[Punto Pizz'Orto Cesate — 0 ordini / 0 pz]")
            appendLine("  • Nessun articolo")
            appendLine("[Pizz'Orto Garbagnate — 0 ordini / 0 pz]")
            appendLine("  • Nessun articolo")
            appendLine("[Pizz'Orto Arese — 0 ordini / 0 pz]")
            appendLine("  • Nessun articolo")
        }.trimEnd()

        enqueuePrintJob(
            title = "Consuntivo Pizz'Orto (Test 80mm)",
            content = sampleBody,
            jobType = JobType.TEXT,
            source = JobSource.POS_LOCAL,
            copies = 1L,
            cutPaper = cfg.cutPaperDefault,
            qrPayload = "PIZZORTO-H10-3-OK"
        )
    }

    fun printNowManually(job: PrintJob) {
        val cfg = currentConfigOrDefault()
        viewModelScope.launch {
            when (job.resolvedStatus) {
                JobStatus.PENDING -> {
                    val result = PrintJobExecutor.processPendingJob(
                        context = context,
                        repository = repository,
                        config = cfg,
                        job = job
                    )
                    if (result != null) {
                        _snackbarMessage.value = result.message
                    }
                }

                JobStatus.FAILED -> {
                    repository.retryFailedJob(job.id).onFailure { err ->
                        _snackbarMessage.value = "Errore ripristino stampa: ${err.message}"
                    }
                }

                JobStatus.PRINTED -> {
                    repository.reprintJob(job).fold(
                        onSuccess = { _snackbarMessage.value = "Ristampa accodata." },
                        onFailure = { err -> _snackbarMessage.value = "Errore ristampa: ${err.message}" }
                    )
                }

                JobStatus.PRINTING -> {
                    _snackbarMessage.value = "Stampa già in esecuzione."
                }
            }
        }
    }

    fun deleteJob(jobId: String) {
        viewModelScope.launch {
            repository.deletePrintJob(jobId).onFailure { err ->
                _snackbarMessage.value = "Errore eliminazione: ${err.message}"
            }
        }
    }

    fun openReceiptPreview(job: PrintJob) {
        val cfg = currentConfigOrDefault()
        val formatted = EscPosBuilder.buildPreviewText(cfg, job)
        _previewReceipt.value = Pair(job, formatted)
    }

    fun closeReceiptPreview() {
        _previewReceipt.value = null
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    override fun onCleared() {
        localWebPortalServer.stop()
        super.onCleared()
    }

    private companion object {
        const val TAG = "PrintDashboardVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
