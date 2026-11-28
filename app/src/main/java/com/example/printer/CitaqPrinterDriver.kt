package com.example.printer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import com.example.model.PrintExecutionResult
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import com.example.model.SerialPortProbe
import com.example.model.TransportType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket

object CitaqPrinterDriver {

    private const val TAG = "CitaqPrinterDriver"
    const val ACTION_USB_PERMISSION = "com.aistudio.citaqprint.USB_PERMISSION"

    private val CANDIDATE_PORTS = listOf(
        "/dev/ttyS1",
        "/dev/ttyS3",
        "/dev/ttyS0",
        "/dev/ttyS2",
        "/dev/ttyS4",
        "/dev/ttyMT0",
        "/dev/ttyMT1",
        "/dev/ttyAMA0",
        "/dev/ttyUSB0",
        "/dev/ttyUSB1"
    )

    suspend fun probeSerialPorts(): List<SerialPortProbe> = withContext(Dispatchers.IO) {
        CANDIDATE_PORTS.map { path ->
            val file = File(path)
            SerialPortProbe(
                path = path,
                exists = file.exists(),
                canRead = file.canRead(),
                canWrite = file.canWrite()
            )
        }
    }

    fun listUsbDevices(context: Context): List<UsbDevice> {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return usbManager.deviceList.values.toList()
    }

    suspend fun printJob(
        context: Context,
        config: PrinterConfig,
        job: PrintJob
    ): PrintExecutionResult = withContext(Dispatchers.IO) {
        val escPosBytes = EscPosBuilder.buildEscPosBytes(config, job)
        val previewText = EscPosBuilder.buildPreviewText(config, job)

        when (config.resolvedTransport) {
            TransportType.SERIAL -> sendViaSerialPort(
                portPath = config.serialPort,
                baudRate = config.baudRate,
                payload = escPosBytes,
                previewText = previewText
            )

            TransportType.USB -> sendViaUsb(
                context = context,
                payload = escPosBytes,
                previewText = previewText
            )

            TransportType.TCP -> sendViaTcp(
                host = config.tcpHost,
                port = config.tcpPort.toInt(),
                payload = escPosBytes,
                previewText = previewText
            )

            TransportType.PREVIEW -> PrintExecutionResult(
                success = true,
                bytesWritten = escPosBytes.size,
                transportLabel = "Anteprima 80mm (${escPosBytes.size} B)",
                formattedPreview = previewText,
                message = "Stampa renderizzata in modalità Anteprima Termica 80mm (${escPosBytes.size} byte ESC/POS).",
                fallbackPreviewUsed = true
            )
        }
    }

    private fun sendViaSerialPort(
        portPath: String,
        baudRate: Long,
        payload: ByteArray,
        previewText: String
    ): PrintExecutionResult {
        val portFile = File(portPath)
        if (!portFile.exists()) {
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "Seriale $portPath",
                formattedPreview = previewText,
                message = "Porta seriale $portPath non trovata su questo dispositivo. Verifica il modello CITAQ H10-3 oppure usa TCP/9100 o Anteprima."
            )
        }
        if (!portFile.canWrite()) {
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "Seriale $portPath",
                formattedPreview = previewText,
                message = "Permessi scrittura assenti su $portPath. Verifica i permessi UART del terminale POS."
            )
        }

        // Best-effort UART baud configuration via stty if available on the POS ROM
        try {
            val proc = ProcessBuilder(
                "stty", "-F", portPath, baudRate.toString(),
                "cs8", "-cstopb", "-parenb", "raw", "-echo"
            ).redirectErrorStream(true).start()
            proc.waitFor()
        } catch (e: Exception) {
            Log.d(TAG, "stty not applied (using kernel UART defaults): ${e.message}")
        }

        return try {
            FileOutputStream(portFile).use { fos ->
                val chunkSize = 512
                var offset = 0
                while (offset < payload.size) {
                    val count = minOf(chunkSize, payload.size - offset)
                    fos.write(payload, offset, count)
                    fos.flush()
                    offset += count
                    if (offset < payload.size) {
                        Thread.sleep(5)
                    }
                }
            }
            PrintExecutionResult(
                success = true,
                bytesWritten = payload.size,
                transportLabel = "Seriale $portPath @ $baudRate",
                formattedPreview = previewText,
                message = "Inviati ${payload.size} byte ESC/POS su $portPath ($baudRate bps)."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Serial print failed on $portPath", e)
            PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "Seriale $portPath",
                formattedPreview = previewText,
                message = "Errore scrittura seriale $portPath: ${e.localizedMessage ?: "I/O error"}"
            )
        }
    }

    private fun sendViaUsb(
        context: Context,
        payload: ByteArray,
        previewText: String
    ): PrintExecutionResult {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "USB Host",
                formattedPreview = previewText,
                message = "Servizio USB Host non disponibile su questo dispositivo."
            )

        val devices = usbManager.deviceList.values.toList()
        if (devices.isEmpty()) {
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "USB Host",
                formattedPreview = previewText,
                message = "Nessuna stampante USB rilevata. Collega il cavo USB o seleziona Seriale /dev/ttyS1."
            )
        }

        val target = devices.firstOrNull { device ->
            (0 until device.interfaceCount).any { idx ->
                device.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_PRINTER
            }
        } ?: devices.first()

        if (!usbManager.hasPermission(target)) {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val permissionIntent = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
                flags
            )
            usbManager.requestPermission(target, permissionIntent)
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "USB ${target.productName ?: target.deviceName}",
                formattedPreview = previewText,
                message = "Autorizzazione USB richiesta per ${target.productName ?: target.deviceName}. Conferma il popup e riprova."
            )
        }

        var usbInterface: UsbInterface? = null
        var bulkOut: UsbEndpoint? = null
        for (i in 0 until target.interfaceCount) {
            val intf = target.getInterface(i)
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    ep.direction == UsbConstants.USB_DIR_OUT
                ) {
                    usbInterface = intf
                    bulkOut = ep
                    break
                }
            }
            if (bulkOut != null) break
        }

        if (usbInterface == null || bulkOut == null) {
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "USB Host",
                formattedPreview = previewText,
                message = "Endpoint USB Bulk-OUT non trovato sul dispositivo."
            )
        }

        val connection = usbManager.openDevice(target)
            ?: return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "USB Host",
                formattedPreview = previewText,
                message = "Impossibile aprire la connessione USB."
            )

        return try {
            if (!connection.claimInterface(usbInterface, true)) {
                return PrintExecutionResult(
                    success = false,
                    bytesWritten = 0,
                    transportLabel = "USB Host",
                    formattedPreview = previewText,
                    message = "Impossibile acquisire interfaccia USB della stampante."
                )
            }
            val transferred = connection.bulkTransfer(bulkOut, payload, payload.size, 5000)
            if (transferred < 0) {
                PrintExecutionResult(
                    success = false,
                    bytesWritten = 0,
                    transportLabel = "USB Host",
                    formattedPreview = previewText,
                    message = "Trasferimento USB fallito (codice $transferred)."
                )
            } else {
                PrintExecutionResult(
                    success = true,
                    bytesWritten = transferred,
                    transportLabel = "USB ${target.productName ?: "ESC/POS"}",
                    formattedPreview = previewText,
                    message = "Stampati $transferred byte via USB."
                )
            }
        } finally {
            try {
                connection.releaseInterface(usbInterface)
            } catch (_: Exception) {
            }
            connection.close()
        }
    }

    private fun sendViaTcp(
        host: String,
        port: Int,
        payload: ByteArray,
        previewText: String
    ): PrintExecutionResult {
        if (host.isBlank()) {
            return PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "TCP/9100",
                formattedPreview = previewText,
                message = "Inserisci un indirizzo IP valido per la stampante TCP."
            )
        }
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host.trim(), port), 3500)
                socket.soTimeout = 4000
                socket.getOutputStream().use { os ->
                    os.write(payload)
                    os.flush()
                }
            }
            PrintExecutionResult(
                success = true,
                bytesWritten = payload.size,
                transportLabel = "TCP $host:$port",
                formattedPreview = previewText,
                message = "Inviati ${payload.size} byte ESC/POS a $host:$port."
            )
        } catch (e: Exception) {
            PrintExecutionResult(
                success = false,
                bytesWritten = 0,
                transportLabel = "TCP $host:$port",
                formattedPreview = previewText,
                message = "Connessione TCP $host:$port fallita: ${e.localizedMessage ?: "Timeout"}"
            )
        }
    }
}
