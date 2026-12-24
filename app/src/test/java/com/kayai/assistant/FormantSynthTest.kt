package com.kayai.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class FormantSynthTest {
    private fun rms(pcm: ShortArray): Double =
        sqrt(pcm.sumOf { it.toDouble() * it.toDouble() } / pcm.size.coerceAtLeast(1))

    @Test
    fun digitsAreSpokenNotSilent() {
        val synth = FormantSynth()
        val withDigits = synth.synth("yeh 123 hai")
        val withoutDigits = synth.synth("yeh hai")
        assertTrue("digit audio too short: ${withDigits.size}", withDigits.size > withoutDigits.size + 4000)
        assertTrue("digit audio too quiet", rms(withDigits) > 200.0)
        val onlyDigits = synth.synth("2024")
        assertTrue(onlyDigits.isNotEmpty())
        assertTrue(rms(onlyDigits) > 200.0)
    }

    @Test
    fun devanagariDigitsAreSpoken() {
        val synth = FormantSynth()
        val pcm = synth.synth("५ बजे")
        assertTrue(pcm.isNotEmpty())
        assertTrue(rms(pcm) > 200.0)
    }

    @Test
    fun softCAndGChangePronunciation() {
        val synth = FormantSynth()
        val city = synth.synthNeural("city", null, null, seed = 7L)
        val kity = synth.synthNeural("kity", null, null, seed = 7L)
        assertTrue(city.isNotEmpty() && kity.isNotEmpty())
        assertFalse("soft c should sound different from hard k", city.contentEquals(kity))
    }

    @Test
    fun normalWordsStillSynthesize() {
        val synth = FormantSynth()
        val pcm = synth.synth("Namaste Kaya kaise ho")
        assertTrue(pcm.isNotEmpty())
        assertTrue(rms(pcm) > 200.0)
    }
}
