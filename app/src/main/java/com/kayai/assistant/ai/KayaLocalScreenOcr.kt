package com.kayai.assistant.ai

import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * On-device OCR fallback for screen tasks. Frames are processed locally and are never uploaded.
 * It is deliberately text-only: icon-only controls still use the optional vision provider.
 */
object KayaLocalScreenOcr {
    private data class Candidate(val bounds: android.graphics.Rect, val label: String, val score: Int)

    suspend fun locate(jpegBytes: ByteArray, target: String): VisionElementMatch? = withContext(Dispatchers.Default) {
        if (jpegBytes.isEmpty() || target.isBlank()) return@withContext null
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return@withContext null
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val recognizers = listOf(
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS),
                TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            )
            try {
                val candidates = mutableListOf<Candidate>()
                for (recognizer in recognizers) {
                    val result = Tasks.await(recognizer.process(image))
                    collectCandidates(result, target, candidates)
                }
                val best = candidates.maxByOrNull { it.score } ?: return@withContext null
                val box = best.bounds
                if (box.isEmpty || bitmap.width <= 0 || bitmap.height <= 0) return@withContext null
                val x = ((box.centerX().toFloat() / bitmap.width).coerceIn(0f, 1f))
                val y = ((box.centerY().toFloat() / bitmap.height).coerceIn(0f, 1f))
                VisionElementMatch(
                    found = true,
                    normX = x,
                    normY = y,
                    label = best.label.take(120),
                    confidence = (best.score / 100f).coerceIn(0.45f, 0.99f),
                    note = "Matched by on-device OCR"
                )
            } finally {
                recognizers.forEach { runCatching { it.close() } }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun collectCandidates(text: Text, target: String, output: MutableList<Candidate>) {
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val bounds = line.boundingBox ?: continue
                val score = matchScore(target, line.text)
                if (score >= 70) output += Candidate(bounds, line.text, score)
            }
        }
    }

    internal fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    /** Returns 100 for exact/contained matches and 0 for unrelated text. */
    internal fun matchScore(target: String, visible: String): Int {
        val wanted = normalize(target)
        val found = normalize(visible)
        if (wanted.isBlank() || found.isBlank()) return 0
        if (wanted == found) return 100
        if (found.contains(wanted) || wanted.contains(found)) return 85
        val wantedTokens = wanted.split(' ').filter { it.length > 1 }.toSet()
        val foundTokens = found.split(' ').filter { it.length > 1 }.toSet()
        if (wantedTokens.isEmpty() || foundTokens.isEmpty()) return 0
        val overlap = wantedTokens.intersect(foundTokens).size
        return ((overlap.toFloat() / wantedTokens.size) * 75f).toInt()
    }
}
