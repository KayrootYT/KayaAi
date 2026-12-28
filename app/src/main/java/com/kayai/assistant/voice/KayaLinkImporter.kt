package com.kayai.assistant.voice
import com.kayai.assistant.ai.KayaVoiceApiClient
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.security.SecureSecretStore

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure URL parsing helpers (JVM-testable): platform detection, YouTube/Facebook
 * metadata/video extraction from page HTML, and Innertube audio-stream regex parsing.
 */
object KayaLinkParser {
    enum class Kind { YOUTUBE, FACEBOOK, DIRECT_MEDIA, WEBPAGE }

    private val MEDIA_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "webm", "mp4", "mkv", "3gp", "mov", "m4v",
    )

    fun extensionOf(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext.takeIf { it in MEDIA_EXTENSIONS }
    }

    fun detect(url: String): Kind {
        val lower = url.lowercase()
        val host = runCatching { URL(url).host.lowercase() }.getOrDefault("")
        return when {
            host.contains("youtube.com") || host == "youtu.be" || host.contains("music.youtube.com") -> Kind.YOUTUBE
            host.contains("facebook.com") || host == "fb.watch" || host.contains("fb.com") -> Kind.FACEBOOK
            extensionOf(url) != null -> Kind.DIRECT_MEDIA
            lower.startsWith("http://") || lower.startsWith("https://") -> Kind.WEBPAGE
            else -> Kind.WEBPAGE
        }
    }

    fun youtubeVideoId(url: String): String? {
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{6,20})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{6,20})"),
            Regex("(?:shorts|embed|live|v)/([A-Za-z0-9_-]{6,20})"),
        )
        for (pattern in patterns) {
            pattern.find(url)?.let { return it.groupValues[1] }
        }
        return null
    }

    private fun metaContent(html: String, vararg properties: String): String? {
        for (prop in properties) {
            // property="og:video" content="..."  (either attribute order)
            val p1 = Regex(
                """property=["']${Regex.escape(prop)}["'][^>]*\bcontent=["']([^"']+)["']""",
                RegexOption.IGNORE_CASE,
            ).find(html)
            if (p1 != null) return unescapeHtml(p1.groupValues[1])
            val p2 = Regex(
                """\bcontent=["']([^"']+)["'][^>]*property=["']${Regex.escape(prop)}["']""",
                RegexOption.IGNORE_CASE,
            ).find(html)
            if (p2 != null) return unescapeHtml(p2.groupValues[1])
        }
        return null
    }

    fun parseOgVideo(html: String): String? =
        metaContent(html, "og:video:secure_url", "og:video", "twitter:player:stream")

    fun parseOgAudio(html: String): String? =
        metaContent(html, "og:audio:secure_url", "og:audio")

    fun parseOgTitle(html: String): String? =
        metaContent(html, "og:title", "twitter:title")

    /** Extracts a direct audio stream URL from an Innertube player JSON response (best effort). */
    fun parseInnertubeAudioUrl(json: String): String? {
        val mp4 = Regex(
            """"mimeType"\s*:\s*"audio/mp4"[^}]{0,900}?"url"\s*:\s*"(https:[^"]+)\"""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        ).find(json)
        if (mp4 != null) return unescapeJsonUrl(mp4.groupValues[1])
        val webm = Regex(
            """"mimeType"\s*:\s*"audio/webm"[^}]{0,900}?"url"\s*:\s*"(https:[^"]+)\"""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        ).find(json)
        return webm?.let { unescapeJsonUrl(it.groupValues[1]) }
    }

    fun parseOembedTitle(json: String): String? {
        val match = Regex(""""title"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(json) ?: return null
        return match.groupValues[1]
            .replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\n", " ")
            .trim()
            .takeIf { it.isNotBlank() }
    }

    fun unescapeHtml(value: String): String = value
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#x27;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    fun unescapeJsonUrl(value: String): String = value.replace("\\u0026", "&").replace("\\/", "/")
}

/**
 * Downloads audio/video from a user-provided link and turns it into a labeled training
 * sample (analyse -> decode -> chunk/transcribe -> import).
 *
 * Platform honesty:
 *  - Direct media links (mp3/mp4/m4a/...): fully supported.
 *  - YouTube: metadata via oEmbed + best-effort Innertube audio stream extraction.
 *    YouTube may return ciphered streams for many videos; then this fails with a clear
 *    message asking the user to download the file and use Upload instead. No fake success.
 *  - Facebook / generic pages: public og:video/og:audio meta extraction only.
 *  - Login/private/DRM content can never be fetched here.
 *
 * Blocking IO — call from Dispatchers.IO. Progress via callback; [cancelled] aborts.
 */
class KayaLinkImporter(context: Context) {
    private val app = context.applicationContext

    data class LinkInfo(
        val kind: KayaLinkParser.Kind,
        val title: String?,
        val resolvedMediaUrl: String?,
        val extension: String,
        val note: String,
    )

    data class ImportResult(
        val sampleName: String,
        val title: String?,
        val autoTranscribed: Boolean,
        val chunksUsed: Int,
    )

    fun inspect(rawUrl: String): LinkInfo {
        val url = rawUrl.trim()
        require(url.startsWith("http://") || url.startsWith("https://")) { "Sahi link daalo (http/https se shuru)." }
        return when (val kind = KayaLinkParser.detect(url)) {
            KayaLinkParser.Kind.DIRECT_MEDIA -> LinkInfo(
                kind, null, url, KayaLinkParser.extensionOf(url) ?: "mp3", "Direct media link mila."
            )
            KayaLinkParser.Kind.YOUTUBE -> inspectYouTube(url)
            KayaLinkParser.Kind.FACEBOOK -> inspectWebPage(url, kind, "Facebook")
            KayaLinkParser.Kind.WEBPAGE -> inspectWebPage(url, kind, "Webpage")
        }
    }

    private fun inspectYouTube(url: String): LinkInfo {
        val videoId = KayaLinkParser.youtubeVideoId(url)
            ?: return LinkInfo(KayaLinkParser.Kind.YOUTUBE, null, null, "m4a", "YouTube video ID nahi mila is link se.")
        var title: String? = null
        runCatching {
            val oembed = "https://www.youtube.com/oembed?url=" +
                URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8") + "&format=json"
            title = KayaLinkParser.parseOembedTitle(fetchText(oembed, emptyMap(), null))
        }
        val audioUrl = runCatching { fetchInnertubeAudioUrl(videoId) }.getOrNull()
        return if (audioUrl != null) {
            LinkInfo(KayaLinkParser.Kind.YOUTUBE, title, audioUrl, "m4a", "YouTube audio stream mila — download karke analyse hoga.")
        } else {
            LinkInfo(
                KayaLinkParser.Kind.YOUTUBE, title, null, "m4a",
                "Is YouTube video ka direct audio stream nahi mila (YouTube aksar ciphered stream deta hai). " +
                    "Video download karke Voice Studio mein Upload se daalo, wahi training mein chalega.",
            )
        }
    }

    private fun inspectWebPage(url: String, kind: KayaLinkParser.Kind, label: String): LinkInfo {
        val html = fetchText(url, mapOf("User-Agent" to MOBILE_UA), null)
        val title = KayaLinkParser.parseOgTitle(html)
        val media = KayaLinkParser.parseOgVideo(html) ?: KayaLinkParser.parseOgAudio(html)
        return if (media != null) {
            LinkInfo(kind, title, media, KayaLinkParser.extensionOf(media) ?: "mp4", "$label page se direct media link mila.")
        } else {
            LinkInfo(
                kind, title, null, "mp4",
                "$label page par koi direct audio/video link nahi mila (login/private ho sakta hai). " +
                    "Media download karke Upload se daalo, ya direct mp3/mp4 link ka use karo.",
            )
        }
    }

    fun importFromLink(
        rawUrl: String,
        transcript: String?,
        speakerId: String,
        language: String,
        store: LocalVoiceLearningStore,
        cancelled: AtomicBoolean,
        onProgress: (status: String, fraction: Float) -> Unit,
    ): ImportResult {
        onProgress("Link check ho raha hai…", 0.02f)
        val info = inspect(rawUrl.trim())
        val mediaUrl = info.resolvedMediaUrl
            ?: error(info.note)
        val ext = KayaLinkParser.extensionOf(mediaUrl) ?: info.extension
        val dest = File(app.cacheDir, "kaya-link-${System.currentTimeMillis()}.$ext")
        val tempWav = File(app.cacheDir, "kaya-link-decoded.wav")
        try {
            if (cancelled.get()) error("Link import cancelled by user.")
            onProgress("Media download ho raha hai…", 0.08f)
            download(mediaUrl, dest, cancelled) { _, fraction -> onProgress("Download ho raha hai…", 0.08f + fraction * 0.55f) }

            if (cancelled.get()) error("Link import cancelled by user.")
            onProgress("Audio decode + analyse ho raha hai…", 0.68f)
            if (!KayaMediaAudioDecoder.decodeFileToWav(dest, tempWav)) {
                error("Downloaded media decode nahi hua (corrupt ya unsupported codec).")
            }
            val pcm = KayaLogMelFrontend.readPcm16(tempWav)
            val stats = KayaDatasetPolicy.analyzePcm16(pcm)
            if (stats.speechRatio < KayaDatasetPolicy.MIN_SPEECH_RATIO || stats.rms < KayaDatasetPolicy.MIN_RMS) {
                error("Is media mein awaaz saaf nahi mili (zyada silent/music ho sakta hai). Training ke liye bolti hui awaaz chahiye.")
            }

            var autoTranscribed = false
            var chunksUsed = 1
            val finalTranscript: String = if (!transcript.isNullOrBlank()) {
                transcript
            } else {
                onProgress("Transcript nahi hai — selected sunne wale model se auto-transcribe koshish…", 0.78f)
                val sttMode = KayaSttBackend.read(app)
                if (sttMode == KayaSttBackend.WHISPER) {
                    val ready = kotlinx.coroutines.runBlocking {
                        KayaWhisperModelManager.get(app).ensureLoadedForUse()
                    }
                    if (!ready) error("Offline Voice Model active nahi hai. Settings > Voice Model se download karke Apply karo.")
                }
                val cloudKeyForLink = if (sttMode == KayaSttBackend.CLOUD) {
                    runCatching { SecureSecretStore(app).get("gemini.api_key") }.getOrNull()?.takeIf { it.isNotBlank() }
                } else null
                val sherpaForLink = if (sttMode == KayaSttBackend.OWN) {
                    runCatching { KayaModelStore(app).loadActiveSherpa() }.getOrNull()
                } else null
                val onnxForLink = if (sttMode == KayaSttBackend.OWN && sherpaForLink == null) {
                    runCatching { KayaModelStore(app).loadActiveOnnx() }.getOrNull()
                } else null
                val conformerForLink = if (sttMode == KayaSttBackend.OWN && onnxForLink == null && sherpaForLink == null) {
                    runCatching { KayaModelStore(app).loadActiveConformer() }.getOrNull()
                } else null
                val model = if (sttMode == KayaSttBackend.OWN && conformerForLink == null && onnxForLink == null && sherpaForLink == null) {
                    KayaModelStore(app).loadActiveTrainedModel()
                        ?: error(
                            "Link se audio mil gaya, lekin transcript khaali hai aur koi trained model active nahi hai. " +
                                "Upar transcript box mein video mein jo bola gaya woh likho, ya pehle apna STT model train karke Activate karo, " +
                                "ya Live Voice tab mein Cloud/Kaya API sunna select karo."
                        )
                } else null
                val chunks = KayaDatasetPolicy.splitPcmBySilence(pcm)
                chunksUsed = chunks.size
                val parts = mutableListOf<String>()
                chunks.forEachIndexed { idx, chunk ->
                    if (cancelled.get()) error("Link import cancelled by user.")
                    onProgress("Auto-transcribe chunk ${idx + 1}/${chunks.size}…", 0.78f + 0.17f * (idx + 1) / chunks.size.coerceAtLeast(1))
                    val detail = runCatching {
                        when {
                            sttMode == KayaSttBackend.WHISPER -> {
                                KayaWhisperModelManager.get(app).transcribePcm(chunk)
                                    .let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                            }
                            sttMode == KayaSttBackend.KAYA_API -> {
                                val t = kotlinx.coroutines.runBlocking {
                                    KayaVoiceApiClient(app).transcribe(KayaCloudStt.buildWav(chunk), "audio/wav", "hi-IN", "chunk.wav")
                                }.trim()
                                KayaAcousticModel.Detail(t, if (KayaTextSanity.isPlausible(t)) 0.9f else 0.1f, chunk.size / 160)
                            }
                            cloudKeyForLink != null -> {
                                val t = kotlinx.coroutines.runBlocking { KayaCloudStt.transcribePcm(chunk, cloudKeyForLink) }.trim()
                                KayaAcousticModel.Detail(t, if (KayaTextSanity.isPlausible(t)) 0.9f else 0.1f, chunk.size / 160)
                            }
                            sherpaForLink != null -> {
                                sherpaForLink.transcribePcm(chunk).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                            }
                            onnxForLink != null -> {
                                val feats = KayaLogMelFrontend.extractFromPcm16(chunk)
                                if (feats.isEmpty()) KayaAcousticModel.Detail("", 0f, 0)
                                else onnxForLink.transcribeDetailed(feats).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                            }
                            conformerForLink != null -> {
                                val feats = KayaLogMelFrontend.extractFromPcm16(chunk)
                                if (feats.isEmpty()) KayaAcousticModel.Detail("", 0f, 0) else conformerForLink.transcribeDetailed(feats).let { KayaAcousticModel.Detail(it.text, it.confidence, it.frames) }
                            }
                            else -> model?.let { KayaLiveRecognitionRouter.transcribePcm16(it, chunk) }
                                ?: KayaAcousticModel.Detail("", 0f, 0)
                        }
                    }.getOrNull()
                    val text = detail?.text?.trim().orEmpty()
                    val lexicon = model?.lexiconWords ?: conformerForLink?.lexiconWords ?: onnxForLink?.lexiconWords ?: sherpaForLink?.lexiconWords ?: emptySet()
                    if (detail != null && KayaAsrGate.isAcceptable(text, detail.confidence, detail.frames) &&
                        KayaTextSanity.isPlausible(text, lexicon)
                    ) {
                        parts += text
                    }
                }
                if (parts.isEmpty()) {
                    error("Auto-transcribe mein koi saaf awaaz nahi mili. Transcript khud likhkar dobara import karo.")
                }
                autoTranscribed = true
                parts.joinToString(" ")
            }

            if (cancelled.get()) error("Link import cancelled by user.")
            onProgress("Training sample save ho raha hai…", 0.97f)
            val sample = store.importMediaFile(dest, finalTranscript, speakerId, language, ext)
            return ImportResult(sample.name, info.title, autoTranscribed, chunksUsed)
        } finally {
            dest.delete()
            tempWav.delete()
        }
    }

    private fun fetchInnertubeAudioUrl(videoId: String): String? {
        val body = """
            {"context":{"client":{"clientName":"ANDROID","clientVersion":"19.09.37","deviceMake":"Google","deviceModel":"Pixel 6","androidSdkVersion":31,"userAgent":"com.google.android.youtube/19.09.37 (Linux; U; Android 12) gzip","osVersion":"12","platform":"MOBILE","hl":"en","gl":"IN"}},"videoId":"$videoId","playbackContext":{"contentPlaybackContext":{"vis":0}},"racyCheckOk":true,"contentCheckOk":true}
        """.trimIndent()
        val json = fetchText(
            "https://www.youtube.com/youtubei/v1/player?key=AIzaSyAO_FJ2SlqU8QSTEHLGCilw_Y9_11qcW8I&prettyPrint=false",
            mapOf(
                "Content-Type" to "application/json",
                "User-Agent" to "com.google.android.youtube/19.09.37 (Linux; U; Android 12) gzip",
                "X-Youtube-Client-Version" to "19.09.37",
                "X-Goog-Device-Locale" to "en-IN",
            ),
            body,
        )
        return KayaLinkParser.parseInnertubeAudioUrl(json)
    }

    private fun fetchText(url: String, headers: Map<String, String>, postBody: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (postBody != null) "POST" else "GET"
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Language", "en-IN,en;q=0.9")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        if (postBody != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
        }
        try {
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                ?: error("Link fetch fail (HTTP ${connection.responseCode}).")
            return stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val builder = StringBuilder()
                val buffer = CharArray(8192)
                var total = 0
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > 2_000_000) break
                    builder.append(buffer, 0, n)
                }
                builder.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun download(
        url: String,
        dest: File,
        cancelled: AtomicBoolean,
        onProgress: (downloadedBytes: Long, fraction: Float) -> Unit,
    ) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 25_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "com.google.android.youtube/19.09.37 (Linux; U; Android 12) gzip")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Download fail (HTTP $code). Link sahi hai ya nahi check karo." }
            val total = connection.contentLengthLong.coerceAtLeast(1L)
            require(total <= MAX_BYTES || connection.contentLengthLong < 0) { "Media bahut badi hai (max 250 MB)." }
            connection.inputStream.use { input ->
                dest.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        if (cancelled.get()) throw IllegalStateException("Link import cancelled by user.")
                        val n = input.read(buffer)
                        if (n < 0) break
                        downloaded += n
                        require(downloaded <= MAX_BYTES) { "Media 250 MB se badi hai." }
                        output.write(buffer, 0, n)
                        if (downloaded % (1024 * 1024) < buffer.size) {
                            onProgress(downloaded, (downloaded.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                    onProgress(downloaded, 1f)
                }
            }
            require(dest.length() > 0L) { "Downloaded file khaali hai." }
        } catch (failure: Throwable) {
            dest.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val MAX_BYTES = 250L * 1024L * 1024L
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 12; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
