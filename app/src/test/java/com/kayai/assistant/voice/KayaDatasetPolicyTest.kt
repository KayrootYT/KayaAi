package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class KayaDatasetPolicyTest {
    private fun tone(seconds: Double, amplitude: Short = 8_000, freq: Double = 220.0): ShortArray {
        val count = (16_000 * seconds).toInt()
        return ShortArray(count) { i -> (amplitude * sin(2.0 * PI * freq * i / 16_000.0)).toInt().toShort() }
    }

    @Test
    fun transcriptValidationRejectsBlankShortSymbolsAndTooLong() {
        assertNotNull(KayaDatasetPolicy.validateTranscript(""))
        assertNotNull(KayaDatasetPolicy.validateTranscript("   "))
        assertNotNull(KayaDatasetPolicy.validateTranscript("a"))
        assertNotNull(KayaDatasetPolicy.validateTranscript("123 !!! ..."))
        assertNotNull(KayaDatasetPolicy.validateTranscript("ok " + "x".repeat(KayaDatasetPolicy.MAX_TRANSCRIPT_CHARS)))
        assertNull(KayaDatasetPolicy.validateTranscript("Namaste Kaya"))
        assertNull(KayaDatasetPolicy.validateTranscript("नमस्ते काया"))
        assertEquals("Namaste Kaya", KayaDatasetPolicy.sanitizeTranscript("  Namaste\n\tKaya  "))
    }

    @Test
    fun speakerAndLanguageValidation() {
        assertEquals("speaker_a", KayaDatasetPolicy.sanitizeSpeaker("speaker_a"))
        assertNull(KayaDatasetPolicy.sanitizeSpeaker("  "))
        assertNull(KayaDatasetPolicy.sanitizeSpeaker("bad\u0000id"))
        assertEquals("speaker_a", KayaDatasetPolicy.sanitizeSpeaker(" speaker_a "))
        assertNull(KayaDatasetPolicy.validateLanguage("hinglish"))
        assertNull(KayaDatasetPolicy.validateLanguage("HINDI"))
        assertNotNull(KayaDatasetPolicy.validateLanguage("klingon"))
    }

    @Test
    fun audioQualityPassesCleanSpeechAndRejectsSilentClippedShortAndLong() {
        val good = KayaDatasetPolicy.analyzePcm16(tone(1.0))
        assertEquals(16_000, good.sampleRate)
        assertEquals(1_000L, good.durationMs)
        assertNull(KayaDatasetPolicy.validateAudio(good))

        val silent = KayaDatasetPolicy.analyzePcm16(ShortArray(16_000))
        assertNotNull(KayaDatasetPolicy.validateAudio(silent))

        val short = KayaDatasetPolicy.analyzePcm16(tone(0.1))
        assertNotNull(KayaDatasetPolicy.validateAudio(short))

        val clipped = ShortArray(16_000) { i -> if (i % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        assertNotNull(KayaDatasetPolicy.validateAudio(KayaDatasetPolicy.analyzePcm16(clipped)))

        // 31s is now accepted (trainer chunks long recordings); >30 min is still rejected.
        val thirtyOneSeconds = KayaDatasetPolicy.analyzePcm16(tone(31.0).copyOf(16_000 * 31))
        assertNull(KayaDatasetPolicy.validateAudio(thirtyOneSeconds))
        val tooLong = KayaDatasetPolicy.AudioStats(
            durationMs = KayaDatasetPolicy.MAX_DURATION_MS + 1, sampleRate = 16_000, channels = 1,
            rms = 4_000.0, peak = 9_000, speechRatio = 0.9, clippedRatio = 0.0,
        )
        assertNotNull(KayaDatasetPolicy.validateAudio(tooLong))
    }

    @Test
    fun speakerPartitionIsDeterministicDisjointAndCoversEverySpeaker() {
        val speakers = (1..10).map { "speaker_$it" }
        val split = KayaDatasetPolicy.partitionSpeakers(speakers)
        assertNotNull(split)
        split!!
        val all = split.trainSpeakers + split.validationSpeakers + split.testSpeakers
        assertEquals(speakers.toSet(), all)
        assertEquals(speakers.size, split.trainSpeakers.size + split.validationSpeakers.size + split.testSpeakers.size)
        assertTrue(split.trainSpeakers.isNotEmpty())
        assertTrue(split.validationSpeakers.isNotEmpty())
        assertTrue(split.testSpeakers.isNotEmpty())
        assertTrue(split.trainSpeakers.intersect(split.validationSpeakers).isEmpty())
        assertTrue(split.trainSpeakers.intersect(split.testSpeakers).isEmpty())
        assertTrue(split.validationSpeakers.intersect(split.testSpeakers).isEmpty())

        val again = KayaDatasetPolicy.partitionSpeakers(speakers.reversed())
        assertEquals(split, again)
        assertNull(KayaDatasetPolicy.partitionSpeakers(listOf("a", "b")))
        assertNull(KayaDatasetPolicy.partitionSpeakers(emptyList()))
    }

    @Test
    fun augmentationIsDeterministicAndRespectsGainAndNoise() {
        val pcm = tone(0.5, amplitude = 4_000)
        val a = KayaDatasetPolicy.augment(pcm, seed = 42L, gainDb = -2f, snrDb = 14f)
        val b = KayaDatasetPolicy.augment(pcm, seed = 42L, gainDb = -2f, snrDb = 14f)
        val c = KayaDatasetPolicy.augment(pcm, seed = 43L, gainDb = -2f, snrDb = 14f)
        assertEquals(a.size, pcm.size)
        assertTrue(a.contentEquals(b))
        assertFalse(a.contentEquals(c))

        // 0 dB gain, no noise must preserve samples exactly (within float rounding).
        val unchanged = KayaDatasetPolicy.augment(pcm, seed = 1L, gainDb = 0f, snrDb = null)
        assertTrue(unchanged.contentEquals(pcm))
        // Quiet gain reduces RMS.
        val quiet = KayaDatasetPolicy.augment(pcm, seed = 1L, gainDb = -6f, snrDb = null)
        assertTrue(rms(quiet) < rms(pcm))
    }

    private fun rms(pcm: ShortArray): Double =
        kotlin.math.sqrt(pcm.sumOf { it.toDouble() * it.toDouble() } / pcm.size)

    @Test
    fun metricsComputeCerWerAndLanguageBreakdown() {
        val exact = KayaMetrics.evaluate(listOf("Namaste Kaya" to "namaste kaya"))
        assertEquals(0f, exact.cer, 0.0001f)
        assertEquals(0f, exact.wer, 0.0001f)
        assertEquals(1, exact.samples)

        val oneCharEdit = KayaMetrics.evaluate(listOf("kaya" to "maya"))
        assertEquals(0.25f, oneCharEdit.cer, 0.0001f)
        assertEquals(1.0f, oneCharEdit.wer, 0.0001f)

        val wordEdit = KayaMetrics.evaluate(listOf("ek do teen" to "ek teen"))
        assertEquals(1.0f / 3.0f, wordEdit.wer, 0.0001f)

        val byLanguage = KayaMetrics.evaluateByLanguage(
            listOf(
                Triple("hindi", "namaste", "namaste"),
                Triple("hinglish", "kaya bolo", "kaya bolo"),
                Triple("hinglish", "kal milo", "kal mila"),
            )
        )
        assertEquals(setOf("hindi", "hinglish"), byLanguage.keys)
        assertEquals(1, byLanguage.getValue("hindi").samples)
        assertEquals(2, byLanguage.getValue("hinglish").samples)
        // Two hinglish phrases, one character wrong between 7+8 reference chars.
        assertTrue(byLanguage.getValue("hinglish").cer > 0f)
    }

    @Test
    fun metricsHandleEmptyReferencesAndEmptyPredictions() {
        val empty = KayaMetrics.evaluate(emptyList())
        assertEquals(0, empty.samples)
        val missing = KayaMetrics.evaluate(listOf("kaya" to ""))
        assertEquals(1f, missing.cer, 0.0001f)
        assertEquals(1f, missing.wer, 0.0001f)
    }

    @Test
    fun qualityGateBoundariesAndReasons() {
        assertTrue(KayaModelQuality.passes(0.85f, 1.0f, 0.85f, 1.0f, testSamples = 1))
        assertFalse(KayaModelQuality.passes(0.86f, 0.2f, 0.2f, 0.2f, testSamples = 1))
        assertFalse(KayaModelQuality.passes(0.2f, 0.2f, 0.2f, 1.01f, testSamples = 1))
        assertFalse(KayaModelQuality.passes(0.2f, 0.2f, 0.2f, 0.2f, testSamples = 0))
        assertFalse(KayaModelQuality.passes(Float.NaN, 0.2f, 0.2f, 0.2f, testSamples = 3))
        assertNull(KayaModelQuality.rejectionReason(0.2f, 0.2f, 0.2f, 0.2f, 3))
        assertNotNull(KayaModelQuality.rejectionReason(0.9f, 0.2f, 0.2f, 0.2f, 3))
        assertNotNull(KayaModelQuality.rejectionReason(0.2f, 0.2f, 0.2f, 0.2f, 0))
        assertNotNull(KayaModelQuality.rejectionReason(Float.NaN, 0.2f, 0.2f, 0.2f, 3))
    }

    @Test
    fun sha256MatchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            KayaDatasetPolicy.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun longAudioUpToFiveMinutesIsAcceptedForChunkedTraining() {
        val sixtySeconds = KayaDatasetPolicy.analyzePcm16(tone(60.0).copyOf(16_000 * 60))
        assertNull(KayaDatasetPolicy.validateAudio(sixtySeconds))
        val huge = KayaDatasetPolicy.AudioStats(
            durationMs = KayaDatasetPolicy.MAX_DURATION_MS + 1, sampleRate = 16_000, channels = 1,
            rms = 4_000.0, peak = 9_000, speechRatio = 0.9, clippedRatio = 0.0,
        )
        assertNotNull(KayaDatasetPolicy.validateAudio(huge))
    }

    @Test
    fun splitPcmBySilenceSplitsLongAudioIntoBoundedChunks() {
        // 40 seconds: loud tone, quiet gap in middle, loud tone again.
        val pcm = ShortArray(16_000 * 40)
        val loud = tone(1.0)
        for (second in 0 until 40) {
            if (second in 19..21) continue
            loud.copyInto(pcm, second * 16_000)
        }
        val chunks = KayaDatasetPolicy.splitPcmBySilence(pcm)
        assertTrue("expected >=2 chunks, got ${chunks.size}", chunks.size >= 2)
        chunks.forEach { chunk ->
            assertTrue(chunk.size <= ((KayaDatasetPolicy.TRAINING_CHUNK_MAX_MS * 16).toInt() + 16_000))
        }
        assertEquals(pcm.size, chunks.sumOf { it.size })
    }

    @Test
    fun splitTranscriptAcrossChunksIsProportionalByWords() {
        val slices = KayaDatasetPolicy.splitTranscriptAcrossChunks(
            "ek do teen chaar paanch chhah saat aath nau",
            listOf(10_000L, 10_000L, 10_000L)
        )
        assertEquals(3, slices.size)
        assertEquals("ek do teen", slices[0])
        assertEquals("chaar paanch chhah", slices[1])
        assertEquals("saat aath nau", slices[2])
        assertEquals(slices.joinToString(" "), "ek do teen chaar paanch chhah saat aath nau")
    }

    @Test
    fun splitTranscriptHandlesUnevenDurationsAndEmpty() {
        val slices = KayaDatasetPolicy.splitTranscriptAcrossChunks("alpha beta gamma delta", listOf(30_000L, 10_000L))
        assertEquals(2, slices.size)
        assertTrue(slices[0].split(' ').size >= slices[1].split(' ').size)
        assertEquals(emptyList<String>(), KayaDatasetPolicy.splitTranscriptAcrossChunks("test", emptyList()))
    }

    @Test
    fun legacyTrainedModelsWithoutCompletionFieldCountAsComplete() {
        // Legacy final saves (most user models from before completion metadata):
        assertTrue(KayaModelQuality.isCompleteModel(true, 120, false, false, 0, Float.NaN, Float.NaN))
        // Untrained never complete:
        assertFalse(KayaModelQuality.isCompleteModel(false, 0, false, false, 0, Float.NaN, Float.NaN))
        assertFalse(KayaModelQuality.isCompleteModel(true, 0, false, false, 0, Float.NaN, Float.NaN))
        // Newer explicit-complete saves need test split + finite metrics:
        assertTrue(KayaModelQuality.isCompleteModel(true, 50, true, true, 4, 0.4f, 0.5f))
        assertFalse(KayaModelQuality.isCompleteModel(true, 50, true, true, 0, 0.4f, 0.5f))
        assertFalse(KayaModelQuality.isCompleteModel(true, 50, true, true, 4, Float.NaN, 0.5f))
        // Explicit incomplete checkpoint stays incomplete (resumable, not final):
        assertFalse(KayaModelQuality.isCompleteModel(true, 50, true, false, 4, 0.4f, 0.5f))
    }
}
