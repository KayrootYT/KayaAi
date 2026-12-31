package com.kayai.assistant.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Result of asking Vision to locate a single UI control on a screenshot. */
data class VisionElementMatch(
    val found: Boolean,
    val normX: Float = 0f,
    val normY: Float = 0f,
    val label: String = "",
    val confidence: Float = 0f,
    val note: String = "",
)

/**
 * Real image understanding via Gemini multimodal generateContent (user's own API key).
 * Sends ONE user-selected/captured frame per request — never continuous uploads.
 * Model choice uses the key's live available-models list (KayaCloudStt ordering).
 */
object KayaVisionClient {
    /**
     * Asks Gemini Vision to locate [target] on the given screenshot JPEG and returns
     * normalized (0..1) tap coordinates. Never clicks directly — callers apply safety checks.
     */
    suspend fun locateElement(
        jpegBytes: ByteArray,
        target: String,
        apiKey: String,
        preferredModel: String = KayaCloudStt.DEFAULT_MODEL,
    ): VisionElementMatch {
        val question = """Find the UI button, icon, link, input box, or text matching: "$target".
Reply ONLY with valid JSON (no markdown, no explanation):
{"found":true/false,"x":0.0_to_1.0,"y":0.0_to_1.0,"label":"visible label","confidence":0.0_to_1.0,"note":"short reason"}
Where x is horizontal fraction (0=left, 1=right) and y is vertical fraction (0=top, 1=bottom) of the CENTER of the element. If not visible or unsure, return {"found":false,"x":0,"y":0,"label":"","confidence":0,"note":"not found"}.""".trimIndent()
        val raw = analyzeImage(jpegBytes, question, apiKey, preferredModel)
        return parseElementMatch(raw)
    }

    fun parseElementMatch(raw: String): VisionElementMatch {
        val cleaned = raw
            .replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return VisionElementMatch(found = false, note = cleaned.take(120))
        val body = cleaned.substring(start, end + 1)
        return runCatching {
            val found = Regex(""""found"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.equals("true", ignoreCase = true) ?: false
            val x = Regex(""""x"\s*:\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
            val y = Regex(""""y"\s*:\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
            val conf = Regex(""""confidence"\s*:\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
            val label = Regex(""""label"\s*:\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.replace("\\\"", "\"")?.trim()?.take(120).orEmpty()
            val note = Regex(""""note"\s*:\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.replace("\\\"", "\"")?.trim()?.take(160).orEmpty()
            val valid = found && x in 0f..1f && y in 0f..1f && conf >= 0.45f
            VisionElementMatch(valid, x, y, label, conf, note)
        }.getOrElse {
            VisionElementMatch(found = false, note = "Invalid vision coordinates")
        }
    }
    suspend fun analyzeImage(
        jpegBytes: ByteArray,
        question: String,
        apiKey: String,
        preferredModel: String = KayaCloudStt.DEFAULT_MODEL,
    ): String {
        require(apiKey.isNotBlank()) { "Gemini API key saved nahi hai. Settings mein Gemini key daalo." }
        require(jpegBytes.isNotEmpty()) { "Image khaali hai." }
        require(jpegBytes.size <= 18 * 1024 * 1024) { "Image bahut badi hai (compress karke chhoti karo)." }
        val base64 = android.util.Base64.encodeToString(jpegBytes, android.util.Base64.NO_WRAP)
        val available = KayaCloudStt.listAvailableModels(apiKey)
        val models = KayaCloudStt.orderSttModels(preferredModel, available)
        var lastError: Throwable? = null
        for (model in models) {
            try {
                return analyzeOnce(base64, question, apiKey, model)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                lastError = failure
                val msg = failure.message.orEmpty()
                val modelGone = msg.contains("HTTP 404") || msg.contains("not found", ignoreCase = true) ||
                    msg.contains("not supported", ignoreCase = true)
                if (!modelGone) throw failure
            }
        }
        throw IllegalStateException("Vision model nahi mila. Last error: ${lastError?.message?.take(180)}")
    }

    fun buildRequestJson(base64Jpeg: String, question: String): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        val prompt = "Tum Kaya ho. Sirf photo mein jo dikh raha hai usi ke hisaab se jawab do. " +
            "Pakka na ho to saaf bolo ki pakka nahi pata. Kisi vyakti ka naam ya pehchan mat guess karo. " +
            "Jawab chhota aur seedha rakho.\n\nUser ka sawal: ${question.trim()}"
        return """{"contents":[{"parts":[{"text":"${esc(prompt)}"},""" +
            """{"inlineData":{"mimeType":"image/jpeg","data":"$base64Jpeg"}}]}],""" +
            """"generationConfig":{"temperature":0.2}}"""
    }

    private suspend fun analyzeOnce(base64: String, question: String, apiKey: String, model: String): String =
        withContext(Dispatchers.IO) {
            val connection = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"))
                .openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 120_000
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { connection.disconnect() }
            }
            try {
                coroutineContext.ensureActive()
                connection.outputStream.use {
                    it.write(buildRequestJson(base64, question).toByteArray(Charsets.UTF_8))
                }
                coroutineContext.ensureActive()
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream?.use {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
                }.orEmpty()
                coroutineContext.ensureActive()
                if (status !in 200..299) {
                    throw IllegalStateException("Gemini Vision HTTP $status: ${KayaCloudStt.errorMessageOf(responseText)}")
                }
                val parts = JSONObject(responseText).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val builder = StringBuilder()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        builder.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
                builder.toString().trim().ifBlank { throw IllegalStateException("Vision response khaali aaya.") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                cancelHook?.dispose()
                connection.disconnect()
            }
        }
}
