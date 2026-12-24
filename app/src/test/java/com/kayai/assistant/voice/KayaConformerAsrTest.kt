package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaConformerAsrTest {
    private fun pattern(size: Int, seed: Int = 0): FloatArray =
        FloatArray(size) { i -> (((i + seed * 13) % 7) - 3) * 0.01f }

    private fun layer(d: Int, ff: Int) = KayaConformerAsr.Layer(
        ln1W = FloatArray(d) { 1f }, ln1B = FloatArray(d),
        qW = pattern(d * d), qB = FloatArray(d),
        kW = pattern(d * d, 1), kB = FloatArray(d),
        vW = pattern(d * d, 2), vB = FloatArray(d),
        outW = pattern(d * d, 3), outB = FloatArray(d),
        ln2W = FloatArray(d) { 1f }, ln2B = FloatArray(d),
        ff1W = pattern(d * ff, 4), ff1B = FloatArray(ff),
        ff2W = pattern(ff * d, 5), ff2B = FloatArray(d),
    )

    @Test
    fun forwardSubsamplesAndReturnsVocabLogProbs() {
        val tokenizer = KayaTokenizer()
        val d = 16
        val ff = 32
        val model = KayaConformerAsr(
            tokenizer = tokenizer,
            dModel = d,
            nHead = 4,
            ffDim = ff,
            embedW = pattern(80 * d),
            embedB = FloatArray(d),
            layers = listOf(layer(d, ff)),
            headW = pattern(d * tokenizer.vocabSize),
            headB = FloatArray(tokenizer.vocabSize),
            finalLnW = FloatArray(d) { 1f },
            finalLnB = FloatArray(d),
        )
        val features = Array(20) { FloatArray(40) { 0.05f * it } }
        val logProbs = model.forwardLogProbs(features)
        assertEquals(10, logProbs.size) // x2 subsampling
        assertEquals(tokenizer.vocabSize, logProbs[0].size)
        // Log-softmax rows sum (in prob space) to ~1.
        var sum = 0.0
        for (v in logProbs[0]) sum += kotlin.math.exp(v.toDouble())
        assertTrue(sum in 0.99..1.01)

        val detail = model.transcribeDetailed(features)
        assertEquals(10, detail.frames)
        assertTrue(detail.confidence.isFinite() && detail.confidence in 0f..1f)
    }

    @Test
    fun emptyFeaturesReturnEmptyDetail() {
        val tokenizer = KayaTokenizer()
        val model = KayaConformerAsr(
            tokenizer = tokenizer,
            embedW = FloatArray(80 * 8),
            embedB = FloatArray(8),
            layers = emptyList(),
            headW = FloatArray(8 * tokenizer.vocabSize),
            headB = FloatArray(tokenizer.vocabSize),
            finalLnW = FloatArray(8) { 1f },
            finalLnB = FloatArray(8),
            dModel = 8,
            nHead = 2,
            ffDim = 16,
        )
        assertTrue(model.forwardLogProbs(emptyArray()).isEmpty())
        assertEquals(0, model.transcribeDetailed(emptyArray()).frames)
    }
}
