package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class KayaNeuralVoiceTest {
    @Test
    fun pitchEstimatorTracksSteadyTone() {
        val pcm = ShortArray(8_000) { i -> (9_000 * sin(2.0 * PI * 180.0 * i / 16_000.0)).toInt().toShort() }
        val pitches = KayaPitchEstimator.estimate(pcm)
        val voiced = KayaPitchEstimator.voicedValues(pitches)
        assertTrue("expected voiced frames, got ${voiced.size}", voiced.size > 20)
        val median = KayaPitchEstimator.medianOrNull(voiced)!!
        assertTrue("median $median not near 180Hz", median in 160f..205f)
    }

    @Test
    fun pitchEstimatorReturnsSilenceForQuietAudio() {
        val pitches = KayaPitchEstimator.estimate(ShortArray(8_000))
        assertTrue(pitches.all { it == null })
    }

    @Test
    fun pitchEstimatorDistinguishesLowerPitch() {
        val low = KayaPitchEstimator.estimate(KayaNeuralVoiceTrainerCore.syntheticTone(105f, 105f, 0.6))
        val high = KayaPitchEstimator.estimate(KayaNeuralVoiceTrainerCore.syntheticTone(240f, 240f, 0.6))
        val lowMedian = KayaPitchEstimator.medianOrNull(KayaPitchEstimator.voicedValues(low))!!
        val highMedian = KayaPitchEstimator.medianOrNull(KayaPitchEstimator.voicedValues(high))!!
        assertTrue(lowMedian in 90f..122f)
        assertTrue(highMedian in 215f..268f)
        assertTrue(highMedian > lowMedian * 1.7f)
    }

    @Test
    fun prosodyMlpTrainsAndPredictionsStayBounded() {
        val mlp = KayaProsodyMlp()
        val featureSets = listOf(
            KayaProsodyMlp.features(0.1f, false, false, true, true, 4, 40, false) to (0.12f to 0.05f),
            KayaProsodyMlp.features(0.9f, true, false, true, false, 3, 40, true) to (0.28f to -0.05f),
            KayaProsodyMlp.features(0.5f, false, false, false, false, 2, 40, false) to (-0.10f to 0.10f),
        )
        var firstLoss = Float.MAX_VALUE
        var lastLoss = Float.MAX_VALUE
        repeat(60) { epoch ->
            var sum = 0f
            featureSets.forEach { (feat, target) ->
                sum += mlp.trainStep(feat, target.first, target.second, learningRate = 0.08f)
            }
            if (epoch == 0) firstLoss = sum / featureSets.size
            lastLoss = sum / featureSets.size
        }
        assertTrue("loss should drop: first=$firstLoss last=$lastLoss", lastLoss < firstLoss)
        assertTrue(mlp.trainingSteps > 0)
        featureSets.forEach { (feat, _) ->
            val pred = mlp.predict(feat)
            assertTrue(pred.logF0Offset.isFinite())
            assertTrue(pred.logDurationMultiplier.isFinite())
            assertTrue(abs(pred.logF0Offset) <= KayaProsodyMlp.MAX_LOG_F0 + 0.0001f)
            assertTrue(abs(pred.logDurationMultiplier) <= KayaProsodyMlp.MAX_LOG_DUR + 0.0001f)
        }
    }

    private fun abs(v: Float) = kotlin.math.abs(v)

    @Test
    fun prosodyMlpEncodeDecodeRoundTrip() {
        val mlp = KayaProsodyMlp()
        val feat = KayaProsodyMlp.features(0.3f, true, false, true, true, 5, 60, false)
        mlp.trainStep(feat, 0.15f, 0.05f)
        val before = mlp.predict(feat)
        val decoded = KayaProsodyMlp.decode(mlp.encode())
        assertNotNull(decoded)
        val after = decoded!!.predict(feat)
        assertEquals(before.logF0Offset, after.logF0Offset, 0.00001f)
        assertEquals(before.logDurationMultiplier, after.logDurationMultiplier, 0.00001f)
        assertEquals(mlp.trainingSteps, decoded.trainingSteps)
        assertNull(KayaProsodyMlp.decode("garbage"))
        assertNull(KayaProsodyMlp.decode(""))
    }

    @Test
    fun trainerLearnsProfileFromSyntheticSamples() {
        val samples = listOf(
            KayaPcmSample(KayaNeuralVoiceTrainerCore.syntheticTone(165f, 205f, 1.4), "Namaste Kaya, kaise ho aap"),
            KayaPcmSample(KayaNeuralVoiceTrainerCore.syntheticTone(175f, 215f, 1.4), "Aaj mausam bahut achha hai"),
            KayaPcmSample(KayaNeuralVoiceTrainerCore.syntheticTone(170f, 200f, 1.4), "Kya tum kal aa sakte ho?"),
            KayaPcmSample(KayaNeuralVoiceTrainerCore.syntheticTone(168f, 208f, 1.4), "Mujhe ek glass paani chahiye"),
        )
        val result = KayaNeuralVoiceTrainerCore.train(samples, epochs = 12)
        assertEquals(4, result.samplesUsed)
        assertTrue(result.isTrained)
        assertTrue(result.profile.medianF0Hz in 160f..225f)
        assertTrue(result.profile.f0LowHz <= result.profile.medianF0Hz)
        assertTrue(result.profile.f0HighHz >= result.profile.medianF0Hz)
        assertTrue(result.profile.tractScale in 0.7f..1.35f)
        assertTrue(result.finalLoss < result.initialLoss)
        assertTrue(result.voicedFrames >= KayaNeuralVoiceTrainerCore.MIN_VOICED_FRAMES)
    }

    @Test
    fun trainerRejectsTooFewSamples() {
        val samples = listOf(
            KayaPcmSample(KayaNeuralVoiceTrainerCore.syntheticTone(180f, 190f, 1.0), "ek hi sample hai ye"),
        )
        val error = runCatching { KayaNeuralVoiceTrainerCore.train(samples, epochs = 2) }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("valid samples"))
    }

    @Test
    fun trainerRejectsSilentSamples() {
        val samples = (1..4).map {
            KayaPcmSample(ShortArray(16_000), "khamosh sample number $it hai")
        }
        val error = runCatching { KayaNeuralVoiceTrainerCore.train(samples, epochs = 2) }.exceptionOrNull()
        assertNotNull(error)
    }

    @Test
    fun defaultProfileIsSaneAndTractScaleMovesWithPitch() {
        assertTrue(KayaSpeakerVoiceProfile.defaultProfile().isSane())
        val lowTract = KayaSpeakerVoiceProfile.tractScaleForF0(85f)
        val highTract = KayaSpeakerVoiceProfile.tractScaleForF0(300f)
        assertTrue(lowTract > highTract)
        val insane = KayaSpeakerVoiceProfile.defaultProfile().copy(medianF0Hz = 999f)
        assertFalse(insane.isSane())
    }

    @Test
    fun neuralSynthProducesDeterministicNonSilentAudio() {
        val synth = com.kayai.assistant.FormantSynth()
        synth.pitch = 185f
        synth.speed = 1.0f
        val a = synth.synthNeural("Namaste! Main Kaya hoon, aap kaise ho?", KayaSpeakerVoiceProfile.defaultProfile(), KayaProsodyMlp(), seed = 777L)
        val b = synth.synthNeural("Namaste! Main Kaya hoon, aap kaise ho?", KayaSpeakerVoiceProfile.defaultProfile(), KayaProsodyMlp(), seed = 777L)
        assertTrue(a.contentEquals(b))
        assertTrue(a.isNotEmpty())
        val rms = kotlin.math.sqrt(a.sumOf { it.toDouble() * it.toDouble() } / a.size.coerceAtLeast(1))
        assertTrue("rms too low: $rms", rms > 500.0)
        val older = synth.synth("Namaste Kaya")
        assertTrue(older.isNotEmpty())
    }

    @Test
    fun neuralSynthWithoutProfileStillWorks() {
        val synth = com.kayai.assistant.FormantSynth()
        val pcm = synth.synthNeural("Simple test line.", null, null, seed = 42L)
        assertTrue(pcm.isNotEmpty())
        assertTrue(pcm.any { it.toInt() != 0 })
    }

    @Test
    fun beamDecodeRunsAndConfidenceIsBounded() {
        val model = KayaAcousticModel(hiddenDim = 24)
        val pcm = KayaNeuralVoiceTrainerCore.syntheticTone(180f, 190f, 0.8)
        val feats = KayaLogMelFrontend.extractFromPcm16(pcm)
        assertTrue(feats.isNotEmpty())
        repeat(3) { model.trainStep(feats, model.tokenizer.encode("kaya"), 0.01f) }
        val detail = model.transcribeDetailed(feats)
        assertEquals(feats.size, detail.frames)
        assertTrue(detail.confidence in 0f..1f)
        assertNotNull(detail.text)
        // Lexicon rerank must not crash and must keep output bounded.
        model.lexiconWords = setOf("kaya", "namaste")
        val withLexicon = model.transcribeDetailed(feats)
        assertNotNull(withLexicon.text)
        assertTrue(withLexicon.text.length < 200)
    }
}
