package com.kayai.assistant.voice

import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Dataset quality rules, speaker-independent splitting, audio augmentation and speech
 * error metrics for Kaya's own on-device STT training pipeline. Pure Kotlin (JVM-testable).
 */
object KayaDatasetPolicy {
    val ALLOWED_LANGUAGES = setOf("hindi", "desi_hindi", "khadi_boli", "hinglish", "english", "other")

    const val MIN_DURATION_MS = 350L
    /** Long recordings/videos (up to 30 min) are accepted; the trainer splits them into <=25s chunks. */
    const val MAX_DURATION_MS = 1_800_000L
    const val TRAINING_CHUNK_MAX_MS = 25_000L
    const val MIN_RMS = 120.0
    const val MIN_PEAK = 500
    const val MIN_SPEECH_RATIO = 0.05
    const val MAX_CLIPPED_RATIO = 0.20
    const val MIN_TRANSCRIPT_CHARS = 2
    const val MAX_TRANSCRIPT_CHARS = 400

    data class AudioStats(
        val durationMs: Long,
        val sampleRate: Int,
        val channels: Int,
        val rms: Double,
        val peak: Int,
        val speechRatio: Double,
        val clippedRatio: Double,
    )

    data class SpeakerSplit(
        val trainSpeakers: Set<String>,
        val validationSpeakers: Set<String>,
        val testSpeakers: Set<String>,
    )

    fun sanitizeTranscript(raw: String): String {
        val withoutControl = raw.map { ch -> if (ch.isISOControl()) ' ' else ch }.joinToString("")
        return withoutControl.trim().replace(Regex("\\s+"), " ").take(MAX_TRANSCRIPT_CHARS)
    }

    /** Returns null when valid, otherwise an honest user-facing reason. */
    fun validateTranscript(transcript: String): String? {
        val clean = transcript.trim()
        if (clean.length < MIN_TRANSCRIPT_CHARS) {
            return "Transcript bahut chhota hai (kam se kam $MIN_TRANSCRIPT_CHARS letters)."
        }
        if (clean.length > MAX_TRANSCRIPT_CHARS) {
            return "Transcript bahut lamba hai (max $MAX_TRANSCRIPT_CHARS characters)."
        }
        if (clean.none { it.isLetter() }) {
            return "Transcript mein koi shabd nahi hai."
        }
        return null
    }

    fun sanitizeSpeaker(raw: String): String? {
        val clean = raw.trim().replace(Regex("\\s+"), " ").take(40)
        if (clean.isEmpty()) return null
        if (clean.any { it.isISOControl() }) return null
        return clean
    }

    fun validateLanguage(raw: String): String? =
        if (raw.trim().lowercase(Locale.ROOT) in ALLOWED_LANGUAGES) null
        else "Language '${raw.take(24)}' supported nahi hai."

    fun validateSpeaker(raw: String): String? =
        if (sanitizeSpeaker(raw) == null) "Speaker ID zaroori hai." else null

    /** Estimates audio quality statistics from 16 kHz mono PCM16 samples. */
    fun analyzePcm16(samples: ShortArray, sampleRate: Int = 16_000, channels: Int = 1): AudioStats {
        if (samples.isEmpty() || sampleRate <= 0 || channels <= 0) {
            return AudioStats(0, sampleRate, channels, 0.0, 0, 0.0, 0.0)
        }
        val frame = max(1, sampleRate / 50) // 20 ms
        var sumSquares = 0.0
        var peak = 0
        var clipped = 0
        var activeFrames = 0
        var totalFrames = 0
        var frameSquares = 0.0
        var frameSamples = 0
        for (sample in samples) {
            val value = sample.toInt()
            val absValue = abs(value)
            if (absValue > peak) peak = absValue
            if (absValue >= 32_700) clipped++
            sumSquares += value.toDouble() * value
            frameSquares += value.toDouble() * value
            frameSamples++
            if (frameSamples == frame) {
                val frameRms = sqrt(frameSquares / frameSamples)
                if (frameRms >= 150.0) activeFrames++
                totalFrames++
                frameSquares = 0.0
                frameSamples = 0
            }
        }
        if (frameSamples > 0) {
            if (sqrt(frameSquares / frameSamples) >= 150.0) activeFrames++
            totalFrames++
        }
        val count = samples.size
        return AudioStats(
            durationMs = count * 1000L / sampleRate,
            sampleRate = sampleRate,
            channels = channels,
            rms = sqrt(sumSquares / count),
            peak = peak,
            speechRatio = if (totalFrames == 0) 0.0 else activeFrames.toDouble() / totalFrames,
            clippedRatio = clipped.toDouble() / count,
        )
    }

    /** Returns null when the audio passes quality gates, otherwise a user-facing reason. */
    fun validateAudio(stats: AudioStats): String? {
        if (stats.sampleRate != 16_000 || stats.channels != 1) {
            return "Audio 16 kHz mono PCM16 hona chahiye."
        }
        if (stats.durationMs < MIN_DURATION_MS) {
            return "Audio bahut chhota hai (${stats.durationMs} ms; kam se kam $MIN_DURATION_MS ms)."
        }
        if (stats.durationMs > MAX_DURATION_MS) {
            return "Audio bahut lamba hai (${stats.durationMs / 1000}s; max ${MAX_DURATION_MS / 1000}s). Thoda chhota record karo."
        }
        if (stats.peak < MIN_PEAK || stats.rms < MIN_RMS) {
            return "Audio bahut dheemi/khali hai. Thoda paas aur saaf boliye."
        }
        if (stats.speechRatio < MIN_SPEECH_RATIO) {
            return "Audio mein speech bahut kam hai (mostly silence/noise)."
        }
        if (stats.clippedRatio > MAX_CLIPPED_RATIO) {
            return "Audio clipping ho rahi hai. Volume kam karke dobara record karo."
        }
        return null
    }

    /**
     * Splits long PCM into <= [TRAINING_CHUNK_MAX_MS] chunks, cutting at the quietest
     * 20 ms frame near each boundary so words are rarely sliced mid-syllable.
     * Returns the original as a single chunk when already short enough.
     */
    fun splitPcmBySilence(pcm: ShortArray, sampleRate: Int = 16_000): List<ShortArray> {
        val maxSamples = (TRAINING_CHUNK_MAX_MS * sampleRate / 1000).toInt()
        if (pcm.size <= maxSamples || pcm.isEmpty()) return listOf(pcm)
        val frame = max(1, sampleRate / 50) // 20 ms
        val frameCount = pcm.size / frame
        if (frameCount <= 1) return listOf(pcm)
        val frameRms = DoubleArray(frameCount)
        for (f in 0 until frameCount) {
            var sum = 0.0
            val base = f * frame
            for (i in 0 until frame) { val v = pcm[base + i].toDouble(); sum += v * v }
            frameRms[f] = sqrt(sum / frame)
        }
        val chunks = mutableListOf<ShortArray>()
        var startFrame = 0
        val maxFrames = maxSamples / frame
        while (startFrame < frameCount) {
            val remaining = frameCount - startFrame
            if (remaining <= maxFrames) {
                chunks += pcm.copyOfRange(startFrame * frame, pcm.size)
                break
            }
            // Cut at quietest frame within maxFrames, searching the last 40% of the window.
            val searchFrom = startFrame + (maxFrames * 0.6).toInt()
            val searchTo = startFrame + maxFrames
            var cut = searchTo
            var best = Double.POSITIVE_INFINITY
            for (f in searchFrom until searchTo) {
                if (frameRms[f] < best) { best = frameRms[f]; cut = f }
            }
            val endSample = (cut * frame).coerceIn((startFrame + 1) * frame, pcm.size)
            chunks += pcm.copyOfRange(startFrame * frame, endSample)
            startFrame = endSample / frame
        }
        return chunks.filter { it.isNotEmpty() }
    }

    /**
     * Splits a transcript across audio chunks proportionally to chunk durations,
     * by whole words, so chunk i gets roughly its share of the spoken text.
     */
    fun splitTranscriptAcrossChunks(transcript: String, chunkDurationsMs: List<Long>): List<String> {
        if (chunkDurationsMs.isEmpty()) return emptyList()
        val words = transcript.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return List(chunkDurationsMs.size) { "" }
        val total = chunkDurationsMs.sum().coerceAtLeast(1L)
        val out = mutableListOf<String>()
        var cumulative = 0L
        var wordCursor = 0
        chunkDurationsMs.forEachIndexed { idx, dur ->
            cumulative += dur
            val target = if (idx == chunkDurationsMs.lastIndex) words.size
                else ((cumulative.toFloat() / total) * words.size).toInt().coerceIn(wordCursor, words.size)
            val slice = words.subList(wordCursor, target).joinToString(" ")
            out += slice
            wordCursor = target
        }
        return out
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /**
     * Deterministic speaker-independent split. Every speaker lands in exactly one split, so
     * no speaker appears in both training and evaluation. Requires at least 3 speakers so
     * train, validation and test are all non-empty.
     */
    fun partitionSpeakers(speakers: Collection<String>, seed: Long = 2026L): SpeakerSplit? {
        val unique = speakers.mapNotNull { sanitizeSpeaker(it) }.distinct()
        if (unique.size < 3) return null
        val ranked = unique.sortedBy { stableHash(it, seed) }
        val n = ranked.size
        val testCount = max(1, (n * 0.2).toInt()).coerceAtMost(n - 2)
        val valCount = max(1, (n * 0.2).toInt()).coerceAtMost(n - testCount - 1)
        val trainCount = n - valCount - testCount
        if (trainCount < 1) return null
        val train = ranked.take(trainCount).toSet()
        val validation = ranked.subList(trainCount, trainCount + valCount).toSet()
        val test = ranked.subList(trainCount + valCount, n).toSet()
        return SpeakerSplit(train, validation, test)
    }

    private fun stableHash(speaker: String, seed: Long): Long {
        // FNV-1a 64-bit over seed + normalized speaker: deterministic across JVMs.
        var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        val input = "$seed|${speaker.trim().lowercase(Locale.ROOT)}"
        for (ch in input) {
            hash = hash xor ch.code.toLong()
            hash *= 0x100000001b3L
        }
        return hash
    }

    /** Adds deterministic gain + optional Gaussian noise to PCM16 for training augmentation. */
    fun augment(pcm: ShortArray, seed: Long, gainDb: Float = 0f, snrDb: Float? = null): ShortArray {
        if (pcm.isEmpty()) return ShortArray(0)
        val gain = 10.0.pow(gainDb / 20.0)
        var sum = 0.0
        for (s in pcm) sum += s.toDouble() * s
        val rms = sqrt(sum / pcm.size).coerceAtLeast(1.0)
        val noiseStd = if (snrDb != null) rms * 10.0.pow(-snrDb / 20.0) else 0.0
        val rng = Random(seed)
        return ShortArray(pcm.size) { i ->
            val noise = if (noiseStd > 0.0) (rng.nextDouble() * 2.0 - 1.0) * noiseStd * 1.7320508 else 0.0
            // Uniform triangle approximation above keeps noise bounded while matching std closely.
            val value = pcm[i] * gain + noise
            value.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}

data class KayaSpeechMetrics(val cer: Float, val wer: Float, val samples: Int)

/** Micro-averaged CER/WER, including per-language breakdowns. */
object KayaMetrics {
    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    fun levenshtein(a: List<String>, b: List<String>): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.size
        if (b.isEmpty()) return a.size
        var prev = IntArray(b.size + 1) { it }
        var curr = IntArray(b.size + 1)
        for (i in 1..a.size) {
            curr[0] = i
            for (j in 1..b.size) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.size]
    }

    /** Pairs of (reference, hypothesis) -> micro-averaged CER and WER. */
    fun evaluate(pairs: List<Pair<String, String>>): KayaSpeechMetrics {
        if (pairs.isEmpty()) return KayaSpeechMetrics(1f, 1f, 0)
        var charEdits = 0
        var refChars = 0
        var wordEdits = 0
        var refWords = 0
        for ((reference, hypothesis) in pairs) {
            val ref = normalize(reference)
            val hyp = normalize(hypothesis)
            charEdits += levenshtein(ref, hyp)
            refChars += ref.length
            val refTokens = if (ref.isEmpty()) emptyList() else ref.split(" ")
            val hypTokens = if (hyp.isEmpty()) emptyList() else hyp.split(" ")
            wordEdits += levenshtein(refTokens, hypTokens)
            refWords += refTokens.size
        }
        val cer = if (refChars == 0) (if (charEdits == 0) 0f else 1f) else charEdits.toFloat() / refChars
        val wer = if (refWords == 0) (if (wordEdits == 0) 0f else 1f) else wordEdits.toFloat() / refWords
        return KayaSpeechMetrics(cer, wer, pairs.size)
    }

    /** Groups (language, reference, hypothesis) triples into per-language metrics. */
    fun evaluateByLanguage(items: List<Triple<String, String, String>>): Map<String, KayaSpeechMetrics> {
        return items.groupBy({ it.first.ifBlank { "other" } }, { it.second to it.third })
            .mapValues { (_, pairs) -> evaluate(pairs) }
    }
}

/** Minimum validation bar a model must clear before it can be activated for live voice. */
object KayaModelQuality {
    const val MAX_ACTIVATION_CER = 0.85f
    const val MAX_ACTIVATION_WER = 1.0f

    fun passes(
        validationCer: Float,
        validationWer: Float,
        testCer: Float,
        testWer: Float,
        testSamples: Int,
    ): Boolean {
        if (testSamples < 1) return false
        if (!validationCer.isFinite() || !testCer.isFinite() || !validationWer.isFinite() || !testWer.isFinite()) return false
        return validationCer <= MAX_ACTIVATION_CER &&
            testCer <= MAX_ACTIVATION_CER &&
            validationWer <= MAX_ACTIVATION_WER &&
            testWer <= MAX_ACTIVATION_WER
    }

    /**
     * Completion check that also understands legacy model files: saves from before the
     * completion-metadata fields existed have no "completed" key and were final models,
     * so a trained legacy file counts as complete. Newer saves carry the field explicitly.
     */
    fun isCompleteModel(
        trained: Boolean,
        trainingSteps: Int,
        hasCompletedField: Boolean,
        completedField: Boolean,
        testSamples: Int,
        validationCer: Float,
        testCer: Float,
    ): Boolean {
        if (!trained || trainingSteps <= 0) return false
        if (!hasCompletedField) return true
        if (!completedField) return false
        return testSamples > 0 && validationCer.isFinite() && validationCer >= 0f &&
            testCer.isFinite() && testCer >= 0f
    }

    fun rejectionReason(
        validationCer: Float,
        validationWer: Float,
        testCer: Float,
        testWer: Float,
        testSamples: Int,
    ): String? {
        if (testSamples < 1) return "Test split khali hai (kam se kam 3 speakers chahiye)."
        if (!validationCer.isFinite() || !testCer.isFinite() || !validationWer.isFinite() || !testWer.isFinite()) {
            return "Validation/test metrics abhi compute nahi hue."
        }
        if (validationCer > MAX_ACTIVATION_CER || testCer > MAX_ACTIVATION_CER) {
            return "CER quality gate fail (val ${(validationCer * 100).toInt()}%, test ${(testCer * 100).toInt()}%; max ${(MAX_ACTIVATION_CER * 100).toInt()}%)."
        }
        if (validationWer > MAX_ACTIVATION_WER || testWer > MAX_ACTIVATION_WER) {
            return "WER quality gate fail (val ${(validationWer * 100).toInt()}%, test ${(testWer * 100).toInt()}%)."
        }
        return null
    }
}
