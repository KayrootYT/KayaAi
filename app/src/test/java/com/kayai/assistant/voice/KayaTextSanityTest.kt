package com.kayai.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaTextSanityTest {
    @Test
    fun acceptsRealHinglishEnglishAndHindi() {
        assertTrue(KayaTextSanity.isPlausible("namaste kaya kaise ho"))
        assertTrue(KayaTextSanity.isPlausible("aaj mausam bahut achha hai"))
        assertTrue(KayaTextSanity.isPlausible("what is the weather today"))
        assertTrue(KayaTextSanity.isPlausible("mujhe ek glass paani chahiye"))
        assertTrue(KayaTextSanity.isPlausible("नमस्ते काया कैसे हो"))
        assertTrue(KayaTextSanity.isPlausible("यह बहुत अच्छा है"))
        assertTrue(KayaTextSanity.isPlausible("hello kayaGood morning"))
    }

    @Test
    fun rejectsCharacterSoupFromWeakModel() {
        // Screenshot-style garbage: long unbroken mixed-script fragments, repeated chunks.
        val soup = "fाइbझशाडऔडऔडथझऔथअऔथथ? थऔbझ5झा5झ50ुI औशाबय55य56कझ5झाबट5क्रडौर6?ोfझाट?थ?"
        assertFalse(KayaTextSanity.isPlausible(soup))
        val repeated = "थअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअथअ"
        assertFalse(KayaTextSanity.isPlausible(repeated))
        val noSpaces = "कझशाबय55य56कझ5झाबट5क्रडौर6fझाटथअऔडथझऔथअऔथथझशाडऔड"
        assertFalse(KayaTextSanity.isPlausible(noSpaces))
    }

    @Test
    fun rejectsEmptyAndPunctuationOnly() {
        assertFalse(KayaTextSanity.isPlausible(""))
        assertFalse(KayaTextSanity.isPlausible("   "))
        assertFalse(KayaTextSanity.isPlausible("???"))
        assertFalse(KayaTextSanity.isPlausible("a"))
    }

    @Test
    fun modelLexiconRescuesTrainedPhrase() {
        val lexicon = setOf("photosynthesis", "plants", "sunlight", "green", " leaves")
        assertTrue(KayaTextSanity.isPlausible("photosynthesis plants sunlight green leaves", lexicon))
        assertTrue(KayaTextSanity.isPlausible("photosynthesis", lexicon))
        assertFalse(KayaTextSanity.isPlausible("zxqvbnm", lexicon))
    }

    @Test
    fun repeatedSingleFragmentScoresLow() {
        assertFalse(KayaTextSanity.isPlausible("kaya kaya kaya kaya kaya kaya kaya kaya kaya kaya"))
    }
}
