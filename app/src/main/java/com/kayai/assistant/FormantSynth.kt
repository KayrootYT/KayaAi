package com.kayai.assistant

import com.kayai.assistant.voice.KayaProsodyMlp
import com.kayai.assistant.voice.KayaSpeakerVoiceProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * KayAI's own text-to-speech synthesizer (no system TTS, no network, no model file).
 * Text (Devanagari or Hinglish) -> phonemes -> formant (source-filter) synthesis -> 16 kHz PCM.
 * The voice is intelligible but robotic: it is rule-based, not neural.
 * [synthNeural] adds a trained speaker profile + prosody MLP on top (see voice/KayaNeuralVoice*).
 */
internal class FormantSynth(private val rate: Int = 16_000) {
    init { require(rate in 8_000..48_000) { "Unsupported synthesis sample rate." } }
    var pitch = 118f
        set(value) { field = if (value.isFinite()) value.coerceIn(50f, 500f) else 118f }
    var speed = 1.0f
        set(value) { field = if (value.isFinite()) value.coerceIn(0.35f, 2.0f) else 1.0f }

    private class Ph(val f1: Float, val f2: Float, val f3: Float, val ms: Float,
                     val voice: Float, val noise: Float, val nf: Float, val nbw: Float)
    private class Place(val nf: Float, val loc: Float)
    private class Stop(val place: Place, val voiced: Boolean, val aspirated: Boolean)

    private class Resonator {
        var a = 0f; var b = 0f; var c = 0f; private var y1 = 0f; private var y2 = 0f
        fun set(f: Float, bw: Float, fs: Int) {
            c = -exp(-2.0 * PI * bw / fs).toFloat()
            b = (2.0 * exp(-PI * bw / fs) * cos(2.0 * PI * f / fs)).toFloat()
            a = 1f - b - c
        }
        fun run(x: Float): Float { val y = a * x + b * y1 + c * y2; y2 = y1; y1 = y; return y }
    }

    private fun v(f1: Float, f2: Float, f3: Float, ms: Float) = Ph(f1, f2, f3, ms, 1f, 0f, 0f, 0f)
    private val vowels = mapOf(
        "a" to v(620f, 1250f, 2550f, 75f), "A" to v(780f, 1200f, 2500f, 150f),
        "i" to v(320f, 2200f, 2950f, 80f), "I" to v(290f, 2350f, 3100f, 150f),
        "u" to v(350f, 900f, 2300f, 80f), "U" to v(310f, 800f, 2200f, 150f),
        "e" to v(450f, 2000f, 2700f, 140f), "E" to v(680f, 1750f, 2550f, 160f),
        "o" to v(450f, 850f, 2400f, 140f), "O" to v(620f, 1000f, 2400f, 160f),
    )
    private val labial = Place(1200f, 800f); private val dental = Place(4200f, 1700f)
    private val retro = Place(2800f, 1500f); private val palatal = Place(3600f, 2000f); private val velar = Place(2300f, 1500f)
    private val stops = mapOf(
        "k" to Stop(velar, false, false), "kh" to Stop(velar, false, true), "g" to Stop(velar, true, false), "gh" to Stop(velar, true, true),
        "c" to Stop(palatal, false, false), "ch" to Stop(palatal, false, true), "j" to Stop(palatal, true, false), "jh" to Stop(palatal, true, true),
        "T" to Stop(retro, false, false), "Th" to Stop(retro, false, true), "D" to Stop(retro, true, false), "Dh" to Stop(retro, true, true),
        "t" to Stop(dental, false, false), "th" to Stop(dental, false, true), "d" to Stop(dental, true, false), "dh" to Stop(dental, true, true),
        "p" to Stop(labial, false, false), "ph" to Stop(labial, false, true), "b" to Stop(labial, true, false), "bh" to Stop(labial, true, true),
    )
    private fun sonorant(f1: Float, f2: Float, f3: Float, ms: Float, voice: Float = 1f) = Ph(f1, f2, f3, ms, voice, 0f, 0f, 0f)
    private fun fric(nf: Float, ms: Float, voice: Float, amp: Float) = Ph(400f, 1500f, 2500f, ms, voice, amp, nf, 2600f)
    private val others = mapOf(
        "m" to listOf(sonorant(250f, 1000f, 2200f, 70f, 0.55f)), "n" to listOf(sonorant(250f, 1600f, 2600f, 65f, 0.55f)),
        "N" to listOf(sonorant(250f, 1300f, 2400f, 65f, 0.55f)), "y" to listOf(sonorant(290f, 2200f, 3000f, 60f)),
        "r" to listOf(sonorant(480f, 1350f, 1700f, 40f)), "l" to listOf(sonorant(360f, 1150f, 2500f, 60f)),
        "v" to listOf(sonorant(320f, 850f, 2200f, 55f)),
        "s" to listOf(fric(6200f, 105f, 0f, 0.8f)), "S" to listOf(fric(3300f, 105f, 0f, 0.8f)),
        "h" to listOf(Ph(600f, 1400f, 2500f, 70f, 0.35f, 0.5f, 1500f, 3000f)),
        "f" to listOf(fric(5000f, 90f, 0f, 0.5f)), "z" to listOf(fric(6000f, 90f, 0.5f, 0.6f)), "x" to listOf(fric(2200f, 90f, 0f, 0.6f)),
        "." to listOf(sonorant(500f, 1500f, 2500f, 330f, 0f)), "," to listOf(sonorant(500f, 1500f, 2500f, 160f, 0f)),
        "_" to listOf(sonorant(500f, 1500f, 2500f, 30f, 0f)),
    )

    private fun expand(key: String): List<Ph> {
        vowels[key]?.let { return listOf(it) }
        others[key]?.let { return it }
        val s = stops[key] ?: return emptyList()
        val out = mutableListOf(Ph(500f, s.place.loc, 2600f, 45f, if (s.voiced) 0.18f else 0f, 0f, 0f, 0f))
        val burstMs = if (s.place === palatal) 32f else 12f
        out += Ph(500f, s.place.loc, 2600f, burstMs, 0f, 0.9f, s.place.nf, 2000f)
        if (s.aspirated) out += Ph(600f, 1400f, 2500f, 50f, if (s.voiced) 0.5f else 0.2f, 0.5f, 1500f, 2500f)
        return out
    }

    private val devaConsonants = mapOf(
        0x15 to "k", 0x16 to "kh", 0x17 to "g", 0x18 to "gh", 0x19 to "N", 0x1A to "c", 0x1B to "ch", 0x1C to "j", 0x1D to "jh", 0x1E to "n",
        0x1F to "T", 0x20 to "Th", 0x21 to "D", 0x22 to "Dh", 0x23 to "n", 0x24 to "t", 0x25 to "th", 0x26 to "d", 0x27 to "dh", 0x28 to "n",
        0x2A to "p", 0x2B to "ph", 0x2C to "b", 0x2D to "bh", 0x2E to "m", 0x2F to "y", 0x30 to "r", 0x31 to "r", 0x32 to "l", 0x33 to "l",
        0x34 to "l", 0x35 to "v", 0x36 to "S", 0x37 to "S", 0x38 to "s", 0x39 to "h",
    )
    private val nuktaForms = mapOf(0x58 to "k", 0x59 to "x", 0x5A to "g", 0x5B to "z", 0x5C to "D", 0x5D to "Dh", 0x5E to "f", 0x5F to "y")
    private val devaVowels = mapOf(0x05 to "a", 0x06 to "A", 0x07 to "i", 0x08 to "I", 0x09 to "u", 0x0A to "U", 0x0F to "e", 0x10 to "E", 0x13 to "o", 0x14 to "O", 0x0D to "E", 0x11 to "O")
    private val matras = mapOf(0x3E to "A", 0x3F to "i", 0x40 to "I", 0x41 to "u", 0x42 to "U", 0x47 to "e", 0x48 to "E", 0x4B to "o", 0x4C to "O", 0x45 to "E", 0x49 to "O")
    private val latinDigraphs = listOf("chh" to "ch", "kh" to "kh", "gh" to "gh", "ch" to "c", "jh" to "jh", "th" to "th", "dh" to "dh", "ph" to "ph", "bh" to "bh", "sh" to "S",
        "aa" to "A", "ee" to "I", "ii" to "I", "oo" to "U", "uu" to "U", "ai" to "E", "au" to "O")
    private val latinSingles = mapOf('a' to "a", 'e' to "e", 'i' to "i", 'o' to "o", 'u' to "u", 'b' to "b", 'c' to "k", 'd' to "d", 'f' to "f", 'g' to "g",
        'h' to "h", 'j' to "j", 'k' to "k", 'l' to "l", 'm' to "m", 'n' to "n", 'p' to "p", 'q' to "k", 'r' to "r", 's' to "s", 't' to "t",
        'v' to "v", 'w' to "v", 'y' to "y", 'z' to "z")

    private fun isVowel(k: String) = k in vowels || k == "a~"

    private val digitWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

    /** Phoneme keys for a plain Latin word (used for digit words like "five"). */
    private fun latinKeysForWord(lowerWord: String, out: MutableList<String>) {
        var i = 0
        while (i < lowerWord.length) {
            val d = latinDigraphs.firstOrNull { lowerWord.startsWith(it.first, i) }
            if (d != null) {
                out += d.second
                i += d.first.length
            } else {
                latinSingles[lowerWord[i]]?.let { out += it }
                i++
            }
        }
    }

    private fun wordToKeys(word: String): List<String> {
        val t = mutableListOf<String>()
        val lower = word.lowercase()
        var i = 0
        while (i < word.length) {
            val cp = word[i].code
            if (cp in 0x900..0x97F) {
                val low = cp - 0x900
                when {
                    cp in 0x0966..0x096F -> latinKeysForWord(digitWords[cp - 0x0966], t)
                    low in devaConsonants -> { t += devaConsonants.getValue(low); t += "a~" }
                    low in nuktaForms -> { t += nuktaForms.getValue(low); t += "a~" }
                    low in devaVowels -> t += devaVowels.getValue(low)
                    low in matras -> { if (t.lastOrNull() == "a~") t.removeAt(t.lastIndex); t += matras.getValue(low) }
                    low == 0x4D -> if (t.lastOrNull() == "a~") t.removeAt(t.lastIndex)
                    low == 0x02 || low == 0x01 -> t += "n"
                    low == 0x03 -> t += "h"
                }
                i++
            } else if (lower[i] in '0'..'9') {
                latinKeysForWord(digitWords[lower[i].digitToInt()], t)
                i++
            } else {
                val d = latinDigraphs.firstOrNull { lower.startsWith(it.first, i) }
                if (d != null) { t += d.second; i += d.first.length }
                else {
                    val rawKey = latinSingles[lower[i]]
                    val k = when {
                        lower[i] == 'c' && i + 1 < lower.length && lower[i + 1] in "eiy" -> "s"
                        lower[i] == 'g' && i + 1 < lower.length && lower[i + 1] in "eiy" -> "j"
                        else -> rawKey
                    }
                    if (k == "a" && i == lower.lastIndex && lower.length > 1) t += "A" else if (k != null) t += k
                    i++
                }
            }
        }
        var n = 0
        while (n < t.size) {
            if (t[n] == "a~") {
                val last = n == t.lastIndex
                val hasVowelBefore = t.take(n).any { isVowel(it) }
                val inner = n + 2 < t.size && !isVowel(t[n + 1]) && isVowel(t[n + 2])
                if (last || (hasVowelBefore && inner)) { t.removeAt(n); continue }
                t[n] = "a"
            }
            n++
        }
        return t
    }

    private fun toPhones(text: String): List<Ph> {
        val out = mutableListOf<Ph>()
        val word = StringBuilder()
        fun flush() { if (word.isNotEmpty()) { wordToKeys(word.toString()).forEach { out += expand(it) }; word.clear() } }
        for (ch in text) {
            when {
                ch.isLetter() || ch.isDigit() || ch.code in 0x900..0x97F -> word.append(ch)
                ch == '.' || ch == '!' || ch == '?' || ch == '।' -> { flush(); out += expand(".") }
                ch == ',' || ch == ';' || ch == ':' -> { flush(); out += expand(",") }
                ch.isWhitespace() -> { flush(); out += expand("_") }
            }
        }
        flush()
        return out
    }

    private class NP(val ph: Ph, val key: String, val wordLen: Int, val wordStart: Boolean)

    private fun toPhoneKeys(text: String): List<NP> {
        val out = mutableListOf<NP>()
        val word = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) {
                val keys = wordToKeys(word.toString())
                keys.forEachIndexed { idx, k ->
                    expand(k).forEach { ph -> out += NP(ph, k, keys.size, idx == 0) }
                }
                word.clear()
            }
        }
        for (ch in text) {
            when {
                ch.isLetter() || ch.isDigit() || ch.code in 0x900..0x97F -> word.append(ch)
                ch == '.' || ch == '!' || ch == '?' || ch == '\u0964' -> { flush(); expand(".").forEach { out += NP(it, ".", 1, false) } }
                ch == ',' || ch == ';' || ch == ':' -> { flush(); expand(",").forEach { out += NP(it, ",", 1, false) } }
                ch.isWhitespace() -> { flush(); expand("_").forEach { out += NP(it, "_", 1, false) } }
            }
        }
        flush()
        return out
    }

    /**
     * Neural-prosody synthesis: [KayaProsodyMlp] predicts per-phoneme pitch/duration,
     * [KayaSpeakerVoiceProfile] supplies base pitch, pitch range and vocal-tract scale.
     * Deterministic for a given [seed]. Falls back gracefully when profile/mlp are null.
     */
    fun synthNeural(
        text: String,
        profile: KayaSpeakerVoiceProfile? = null,
        mlp: KayaProsodyMlp? = null,
        seed: Long = 12345L,
    ): ShortArray {
        val phones = toPhoneKeys(text)
        if (phones.isEmpty()) return ShortArray(0)
        val tract = (profile?.tractScale ?: 1f).coerceIn(0.7f, 1.35f)
        val baseF0 = if (profile != null) pitch else pitch
        val isQuestion = text.contains('?') || text.contains('\u061F')
        val isExclaim = text.contains('!')
        val rng = Random(seed)
        data class Seg(val np: NP, val samples: Int, val targetF0: Float)
        val segs = phones.mapIndexed { index, np ->
            val progress = if (phones.size <= 1) 0f else index.toFloat() / (phones.size - 1)
            val prediction = mlp?.predict(
                KayaProsodyMlp.features(
                    position = progress,
                    isQuestion = isQuestion,
                    isExclaim = isExclaim,
                    isVowel = isVowel(np.key),
                    isWordStart = np.wordStart,
                    wordLength = np.wordLen,
                    sentenceLength = text.length,
                    isSentenceEnd = index == phones.lastIndex,
                )
            )
            val logF0 = (prediction?.logF0Offset ?: 0f) - 0.16f * progress +
                if (isQuestion && progress > 0.8f) ((progress - 0.8f) / 0.2f) * 0.14f else 0f
            val durMult = exp((prediction?.logDurationMultiplier ?: 0f).toDouble()).toFloat()
            val n = ((np.ph.ms * durMult / speed) * rate / 1000).toInt().coerceAtLeast(1)
            Seg(np, n, (baseF0 * exp(logF0.toDouble())).toFloat().coerceIn(55f, 420f))
        }
        val total = segs.sumOf { it.samples }
        val pcm = FloatArray(total)
        val formants = Array(3) { Resonator() }
        val noiseRes = Resonator()
        val cur = floatArrayOf(500f * tract, 1500f * tract, 2500f * tract, 0f, 0f, 1500f, 2000f)
        var phase = 0f; var prevPulse = 0f; var prevNoise = 0f; var pos = 0
        var curF0 = segs.first().targetF0
        for (seg in segs) {
            val ph = seg.np.ph
            val target = floatArrayOf(
                (ph.f1 * tract).coerceAtMost(1600f),
                (ph.f2 * tract).coerceAtMost(3600f),
                (ph.f3 * tract).coerceAtMost(5000f),
                ph.voice, ph.noise,
                if (ph.nf > 0) ph.nf else cur[5],
                if (ph.nbw > 0) ph.nbw else 2000f,
            )
            for (i in 0 until seg.samples) {
                if (i % 16 == 0) {
                    for (k2 in cur.indices) cur[k2] += (target[k2] - cur[k2]) * 0.10f
                    formants[0].set(cur[0], 95f, rate); formants[1].set(cur[1], 130f, rate); formants[2].set(cur[2], 190f, rate)
                    noiseRes.set(cur[5], cur[6], rate)
                }
                curF0 += (seg.targetF0 - curF0) * 0.03f
                val vibrato = 1f + 0.005f * sin(2.0 * PI * 5.2 * pos / rate).toFloat()
                val f0 = curF0 * vibrato * (1f + 0.006f * (rng.nextFloat() - 0.5f))
                phase += f0 / rate; if (phase >= 1f) phase -= 1f
                val pulse = if (phase < 0.6f) sin(PI * phase / 0.6).toFloat() else 0f
                val shaped = pulse * pulse
                val glottal = (pulse - prevPulse) * 2.4f + (shaped - 0.28f) * 1.15f; prevPulse = pulse
                var tractOut = glottal
                for (f in formants) tractOut = f.run(tractOut)
                val nz = noiseRes.run(rng.nextFloat() * 2f - 1f)
                val hp = nz - prevNoise; prevNoise = nz
                // Slight aspiration noise on voiced sounds makes the excitation less buzzy.
                pcm[pos++] = tractOut * cur[3] * 0.9f + hp * (cur[4] * 1.4f + cur[3] * 0.06f)
            }
        }
        var peak = 0f
        for (sample in pcm) peak = max(peak, abs(sample))
        val gain = if (peak > 0f) 24_000f / peak else 0f
        return ShortArray(total) { (pcm[it] * gain).toInt().coerceIn(-32768, 32767).toShort() }
    }

    fun synth(text: String): ShortArray {
        val phones = toPhones(text)
        if (phones.isEmpty()) return ShortArray(0)
        val total = phones.sumOf { (it.ms / speed * rate / 1000).toInt() }
        val pcm = FloatArray(total)
        val formants = Array(3) { Resonator() }
        val noiseRes = Resonator()
        val cur = floatArrayOf(500f, 1500f, 2500f, 0f, 0f, 1500f, 2000f)
        var phase = 0f; var prevPulse = 0f; var prevNoise = 0f; var pos = 0
        for (ph in phones) {
            val n = (ph.ms / speed * rate / 1000).toInt()
            val target = floatArrayOf(ph.f1, ph.f2, ph.f3, ph.voice, ph.noise, if (ph.nf > 0) ph.nf else cur[5], if (ph.nbw > 0) ph.nbw else 2000f)
            for (i in 0 until n) {
                if (i % 16 == 0) {
                    for (k in cur.indices) cur[k] += (target[k] - cur[k]) * 0.09f
                    formants[0].set(cur[0], 100f, rate); formants[1].set(cur[1], 135f, rate); formants[2].set(cur[2], 195f, rate)
                    noiseRes.set(cur[5], cur[6], rate)
                }
                val progress = pos.toFloat() / total
                val vibrato = 1f + 0.005f * sin(2.0 * PI * 5.2 * pos / rate).toFloat()
                val f0 = pitch * (1.12f - 0.3f * progress) * vibrato * (1f + 0.006f * (Random.nextFloat() - 0.5f))
                phase += f0 / rate; if (phase >= 1f) phase -= 1f
                val pulse = if (phase < 0.6f) sin(PI * phase / 0.6).toFloat() else 0f
                val shaped = pulse * pulse
                val glottal = (pulse - prevPulse) * 2.4f + (shaped - 0.28f) * 1.15f; prevPulse = pulse
                var tract = glottal
                for (f in formants) tract = f.run(tract)
                val nz = noiseRes.run(Random.nextFloat() * 2f - 1f)
                val hp = nz - prevNoise; prevNoise = nz
                pcm[pos++] = tract * cur[3] * 0.9f + hp * cur[4] * 1.4f
            }
        }
        var peak = 0f
        for (s in pcm) peak = max(peak, abs(s))
        val gain = if (peak > 0f) 24_000f / peak else 0f
        return ShortArray(total) { (pcm[it] * gain).toInt().coerceIn(-32768, 32767).toShort() }
    }
}
