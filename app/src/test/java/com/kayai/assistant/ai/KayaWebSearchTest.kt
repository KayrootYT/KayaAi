package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaWebSearchTest {
    @Test
    fun shouldSearchTriggersOnLatestAndResearchIntent() {
        assertTrue(KayaWebSearch.shouldSearch("research kar India election result"))
        assertTrue(KayaWebSearch.shouldSearch("aaj ki khabar batao"))
        assertTrue(KayaWebSearch.shouldSearch("aaj ka mausam kaisa hai"))
        assertTrue(KayaWebSearch.shouldSearch("latest news sunao"))
        assertTrue(KayaWebSearch.shouldSearch("web par dekho score kya hai"))
        assertTrue(KayaWebSearch.shouldSearch("aaj temperature kitna hai"))
        assertTrue(KayaWebSearch.shouldSearch("weather batao"))
        assertTrue(KayaWebSearch.shouldSearch("Haldwani ka mausam kaisa hai"))
        assertTrue(KayaWebSearch.shouldSearch("kal baarish hogi kya"))
        assertTrue(KayaWebSearch.shouldSearch("kal barish hogi kya"))
        assertTrue(KayaWebSearch.shouldSearch("what is the forecast tomorrow"))
        assertEquals(
            "Weather batao kitna hua temperature?; location/context: batao Uttarakhand",
            KayaWebSearch.contextualSearchQuery(
                listOf("Weather batao kitna hua temperature?"),
                "batao Uttarakhand"
            )
        )
        assertEquals(
            "weather batao",
            KayaWebSearch.contextualSearchQuery(emptyList(), "weather batao")
        )
        assertFalse(KayaWebSearch.shouldSearch("namaste kaya kaise ho"))
        assertFalse(KayaWebSearch.shouldSearch("mujhe ek joke sunao"))
        assertFalse(KayaWebSearch.shouldSearch("kal ka plan batao"))
    }

    @Test
    fun parsesDuckDuckGoLiteResults() {
        val html = """
            <table>
            <tr><td><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fnews%3Fa%3D1&amp;rut=x" class='result-link'>Aaj ki <b>khabar</b></a></td></tr>
            <tr><td class='result-snippet'>Aaj ki sabse badi khabar yahan hai.</td></tr>
            <tr><td><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fscore&amp;rut=y" class='result-link'>Match Score Live</a></td></tr>
            <tr><td class='result-snippet'>Score 120/4 hai.</td></tr>
            </table>
        """.trimIndent()
        val results = KayaWebSearch.parseLiteHtml(html)
        assertEquals(2, results.size)
        assertEquals("Aaj ki khabar", results[0].title)
        assertEquals("https://example.com/news?a=1", results[0].url)
        assertTrue(results[0].snippet.contains("sabse badi khabar"))
        assertEquals("Match Score Live", results[1].title)
    }

    @Test
    fun formatForBrainIncludesUrlsAndEmptyIsBlank() {
        assertEquals("", KayaWebSearch.formatForBrain(emptyList()))
        val text = KayaWebSearch.formatForBrain(
            listOf(KayaWebResult("Title A", "https://example.com/a", "Snippet A"))
        )
        assertTrue(text.contains("WEB SEARCH RESULTS"))
        assertTrue(text.contains("https://example.com/a"))
        assertTrue(text.contains("Snippet A"))
    }

    @Test
    fun cleanHtmlStripsTagsAndEntities() {
        assertEquals("Hello & World", KayaWebSearch.cleanHtml("<b>Hello</b> &amp;   World"))
    }
}
