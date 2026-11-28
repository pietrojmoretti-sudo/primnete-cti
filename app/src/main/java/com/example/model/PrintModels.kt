package com.example.model

enum class TransportType(val wire: String, val label: String) {
    SERIAL("serial", "Seriale RS232 (/dev/ttyS*)"),
    USB("usb", "USB Host ESC/POS"),
    TCP("tcp", "Rete LAN TCP/9100"),
    PREVIEW("preview", "Anteprima Termica 80mm");

    companion object {
        fun fromWire(raw: String?): TransportType =
            entries.firstOrNull { it.wire == raw } ?: SERIAL
    }
}

enum class JobType(val wire: String, val label: String) {
    RECEIPT("receipt", "Scontrino 80mm"),
    KITCHEN_ORDER("kitchen_order", "Comanda Cucina"),
    TEXT("text", "Consuntivo / Testo"),
    TEST("test", "Test Diagnostico");

    companion object {
        fun fromWire(raw: String?): JobType =
            entries.firstOrNull { it.wire == raw } ?: RECEIPT
    }
}

enum class JobSource(val wire: String, val label: String) {
    WEB_PORTAL("web_portal", "Portale Web"),
    CLOUD_POLL("cloud_poll", "Cloud Pizz'Orto"),
    POS_LOCAL("pos_local", "Terminale POS"),
    LAN_WEBHOOK("lan_webhook", "Webhook LAN");

    companion object {
        fun fromWire(raw: String?): JobSource =
            entries.firstOrNull { it.wire == raw } ?: WEB_PORTAL
    }
}

enum class JobStatus(val wire: String, val label: String) {
    PENDING("pending", "In attesa"),
    PRINTING("printing", "Stampa..."),
    PRINTED("printed", "Stampato"),
    FAILED("failed", "Errore");

    companion object {
        fun fromWire(raw: String?): JobStatus =
            entries.firstOrNull { it.wire == raw } ?: PENDING
    }
}

data class PrinterConfig(
    val id: String = DEFAULT_PRINTER_ID,
    val deviceName: String = "CITAQ H10-3 Laboratorio",
    val model: String = "H10-3",
    val transportType: String = TransportType.SERIAL.wire,
    val serialPort: String = "/dev/ttyS1",
    val baudRate: Long = 115200L,
    val tcpHost: String = "192.168.1.50",
    val tcpPort: Long = 9100L,
    val paperWidthMm: Long = 80L,
    val autoPrintEnabled: Boolean = true,
    val cutPaperDefault: Boolean = true,
    val openDrawerOnReceipt: Boolean = false,
    val headerText: String = "PIZZ'ORTO • CITAQ H10-3",
    val footerText: String = "Grazie e buon lavoro!",
    val cloudPollEnabled: Boolean = false,
    val cloudEndpointUrl: String = DEFAULT_PIZZORTO_ENDPOINT,
    val cloudAckUrl: String = "",
    val cloudApiKey: String = "",
    val cloudPollIntervalSec: Long = 10L
) {
    val resolvedTransport: TransportType get() = TransportType.fromWire(transportType)
    val columnsCount: Int get() = if (paperWidthMm <= 58L) 32 else 48

    companion object {
        const val DEFAULT_PRINTER_ID = "citaq_h10_3_primary"
        const val DEFAULT_PIZZORTO_ENDPOINT = "https://pizzortocesate.phoenixonline.it/api/pos/print-queue"
        val SUPPORTED_BAUD_RATES = listOf(9600L, 19200L, 38400L, 57600L, 115200L)
        val POLL_INTERVALS_SEC = listOf(5L, 10L, 15L, 30L)
        val COMMON_CITAQ_PORTS = listOf(
            "/dev/ttyS1",
            "/dev/ttyS3",
            "/dev/ttyS0",
            "/dev/ttyS2",
            "/dev/ttyMT0",
            "/dev/ttyMT1",
            "/dev/ttyUSB0"
        )
    }
}

data class PrintJob(
    val id: String = "",
    val remoteJobId: String? = null,
    val printerId: String = PrinterConfig.DEFAULT_PRINTER_ID,
    val title: String = "",
    val content: String = "",
    val jobType: String = JobType.RECEIPT.wire,
    val source: String = JobSource.WEB_PORTAL.wire,
    val status: String = JobStatus.PENDING.wire,
    val copies: Long = 1L,
    val cutPaper: Boolean = true,
    val qrPayload: String? = null,
    val errorMessage: String? = null,
    val ackSynced: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val printedAtMillis: Long? = null
) {
    val resolvedType: JobType get() = JobType.fromWire(jobType)
    val resolvedSource: JobSource get() = JobSource.fromWire(source)
    val resolvedStatus: JobStatus get() = JobStatus.fromWire(status)
}

data class SerialPortProbe(
    val path: String,
    val exists: Boolean,
    val canRead: Boolean,
    val canWrite: Boolean
)

data class PrintExecutionResult(
    val success: Boolean,
    val bytesWritten: Int,
    val transportLabel: String,
    val formattedPreview: String,
    val message: String,
    val fallbackPreviewUsed: Boolean = false
)

data class CloudSyncStatus(
    val lastSyncMillis: Long? = null,
    val lastMessage: String = "Inserisci la chiave X-POS-Key e attiva il polling Cloud Pizz'Orto",
    val isError: Boolean = false,
    val authPaused: Boolean = false,
    val backoffUntilMillis: Long = 0L,
    val pulledCount: Int = 0
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
