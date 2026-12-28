package com.kayai.assistant.agent

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream

/**
 * Bounded extraction for user-downloaded documents. Never executes document content.
 * OCR and office formats are intentionally not claimed as supported.
 */
object KayaDownloadedDocumentExtractor {
    const val MAX_FILE_BYTES = 20 * 1024 * 1024
    const val MAX_TEXT_CHARS = 20_000

    fun isSupported(fileName: String, mimeType: String?): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = mimeType.orEmpty().lowercase()
        return ext in setOf("pdf", "txt", "csv", "json", "xml", "html", "htm") ||
            mime == "application/pdf" ||
            mime.startsWith("text/") ||
            mime in setOf("application/json", "application/xml")
    }

    fun extract(context: Context, uri: Uri, fileName: String, mimeType: String?): String {
        require(isSupported(fileName, mimeType)) { "Unsupported file type. PDF, TXT, CSV, JSON, XML and HTML are supported." }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_FILE_BYTES) { "File exceeds 20 MB extraction limit." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Downloaded file could not be opened.")
        require(bytes.isNotEmpty()) { "Downloaded file is empty." }

        val extension = fileName.substringAfterLast('.', "").lowercase()
        val isPdf = extension == "pdf" || mimeType.equals("application/pdf", ignoreCase = true)
        val text = if (isPdf) {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(ByteArrayInputStream(bytes)).use { document ->
                require(!document.isEncrypted) { "Encrypted PDF is not supported." }
                val stripper = PDFTextStripper().apply {
                    startPage = 1
                    endPage = minOf(document.numberOfPages, 50)
                }
                stripper.getText(document)
            }
        } else {
            String(bytes, Charsets.UTF_8).let { decoded ->
                if (extension in setOf("html", "htm") || mimeType.equals("text/html", ignoreCase = true)) {
                    decoded.replace(Regex("(?is)<script[^>]*>.*?</script>|<style[^>]*>.*?</style>"), " ")
                        .replace(Regex("(?s)<[^>]+>"), " ")
                        .replace("&nbsp;", " ")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                } else decoded
            }
        }.trim()

        require(text.isNotBlank()) {
            if (isPdf) "No embedded text found. This may be a scanned PDF; OCR is not available."
            else "No readable text found in this document."
        }
        return text.take(MAX_TEXT_CHARS)
    }
}
