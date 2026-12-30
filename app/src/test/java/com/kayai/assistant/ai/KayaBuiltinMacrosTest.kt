package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaBuiltinMacrosTest {
    @Test
    fun registryHasAllFiveMacrosWithExpectedSteps() {
        assertEquals(5, KayaBuiltinMacros.all.size)
        assertEquals(
            setOf("chatgpt image", "gemini image", "gemini video", "chatgpt se poochho", "gemini se poochho"),
            KayaBuiltinMacros.all.map { it.name }.toSet()
        )
        val chatgptImage = KayaBuiltinMacros.byName("chatgpt image")
        assertNotNull(chatgptImage)
        // Optional "New chat" reset must never make a clean screen fail the macro.
        assertTrue(chatgptImage!!.steps.any { it.tool == "tap_text" && it.optional && it.args["text"] == "New chat" })
        // Generation waits must watch screen text instead of fixed long sleeps.
        assertTrue(chatgptImage.steps.any {
            it.tool == "wait_for_screen_text" && it.args["text"] == "Creating image" &&
                it.args["mode"] == "disappear" && it.args["timeout_seconds"] == "300"
        })
        val geminiVideo = KayaBuiltinMacros.byName("gemini video")
        assertTrue(geminiVideo!!.steps.any {
            it.tool == "wait_for_screen_text" && it.args["text"] == "Your video is ready" &&
                it.args["mode"] == "appear" && it.args["timeout_seconds"] == "600"
        })
        // All fixed waits are short; variable waits use wait_for_screen_text.
        assertTrue(KayaBuiltinMacros.all.flatMap { it.steps }.filter { it.tool == "wait" }.all {
            (it.args["seconds"]?.toIntOrNull() ?: 99) <= 15
        })
    }

    @Test
    fun matchesChatGptImageAndExtractsPrompt() {
        val match = KayaBuiltinMacros.match(
            "ChatGPT app me cat ki image generate karo aur gallery me save karo"
        )
        assertNotNull(match)
        assertEquals("chatgpt image", match!!.macro.name)
        assertEquals("cat", match.params["image prompt"])

        val withEkJunk = KayaBuiltinMacros.match("ChatGPT me ek cute cat ki photo banao aur gallery me save karo")
        assertEquals("cute cat", withEkJunk?.params?.get("image prompt"))

        val english = KayaBuiltinMacros.match("Generate an image of a dog in space in ChatGPT and save it")
        assertEquals("chatgpt image", english?.macro?.name)
        assertEquals("a dog in space", english?.params?.get("image prompt"))

        val noResetNeeded = KayaBuiltinMacros.match("ChatGPT me dog in space image banao")
        assertEquals("dog in space", noResetNeeded?.params?.get("image prompt"))
    }

    @Test
    fun matchesGeminiImageAndVideoWithPrompts() {
        val image = KayaBuiltinMacros.match("Gemini app me Images tool se a red car ki image banao aur gallery me save karo")
        assertEquals("gemini image", image?.macro?.name)
        assertEquals("a red car", image?.params?.get("image prompt"))

        val video = KayaBuiltinMacros.match("Gemini me video banao: a cat dancing in the rain")
        assertEquals("gemini video", video?.macro?.name)
        assertEquals("a cat dancing in the rain", video?.params?.get("video prompt"))

        val video2 = KayaBuiltinMacros.match("Gemini me a cat dancing video banao aur save karo")
        assertEquals("gemini video", video2?.macro?.name)
        assertEquals("a cat dancing", video2?.params?.get("video prompt"))
    }

    @Test
    fun matchesQuestionsAndExtractsQuestion() {
        val chatgpt = KayaBuiltinMacros.match("ChatGPT se poochho: bharat ki rajdhani kya hai")
        assertEquals("chatgpt se poochho", chatgpt?.macro?.name)
        assertEquals("bharat ki rajdhani kya hai", chatgpt?.params?.get("sawaal"))

        val gemini = KayaBuiltinMacros.match("Gemini se bharat ki rajdhani kya hai poochho aur jawab batao")
        assertEquals("gemini se poochho", gemini?.macro?.name)
        assertEquals("bharat ki rajdhani kya hai", gemini?.params?.get("sawaal"))

        val ask = KayaBuiltinMacros.match("ChatGPT se poochho ki photo synthesis kya hai")
        assertEquals("chatgpt se poochho", ask?.macro?.name)
        assertEquals("photo synthesis kya hai", ask?.params?.get("sawaal"))
    }

    @Test
    fun explicitMacroInvocationWorks() {
        val match = KayaBuiltinMacros.match("macro chatgpt image | a dog in space")
        assertEquals("chatgpt image", match?.macro?.name)
        assertEquals("a dog in space", match?.params?.get("image prompt"))

        val question = KayaBuiltinMacros.match("run macro gemini se poochho: who won the match?")
        assertEquals("gemini se poochho", question?.macro?.name)
        assertEquals("who won the match?", question?.params?.get("sawaal"))
    }

    @Test
    fun rendersPlaceholdersWithSpacesAndUnderscores() {
        assertEquals(
            "Create an image: cat on roof",
            KayaBuiltinMacros.render("Create an image: {image_prompt}", mapOf("image prompt" to "cat on roof"))
        )
        assertEquals(
            "A cat",
            KayaBuiltinMacros.render("{video prompt}", mapOf("video prompt" to "A cat"))
        )
    }

    @Test
    fun doesNotMatchWhenPromptOrIntentIsMissing() {
        // No prompt at all: let the AI agent ask / figure it out.
        assertNull(KayaBuiltinMacros.match("Gemini app me Videos tool se video banao aur gallery me save karo"))
        // ChatGPT video macro doesn't exist.
        assertNull(KayaBuiltinMacros.match("ChatGPT me video banao: a cat"))
        // No app mentioned.
        assertNull(KayaBuiltinMacros.match("cat ki image generate karo"))
        // Both apps mentioned -> ambiguous.
        assertNull(KayaBuiltinMacros.match("ChatGPT aur Gemini me cat ki image banao"))
        // Just viewing/searching, not generating.
        assertNull(KayaBuiltinMacros.match("ChatGPT me image search karo"))
        // Random chat must never be captured by a macro.
        assertNull(KayaBuiltinMacros.match("mujhe batao ChatGPT kya hai"))
        assertFalse(KayaBuiltinMacros.match("hello kaya kaise ho") != null)
    }
}
