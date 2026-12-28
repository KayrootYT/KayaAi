package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class KayaVoiceEngineTest {
    @Test
    fun tokenizerEncodesHindiAndCollapsesCtcBlanks() {
        val tok = KayaTokenizer()
        val hindiIds = tok.encode("नमस्ते काया")
        assertTrue(hindiIds.isNotEmpty())
        val hi = tok.encode("hi")
        val decoded = tok.decodeCtc(intArrayOf(0, hi[0], hi[0], 0, hi[1], 0))
        assertEquals("hi", decoded)
    }

    @Test
    fun acousticModelStartsUntrainedAndTrainsWithRealCtcStep() {
        val model = KayaAcousticModel(hiddenDim = 24)
        assertFalse(model.isTrained)
        assertEquals(0, model.trainingSteps)

        val pcm = FloatArray(8_000) { i -> 0.2f * sin(2.0 * PI * 240.0 * i / 16_000.0).toFloat() }
        val feats = KayaLogMelFrontend.extractFromFloat(pcm)
        assertTrue(feats.isNotEmpty())

        val target = model.tokenizer.encode("kaya")
        val loss = model.trainStep(feats, target, learningRate = 0.01f)
        assertNotNull(loss)
        assertTrue(loss!!.isFinite())
        assertTrue(model.isTrained)
        assertEquals(1, model.trainingSteps)

        // Forward & greedy CTC decode work cleanly on trained model
        val logProbs = model.forwardLogProbs(feats)
        assertEquals(feats.size, logProbs.size)
        assertEquals(model.vocabSize, logProbs.first().size)
        val decoded = model.transcribe(feats)
        assertNotNull(decoded)
    }

    @Test
    fun explicitOwnSttSelectionIsNotSilentlyChangedToCloudWhenModelIsMissing() {
        assertEquals(KayaSttBackend.OWN, KayaSttBackend.normalizeBackend(KayaSttBackend.OWN))
    }

    @Test
    fun explicitKayaApiAndCloudSttSelectionsArePreserved() {
        assertEquals(KayaSttBackend.KAYA_API, KayaSttBackend.normalizeBackend(KayaSttBackend.KAYA_API))
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.normalizeBackend(KayaSttBackend.CLOUD))
    }

    @Test
    fun unknownSttBackendUsesDocumentedCloudDefault() {
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.normalizeBackend("unknown"))
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.normalizeBackend(null))
    }

    @Test
    fun levenshteinComputesExactCharacterDistance() {
        assertEquals(0, KayaCtcTrainer.levenshtein("kaya", "kaya"))
        assertEquals(1, KayaCtcTrainer.levenshtein("kaya", "maya"))
        assertEquals(2, KayaCtcTrainer.levenshtein("hi", "hiii"))
    }
}
