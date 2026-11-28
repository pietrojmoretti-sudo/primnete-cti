package com.example.printer

import com.example.model.JobType
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EscPosBuilder {

    private val ESC_INIT = byteArrayOf(0x1B, 0x40)
    private val CODEPAGE_PC858 = byteArrayOf(0x1B, 0x74, 0x13)
    private val ALIGN_LEFT = byteArrayOf(0x1B, 0x61, 0x00)
    private val ALIGN_CENTER = byteArrayOf(0x1B, 0x61, 0x01)
    private val BOLD_ON = byteArrayOf(0x1B, 0x45, 0x01)
    private val BOLD_OFF = byteArrayOf(0x1B, 0x45, 0x00)
    private val SIZE_NORMAL = byteArrayOf(0x1D, 0x21, 0x00)
    private val SIZE_DOUBLE_BOTH = byteArrayOf(0x1D, 0x21, 0x11)
    private val SIZE_DOUBLE_HEIGHT = byteArrayOf(0x1D, 0x21, 0x01)
    private val FEED_4_LINES = byteArrayOf(0x1B, 0x64, 0x04)
    private val PARTIAL_CUT = byteArrayOf(0x1D, 0x56, 0x42, 0x00)
    private val CASH_DRAWER_KICK = byteArrayOf(0x1B, 0x70, 0x00, 0x19, 0xFA.toByte())
    private const val LF: Byte = 0x0A

    fun buildEscPosBytes(config: PrinterConfig, job: PrintJob): ByteArray {
        val out = ByteArrayOutputStream()
        val cols = config.columnsCount
        val copies = job.copies.coerceIn(1L, 10L).toInt()
        val divider = "-".repeat(cols)
        val doubleDivider = "=".repeat(cols)
        val timestampText = formatTimestamp(Date(job.createdAtMillis))

        for (copyIndex in 1..copies) {
            out.write(ESC_INIT)
            out.write(CODEPAGE_PC858)

            // Header
            if (config.headerText.isNotBlank() && job.resolvedType != JobType.TEXT) {
                out.write(ALIGN_CENTER)
                out.write(BOLD_ON)
                out.write(SIZE_DOUBLE_HEIGHT)
                for (line in wrapText(config.headerText.trim(), cols)) {
                    out.write(encodeCp858(line))
                    out.write(LF.toInt())
                }
                out.write(SIZE_NORMAL)
                out.write(BOLD_OFF)
                out.write(encodeCp858(doubleDivider))
                out.write(LF.toInt())
            }

            // Title & metadata
            out.write(ALIGN_CENTER)
            out.write(BOLD_ON)
            if (job.resolvedType == JobType.KITCHEN_ORDER) {
                out.write(SIZE_DOUBLE_BOTH)
                for (line in wrapText(job.title.uppercase(Locale.ITALY), cols / 2)) {
                    out.write(encodeCp858(line))
                    out.write(LF.toInt())
                }
            } else {
                out.write(SIZE_DOUBLE_HEIGHT)
                for (line in wrapText(job.title, cols)) {
                    out.write(encodeCp858(line))
                    out.write(LF.toInt())
                }
            }
            out.write(SIZE_NORMAL)
            out.write(BOLD_OFF)

            val metaLine = "${job.resolvedSource.label} • $timestampText"
            out.write(encodeCp858(metaLine.take(cols)))
            out.write(LF.toInt())
            if (copies > 1) {
                out.write(encodeCp858("Copia $copyIndex di $copies"))
                out.write(LF.toInt())
            }
            out.write(encodeCp858(divider))
            out.write(LF.toInt())

            // Body lines
            out.write(ALIGN_LEFT)
            if (job.resolvedType == JobType.KITCHEN_ORDER) {
                out.write(SIZE_DOUBLE_HEIGHT)
            }
            val rawLines = job.content.replace("\r\n", "\n").split("\n")
            for (rawLine in rawLines) {
                val trimmed = rawLine.trimEnd()
                if (trimmed.isEmpty()) {
                    out.write(LF.toInt())
                    continue
                }
                val isTotalLine = trimmed.uppercase(Locale.ITALY).contains("TOTALE")
                if (isTotalLine) {
                    out.write(BOLD_ON)
                }
                for (wrapped in wrapText(trimmed, cols)) {
                    out.write(encodeCp858(wrapped))
                    out.write(LF.toInt())
                }
                if (isTotalLine) {
                    out.write(BOLD_OFF)
                }
            }
            out.write(SIZE_NORMAL)
            out.write(encodeCp858(divider))
            out.write(LF.toInt())

            // QR Code if provided
            val qr = job.qrPayload?.trim()
            if (!qr.isNullOrEmpty()) {
                out.write(ALIGN_CENTER)
                out.write(buildQrCodeCommand(qr))
                out.write(LF.toInt())
            }

            // Footer
            if (config.footerText.isNotBlank() && job.resolvedType != JobType.TEXT) {
                out.write(ALIGN_CENTER)
                for (line in wrapText(config.footerText.trim(), cols)) {
                    out.write(encodeCp858(line))
                    out.write(LF.toInt())
                }
            }

            out.write(FEED_4_LINES)
            if (job.cutPaper && config.cutPaperDefault) {
                out.write(PARTIAL_CUT)
            }
            if (config.openDrawerOnReceipt && job.resolvedType == JobType.RECEIPT && copyIndex == 1) {
                out.write(CASH_DRAWER_KICK)
            }
        }

        return out.toByteArray()
    }

    fun buildPreviewText(config: PrinterConfig, job: PrintJob): String {
        val cols = config.columnsCount
        val sb = StringBuilder()
        val divider = "-".repeat(cols)
        val doubleDivider = "=".repeat(cols)
        val timestampText = formatTimestamp(Date(job.createdAtMillis))

        if (config.headerText.isNotBlank() && job.resolvedType != JobType.TEXT) {
            for (line in wrapText(config.headerText.trim(), cols)) {
                sb.appendLine(centerLine(line, cols))
            }
            sb.appendLine(doubleDivider)
        }

        for (line in wrapText(job.title.uppercase(Locale.ITALY), cols)) {
            sb.appendLine(centerLine(line, cols))
        }
        sb.appendLine(centerLine("${job.resolvedSource.label} • $timestampText", cols))
        sb.appendLine(divider)

        val rawLines = job.content.replace("\r\n", "\n").split("\n")
        for (rawLine in rawLines) {
            val trimmed = rawLine.trimEnd()
            if (trimmed.isEmpty()) {
                sb.appendLine()
            } else {
                for (wrapped in wrapText(trimmed, cols)) {
                    sb.appendLine(wrapped)
                }
            }
        }

        sb.appendLine(divider)
        val qr = job.qrPayload?.trim()
        if (!qr.isNullOrEmpty()) {
            sb.appendLine(centerLine("[ QR CODE ESC/POS ]", cols))
            sb.appendLine(centerLine(qr.take(cols), cols))
            sb.appendLine(divider)
        }
        if (config.footerText.isNotBlank() && job.resolvedType != JobType.TEXT) {
            for (line in wrapText(config.footerText.trim(), cols)) {
                sb.appendLine(centerLine(line, cols))
            }
        }
        if (job.cutPaper && config.cutPaperDefault) {
            sb.appendLine(centerLine("✂ --- TAGLIO CARTA (${config.paperWidthMm}mm) --- ✂", cols))
        }
        return sb.toString().trimEnd()
    }

    private fun buildQrCodeCommand(data: String): ByteArray {
        val payload = data.toByteArray(Charsets.UTF_8)
        val len = payload.size + 3
        val pL = (len and 0xFF).toByte()
        val pH = ((len shr 8) and 0xFF).toByte()

        val out = ByteArrayOutputStream()
        // Function 165: Select Model 2
        out.write(byteArrayOf(0x1D, 0x28, 0x6B, 0x04, 0x00, 0x31, 0x41, 0x32, 0x00))
        // Function 167: Module size = 6
        out.write(byteArrayOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x43, 0x06))
        // Function 169: Error correction M (49)
        out.write(byteArrayOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x45, 0x31))
        // Function 180: Store data
        out.write(byteArrayOf(0x1D, 0x28, 0x6B, pL, pH, 0x31, 0x50, 0x30))
        out.write(payload)
        // Function 181: Print QR code
        out.write(byteArrayOf(0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x51, 0x30))
        return out.toByteArray()
    }

    private fun wrapText(text: String, maxCols: Int): List<String> {
        if (text.length <= maxCols) return listOf(text)
        val result = mutableListOf<String>()
        var remaining = text
        while (remaining.length > maxCols) {
            val breakAt = remaining.lastIndexOf(' ', maxCols).let { idx ->
                if (idx > maxCols / 2) idx else maxCols
            }
            result.add(remaining.substring(0, breakAt).trimEnd())
            remaining = remaining.substring(breakAt).trimStart()
        }
        if (remaining.isNotEmpty()) {
            result.add(remaining)
        }
        return result
    }

    private fun centerLine(text: String, cols: Int): String {
        if (text.length >= cols) return text.take(cols)
        val padLeft = (cols - text.length) / 2
        return " ".repeat(padLeft) + text
    }

    private fun formatTimestamp(date: Date): String {
        val sdf = SimpleDateFormat("dd/MM/yy HH:mm", Locale.ITALY)
        return sdf.format(date)
    }

    /**
     * Maps Italian accented characters and Euro sign into CP858 bytes
     * supported by CITAQ H10-3 80mm thermal printer firmware.
     */
    private fun encodeCp858(text: String): ByteArray {
        val out = ByteArrayOutputStream(text.length)
        for (ch in text) {
            when (ch) {
                '€' -> out.write(0xD5)
                'à' -> out.write(0x85)
                'è' -> out.write(0x8A)
                'é' -> out.write(0x82)
                'ì' -> out.write(0x8D)
                'ò' -> out.write(0x95)
                'ù' -> out.write(0x97)
                'À' -> out.write(0xB7)
                'È' -> out.write(0xD4)
                'É' -> out.write(0x90)
                'Ì' -> out.write(0xDE)
                'Ò' -> out.write(0xE3)
                'Ù' -> out.write(0xEB)
                '°' -> out.write(0xF8)
                '·' -> out.write(0xFA)
                '×' -> out.write('x'.code)
                '÷' -> out.write('/'.code)
                'á' -> out.write(0xA0)
                'í' -> out.write(0xA1)
                'ó' -> out.write(0xA2)
                'ú' -> out.write(0xA3)
                'Á' -> out.write('A'.code)
                'Í' -> out.write('I'.code)
                'Ó' -> out.write('O'.code)
                'Ú' -> out.write('U'.code)
                '•' -> out.write('*'.code)
                '—', '–' -> out.write('-'.code)
                '’', '‘' -> out.write('\''.code)
                '“', '”' -> out.write('"'.code)
                '\u00A0' -> out.write(' '.code)
                '✂' -> out.write('-'.code)
                else -> {
                    val code = ch.code
                    out.write(if (code in 0x20..0x7E) code else '?'.code)
                }
            }
        }
        return out.toByteArray()
    }
}
