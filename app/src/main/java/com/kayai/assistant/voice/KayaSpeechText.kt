package com.kayai.assistant.voice

import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.ai.KayAiSpeechStyle

/**
 * Pure text planner for Kaya's own offline TTS. Cleans model output and breaks it into
 * sentence-sized prosody units with punctuation-aware pauses, speed and pitch factors.
 */
data class KayaSpeechChunk(
    val text: String,
    val pauseAfterMs: Int,
    val rateMultiplier: Float,
    val pitchMultiplier: Float,
)

object KayaSpeechText {
    private val metadata = Regex("""\[\[KAYA_[^\]]{0,200}\]\]""", RegexOption.IGNORE_CASE)
    private val codeFence = Regex("```[\\s\\S]*?```")
    private val markdownLink = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val url = Regex("https?://\\S+")
    private val bullet = Regex("(?m)^\\s*[-*•]\\s+")
    private val emphasis = Regex("[*_#`~>|]+")
    private val emoji = Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\u2600-\\u27BF]+")
    private val spaces = Regex("\\s+")
    private val sentenceEnd = Regex("(?<=[.!?।])\\s+")

    /** Strips markdown/directives/URLs/emojis and expands symbols into speakable Hindi/Hinglish words. */
    fun normalize(raw: String): String {
        val stripped = runCatching {
            KayAiEmotionEngine.stripLeadingTag(KayAiEmotionEngine.interpret(raw).text)
        }.getOrElse { KayAiEmotionEngine.stripLeadingTag(raw) }
        return stripped
            .replace(Regex("^\\s*\\[[a-z_]+:[0-3]\\]\\s*", RegexOption.IGNORE_CASE), " ")
            .replace(metadata, " ")
            .replace(codeFence, " code ")
            .replace(markdownLink) { match -> match.groupValues.getOrElse(1) { "" } }
            .replace(url, " ")
            .replace(bullet, " ")
            .replace(emphasis, " ")
            .replace("…", "...")
            .replace("—", ", ")
            .replace("–", ", ")
            .replace("&", " aur ")
            .replace("%", " percent ")
            .replace("₹", " rupees ")
            .replace("+", " plus ")
            .replace(numberToken) { match -> expandNumberToken(match.value) }
            .replace(abbreviationToken) { match ->
                ABBREVIATIONS[match.value.trimEnd('.').lowercase()] ?: match.value
            }
            .replace(emoji, " ")
            .replace(Regex("\\n+"), ". ")
            .replace(spaces, " ")
            .replace(Regex("(?:\\s*\\.){2,}$"), "...")
            .trim()
    }

    private val numberToken = Regex("""\d[\d,]*(?:\.\d+)?""")
    private val abbreviationToken = Regex(
        """\b(mr|mrs|dr|prof|pls|plz|thx|asap|btw|omg|fyi|approx|vs|etc)\.?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val ABBREVIATIONS = mapOf(
        "mr" to "mister", "mrs" to "missus", "dr" to "doctor", "prof" to "professor",
        "pls" to "please", "plz" to "please", "thx" to "thanks",
        "asap" to "as soon as possible", "btw" to "by the way", "omg" to "oh my god",
        "fyi" to "for your information", "approx" to "approximately",
        "vs" to "versus", "etc" to "etcetera",
    )
    private val SMALL_NUMBERS = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen",
    )
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    private fun cardinalBelowThousand(n: Int): String = when {
        n < 20 -> SMALL_NUMBERS[n]
        n < 100 -> {
            val tens = TENS[n / 10]
            val rest = n % 10
            if (rest == 0) tens else "$tens ${SMALL_NUMBERS[rest]}"
        }
        else -> {
            val hundreds = "${SMALL_NUMBERS[n / 100]} hundred"
            val rest = n % 100
            if (rest == 0) hundreds else "$hundreds ${cardinalBelowThousand(rest)}"
        }
    }

    private fun digitByDigit(digits: String): String =
        digits.map { SMALL_NUMBERS[it.digitToInt()] }.joinToString(" ")

    /** "5" -> "five", "250" -> "two hundred fifty", "2024" -> "two zero two four", "3.5" -> "three point five". */
    fun expandNumberToken(token: String): String {
        val clean = token.replace(",", "")
        val dot = clean.indexOf('.')
        if (dot >= 0) {
            val intPart = clean.substring(0, dot)
            val fracPart = clean.substring(dot + 1)
            val intWords = if (intPart.length <= 3) cardinalBelowThousand(intPart.toIntOrNull() ?: 0) else digitByDigit(intPart)
            return intWords + " point " + digitByDigit(fracPart)
        }
        val value = clean.toIntOrNull() ?: return digitByDigit(clean)
        return if (value < 1000) cardinalBelowThousand(value) else digitByDigit(clean)
    }

    /** Splits cleaned text into natural sentences and shapes rate/pitch by punctuation. */
    fun plan(raw: String, style: KayAiSpeechStyle, baseRate: Float = 1.0f, basePitch: Float = 1.0f): List<KayaSpeechChunk> {
        val normalized = normalize(raw)
        if (normalized.isBlank()) return emptyList()
        val sentences = normalized.split(sentenceEnd)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { sentence -> if (sentence.length <= 220) listOf(sentence) else chunkLongSentence(sentence) }
            .take(40)
        val safeBaseRate = baseRate.coerceIn(0.7f, 1.4f)
        val safeBasePitch = basePitch.coerceIn(0.7f, 1.4f)
        val styleRate = if (style.rate.isFinite()) style.rate else 1f
        val stylePitch = if (style.pitch.isFinite()) style.pitch else 1f
        return sentences.mapIndexed { index, sentence ->
            val isQuestion = sentence.endsWith("?") || sentence.endsWith("؟")
            val isExclaim = sentence.endsWith("!")
            val isEllipsis = sentence.endsWith("...")
            val isLast = index == sentences.lastIndex
            val rate = when {
                isEllipsis -> 0.90f
                isQuestion -> 0.96f
                isExclaim -> 1.03f
                else -> 1.0f
            }
            val pitch = when {
                isQuestion -> 1.05f
                isExclaim -> 1.025f
                isEllipsis -> 0.97f
                else -> 1.0f
            }
            // Deterministic micro-variation keeps multi-sentence answers from sounding flat.
            val wave = ((index % 4) - 1.5f) * 0.006f
            val pause = when {
                isLast -> 0
                isEllipsis -> 360
                isQuestion -> 250
                isExclaim -> 190
                else -> 160
            }
            KayaSpeechChunk(
                text = sentence,
                pauseAfterMs = pause,
                rateMultiplier = (rate * styleRate * (1f + wave) * safeBaseRate).coerceIn(0.65f, 1.5f),
                pitchMultiplier = (pitch * stylePitch * (1f - wave) * safeBasePitch).coerceIn(0.7f, 1.4f),
            )
        }
    }

    private fun chunkLongSentence(sentence: String): List<String> {
        val clauses = sentence.split(Regex("(?<=[,;:])\\s+")).filter { it.isNotBlank() }
        if (clauses.size <= 1) {
            return sentence.chunked(180).map { it.trim() }.filter { it.isNotBlank() }
        }
        val grouped = mutableListOf<String>()
        val current = StringBuilder()
        clauses.forEach { clause ->
            if (current.isEmpty()) {
                current.append(clause)
            } else if (current.length + clause.length + 1 <= 180) {
                current.append(' ').append(clause)
            } else {
                grouped.add(current.toString())
                current.setLength(0)
                current.append(clause)
            }
        }
        if (current.isNotEmpty()) grouped.add(current.toString())
        return grouped
    }
}
