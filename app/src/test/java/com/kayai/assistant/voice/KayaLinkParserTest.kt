package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaLinkParserTest {
    @Test
    fun detectsPlatforms() {
        assertEquals(KayaLinkParser.Kind.YOUTUBE, KayaLinkParser.detect("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(KayaLinkParser.Kind.YOUTUBE, KayaLinkParser.detect("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(KayaLinkParser.Kind.YOUTUBE, KayaLinkParser.detect("https://www.youtube.com/shorts/abc123XYZ9"))
        assertEquals(KayaLinkParser.Kind.FACEBOOK, KayaLinkParser.detect("https://fb.watch/xyz123/"))
        assertEquals(KayaLinkParser.Kind.FACEBOOK, KayaLinkParser.detect("https://www.facebook.com/watch/?v=123"))
        assertEquals(KayaLinkParser.Kind.DIRECT_MEDIA, KayaLinkParser.detect("https://example.com/audio.mp3?dl=1"))
        assertEquals(KayaLinkParser.Kind.DIRECT_MEDIA, KayaLinkParser.detect("https://cdn.example.com/video.mp4"))
        assertEquals(KayaLinkParser.Kind.WEBPAGE, KayaLinkParser.detect("https://example.com/article"))
    }

    @Test
    fun extractsYouTubeIds() {
        assertEquals("dQw4w9WgXcQ", KayaLinkParser.youtubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s"))
        assertEquals("dQw4w9WgXcQ", KayaLinkParser.youtubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=xyz"))
        assertEquals("abc123XYZ9", KayaLinkParser.youtubeVideoId("https://www.youtube.com/shorts/abc123XYZ9"))
        assertNull(KayaLinkParser.youtubeVideoId("https://example.com/page"))
    }

    @Test
    fun parsesOpenGraphVideoAndTitle() {
        val html = """
            <html><head>
            <meta property="og:title" content="Mera gaana &amp; dance">
            <meta content="https://cdn.example.com/clip.mp4?tok=abc&amp;x=1" property="og:video:secure_url">
            </head></html>
        """.trimIndent()
        assertEquals("https://cdn.example.com/clip.mp4?tok=abc&x=1", KayaLinkParser.parseOgVideo(html))
        assertEquals("Mera gaana & dance", KayaLinkParser.parseOgTitle(html))
        assertNull(KayaLinkParser.parseOgAudio(html))
    }

    @Test
    fun parsesInnertubeAudioUrl() {
        val json = """{"streamingData":{"adaptiveFormats":[{"itag":140,"mimeType":"audio/mp4","bitrate":128000,"url":"https://rr1---sn.googlevideo.com/videoplayback?expire=1\u0026sig=ABC"}]}}"""
        assertEquals(
            "https://rr1---sn.googlevideo.com/videoplayback?expire=1&sig=ABC",
            KayaLinkParser.parseInnertubeAudioUrl(json),
        )
        assertNull(KayaLinkParser.parseInnertubeAudioUrl("""{"playabilityStatus":{"status":"ERROR"}}"""))
    }

    @Test
    fun parsesOembedTitle() {
        val json = """{"title":"Never Gonna Give You Up","author_name":"Rick Astley"}"""
        assertEquals("Never Gonna Give You Up", KayaLinkParser.parseOembedTitle(json))
        assertNull(KayaLinkParser.parseOembedTitle("""{"status":404}"""))
    }

    @Test
    fun brainStatusDescriptionListsAllSenses() {
        val status = KayaBodyStatusForTest()
        val text = com.kayai.assistant.ai.KayaBrainStatus.describe(status)
        listOf("Sunaai", "Awaaz", "Yaad", "Hunar", "Aankhein", "Internet", "Floating orb").forEach {
            assertTrue("missing $it in: $text", text.contains(it))
        }
    }

    private fun KayaBodyStatusForTest() = com.kayai.assistant.ai.KayaBodyStatus(
        hearing = "test hearing", voice = "test voice", memory = "test memory",
        skills = "test skills", vision = "test vision", web = "test web", orb = "test orb",
    )
}
