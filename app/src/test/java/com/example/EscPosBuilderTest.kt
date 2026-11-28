package com.example

import com.example.model.JobSource
import com.example.model.JobType
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import com.example.printer.EscPosBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

class EscPosBuilderTest {

    @Test
    fun buildEscPosBytes_containsInitCodepageQrAndCut() {
        val config = PrinterConfig(
            paperWidthMm = 80L,
            headerText = "CITAQ H10-3 BAR",
            footerText = "Grazie e arrivederci!",
            cutPaperDefault = true,
            openDrawerOnReceipt = true
        )
        val job = PrintJob(
            id = "job_1",
            title = "Ordine #42",
            content = "1x Caffè € 1.50\nTOTALE 1.50 EUR",
            jobType = JobType.RECEIPT.wire,
            source = JobSource.WEB_PORTAL.wire,
            copies = 1L,
            cutPaper = true,
            qrPayload = "https://example.com/42"
        )

        val bytes = EscPosBuilder.buildEscPosBytes(config, job)

        // ESC @ initialization (0x1B, 0x40)
        assertTrue(bytes.size > 40)
        assertTrue(bytes[0] == 0x1B.toByte() && bytes[1] == 0x40.toByte())
        // CP858 code page (0x1B, 0x74, 0x13)
        assertTrue(bytes[2] == 0x1B.toByte() && bytes[3] == 0x74.toByte() && bytes[4] == 0x13.toByte())
        // Euro sign mapped to CP858 byte 0xD5
        assertTrue(bytes.contains(0xD5.toByte()))
        // Partial cut command GS V 66 0 (0x1D, 0x56, 0x42, 0x00)
        val hasCut = bytes.indices.any { i ->
            i + 3 < bytes.size &&
                bytes[i] == 0x1D.toByte() &&
                bytes[i + 1] == 0x56.toByte() &&
                bytes[i + 2] == 0x42.toByte() &&
                bytes[i + 3] == 0x00.toByte()
        }
        assertTrue(hasCut)
    }

    @Test
    fun buildPreviewText_wrapsLinesTo80mmColumns() {
        val config = PrinterConfig(paperWidthMm = 80L)
        val longLine = "Prodotto molto lungo che deve andare a capo automaticamente oltre quarantotto caratteri"
        val job = PrintJob(
            title = "Ordine Test",
            content = longLine,
            jobType = JobType.RECEIPT.wire,
            source = JobSource.WEB_PORTAL.wire
        )

        val preview = EscPosBuilder.buildPreviewText(config, job)
        val lines = preview.lines()
        assertTrue(lines.all { it.length <= 48 })
    }

    @Test
    fun buildEscPosBytes_mapsPizzOrtoTypographicCharsWithoutQuestionMarks() {
        val config = PrinterConfig(paperWidthMm = 80L)
        val job = PrintJob(
            title = "Consuntivo Laboratorio Pizz'Orto",
            content = "CONSUNTIVO — Ritiro 30 novembre 2026\nFinestra 18:00–19:00 · Cesate\n2× Margherita · 1× Diavola\nQUANTITÀ: 3\n• Nessun altro articolo",
            jobType = JobType.TEXT.wire,
            source = JobSource.WEB_PORTAL.wire,
            copies = 2L
        )

        val bytes = EscPosBuilder.buildEscPosBytes(config, job)
        assertTrue(!bytes.contains('?'.code.toByte()))
    }
}
