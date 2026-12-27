package com.kayai.assistant.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaDownloadedDocumentExtractorTest {
    @Test
    fun supportsBoundedTextAndPdfFormats() {
        listOf("report.pdf", "notes.txt", "data.csv", "payload.json", "feed.xml", "page.html").forEach {
            assertTrue("$it should be supported", KayaDownloadedDocumentExtractor.isSupported(it, null))
        }
        assertTrue(KayaDownloadedDocumentExtractor.isSupported("download.bin", "application/pdf"))
        assertTrue(KayaDownloadedDocumentExtractor.isSupported("download.bin", "text/plain"))
    }

    @Test
    fun rejectsUnsupportedBinaryFormats() {
        listOf("archive.zip", "installer.apk", "video.mp4", "unknown.bin").forEach {
            assertFalse("$it should not be supported", KayaDownloadedDocumentExtractor.isSupported(it, "application/octet-stream"))
        }
    }

    @Test
    fun extractionLimitsAreExplicitAndPositive() {
        assertTrue(KayaDownloadedDocumentExtractor.MAX_FILE_BYTES > 0)
        assertTrue(KayaDownloadedDocumentExtractor.MAX_TEXT_CHARS in 1..20_000)
    }
}
