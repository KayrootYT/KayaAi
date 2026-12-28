package com.kayai.assistant.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemini Transcribe Live 1 (`gemini-transcribe-live-1`) streaming speech-to-text client.
 *
 * Uses the Gemini Live API BidiGenerateContent WebSocket with manual VAD signals:
 *  - `beginTurn()` sends `realtimeInput.activityStart`
 *  - `sendPcm()` streams raw 16-bit little-endian PCM at 16 kHz in 100 ms chunks
 *  - `finishTurn()` flushes the last chunk, sends `activityEnd`, and awaits the
 *    finalized `serverContent.inputTranscription` transcript.
 *
 * Interim partial hypotheses arrive through [Listener.onInterimTranscript]; errors and
 * closed sockets are reported through [Listener.onError] so callers can decide whether
 * to reconnect or fall back to REST transcription.
 */
object KayaGeminiLiveStt {
    const val MODEL = "gemini-transcribe-live-1"
    const val WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val SAMPLE_RATE = 16_000
    const val AUDIO_MIME = "audio/pcm;rate=16000"
    const val DEFAULT_MODE = "VERBATIM"

    fun websocketUrl(apiKey: String): String {
        require(apiKey.isNotBlank()) { "Gemini API key required" }
        return "$WS_ENDPOINT?key=${URLEncoder.encode(apiKey, "UTF-8")}"
    }

    private fun jsonEscape(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(String.format("\\u%04x", ch.code)) else append(ch)
            }
        }
    }

    /** Setup message for Gemini Transcribe Live 1 with server VAD disabled (manual turns). */
    fun setupJson(
        languageCodes: List<String> = emptyList(),
        mode: String = DEFAULT_MODE,
        customVocabulary: List<String> = emptyList(),
    ): String {
        val langs = languageCodes.filter { it.isNotBlank() }.joinToString(",") { "\"${jsonEscape(it)}\"" }
        val vocab = customVocabulary.filter { it.isNotBlank() }.take(1_000).joinToString(",") { "\"${jsonEscape(it)}\"" }
        val transcription = buildString {
            append("\"languageCodes\":[$langs]")
            if (mode.isNotBlank()) append(",\"mode\":\"${jsonEscape(mode)}\"")
            if (vocab.isNotEmpty()) append(",\"customVocabulary\":[$vocab]")
        }
        return "{\"setup\":{\"model\":\"models/$MODEL\"," +
            "\"generationConfig\":{\"responseModalities\":[\"TEXT\"]}," +
            "\"inputAudioTranscription\":{$transcription}," +
            "\"realtimeInputConfig\":{\"automaticActivityDetection\":{\"disabled\":true}}}}"
    }

    fun activityStartJson(): String = "{\"realtimeInput\":{\"activityStart\":{}}}"

    fun activityEndJson(): String = "{\"realtimeInput\":{\"activityEnd\":{}}}"

    fun audioStreamEndJson(): String = "{\"realtimeInput\":{\"audioStreamEnd\":true}}"

    fun audioChunkJson(base64Pcm: String): String =
        "{\"realtimeInput\":{\"audio\":{\"data\":\"$base64Pcm\",\"mimeType\":\"$AUDIO_MIME\"}}}"

    /** Converts PCM16 samples to little-endian bytes expected by the Live API. */
    fun pcm16LeBytes(samples: ShortArray, count: Int = samples.size): ByteArray {
        val n = count.coerceIn(0, samples.size)
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xff).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
        }
        return out
    }

    fun encodePcmChunk(samples: ShortArray, count: Int = samples.size): String {
        val bytes = pcm16LeBytes(samples, count)
        return audioChunkJson(Base64.getEncoder().encodeToString(bytes))
    }

    internal data class ServerEvent(
        val setupComplete: Boolean = false,
        val interimText: String? = null,
        val finalReceived: Boolean = false,
        val finalText: String = "",
        val turnComplete: Boolean = false,
        val goAway: Boolean = false,
        val error: String? = null,
    )

    /** One-shot streaming transcription of a VAD utterance over the Live API. */
    suspend fun transcribePcm(
        pcm: ShortArray,
        apiKey: String,
        languageCodes: List<String> = emptyList(),
        mode: String = DEFAULT_MODE,
        customVocabulary: List<String> = emptyList(),
        timeoutMs: Long = 30_000L,
        onInterim: (String) -> Unit = {},
    ): String {
        require(apiKey.isNotBlank()) { "Gemini API key required" }
        require(pcm.isNotEmpty()) { "Audio khaali hai." }
        val session = KayaGeminiLiveSttSession(
            apiKey = apiKey,
            languageCodes = languageCodes,
            mode = mode,
            customVocabulary = customVocabulary,
            listener = object : KayaGeminiLiveSttSession.Listener {
                override fun onInterimTranscript(text: String) = onInterim(text)
            },
        )
        try {
            session.beginTurn()
            session.sendPcm(pcm)
            return session.finishTurn(timeoutMs).trim()
        } finally {
            session.close()
        }
    }

    internal fun parseServerMessage(raw: String): ServerEvent {
        val root = try {
            JSONObject(raw)
        } catch (_: Throwable) {
            return ServerEvent()
        }
        if (root.has("setupComplete")) return ServerEvent(setupComplete = true)
        root.optJSONObject("error")?.let { err ->
            val message = err.optString("message").ifBlank { "Gemini Transcribe Live error" }
            return ServerEvent(error = message)
        }
        if (root.has("goAway")) return ServerEvent(goAway = true)
        val content = root.optJSONObject("serverContent") ?: return ServerEvent()
        val interim = content.optJSONObject("interimInputTranscription")
            ?.optString("text")
            ?.takeIf { it.isNotBlank() }
        val finalObj = content.optJSONObject("inputTranscription")
        val finalText = finalObj?.optString("text").orEmpty()
        val turnComplete = content.optBoolean("turnComplete", false) ||
            content.optBoolean("generationComplete", false)
        return ServerEvent(
            interimText = interim,
            finalReceived = finalObj != null,
            finalText = finalText,
            turnComplete = turnComplete,
        )
    }
}

class KayaGeminiLiveSttSession(
    private val apiKey: String,
    private val languageCodes: List<String> = emptyList(),
    private val mode: String = KayaGeminiLiveStt.DEFAULT_MODE,
    private val customVocabulary: List<String> = emptyList(),
    private val listener: Listener = object : Listener {},
) {
    interface Listener {
        fun onReady() {}
        fun onInterimTranscript(text: String) {}
        fun onError(message: String) {}
    }

    private val lock = Any()
    private val closedByUser = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var setupDone = false
    private var readyAtMs = 0L
    private var activeTurn = false
    private var lastTurnError: String? = null
    private var activeDeferred: CompletableDeferred<String>? = null
    private val outbox = ArrayDeque<String>()
    private val turnFinal = StringBuilder()
    private val chunkBuffer = ShortArray(CHUNK_SAMPLES)
    private var chunkFill = 0

    val isReady: Boolean
        get() = synchronized(lock) { setupDone && socket != null }

    fun connect() {
        synchronized(lock) {
            if (closedByUser.get()) return
            if (socket == null) connectLocked()
        }
    }

    private fun connectLocked() {
        setupDone = false
        val request = try {
            Request.Builder().url(KayaGeminiLiveStt.websocketUrl(apiKey)).build()
        } catch (failure: Throwable) {
            listener.onError(failure.message ?: "Gemini Transcribe Live URL invalid")
            return
        }
        socket = sharedClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) {
                    if (socket !== webSocket || closedByUser.get()) return
                    webSocket.send(
                        KayaGeminiLiveStt.setupJson(
                            languageCodes = languageCodes,
                            mode = mode,
                            customVocabulary = customVocabulary,
                        )
                    )
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleMessage(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleMessage(webSocket, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
                failConnection(webSocket, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                failConnection(webSocket, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val detail = t.message?.take(140)?.ifBlank { null }
                val message = when {
                    detail != null -> detail
                    code != null -> "Gemini Transcribe Live HTTP $code"
                    else -> "Gemini Transcribe Live connection failed"
                }
                failConnection(webSocket, message)
            }
        })
    }

    /** Starts a manual-VAD transcription turn. Safe to call from the microphone thread. */
    fun beginTurn() {
        val wire: String
        synchronized(lock) {
            if (closedByUser.get()) return
            val now = System.currentTimeMillis()
            if (socket == null) {
                connectLocked()
            } else if (setupDone && now - readyAtMs > SESSION_REFRESH_MS) {
                runCatching { socket?.close(1000, "refresh") }
                socket = null
                setupDone = false
                outbox.clear()
                connectLocked()
            }
            activeDeferred?.completeExceptionally(IllegalStateException("Gemini Transcribe Live turn replaced"))
            activeDeferred = CompletableDeferred()
            lastTurnError = null
            turnFinal.setLength(0)
            chunkFill = 0
            activeTurn = true
            wire = KayaGeminiLiveStt.activityStartJson()
            sendOrQueueLocked(wire)
        }
    }

    fun isTurnActive(): Boolean = synchronized(lock) { activeTurn }

    fun sendPcm(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (!activeTurn || closedByUser.get()) return
            var offset = 0
            while (offset < pcm.size) {
                val take = minOf(CHUNK_SAMPLES - chunkFill, pcm.size - offset)
                System.arraycopy(pcm, offset, chunkBuffer, chunkFill, take)
                chunkFill += take
                offset += take
                if (chunkFill == CHUNK_SAMPLES) flushChunkLocked()
            }
        }
    }

    /** Sends the final buffered audio + activityEnd, then awaits the finalized transcript. */
    suspend fun finishTurn(timeoutMs: Long): String {
        val deferred: CompletableDeferred<String>
        synchronized(lock) {
            if (!activeTurn) {
                val failure = lastTurnError
                if (failure != null) {
                    lastTurnError = null
                    throw IllegalStateException(failure)
                }
                return ""
            }
            activeTurn = false
            flushChunkLocked()
            sendOrQueueLocked(KayaGeminiLiveStt.activityEndJson())
            deferred = activeDeferred ?: return ""
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (timeout: TimeoutCancellationException) {
            synchronized(lock) {
                if (activeDeferred === deferred) activeDeferred = null
            }
            throw timeout
        }
    }

    /** Cancels a too-short/false-start turn and closes it on the server. */
    fun cancelTurn() {
        val deferred: CompletableDeferred<String>?
        synchronized(lock) {
            if (!activeTurn) return
            activeTurn = false
            chunkFill = 0
            deferred = activeDeferred
            activeDeferred = null
            turnFinal.setLength(0)
            sendOrQueueLocked(KayaGeminiLiveStt.activityEndJson())
        }
        deferred?.completeExceptionally(IllegalStateException("turn cancelled"))
    }

    fun close() {
        if (!closedByUser.compareAndSet(false, true)) return
        val deferred: CompletableDeferred<String>?
        val ws: WebSocket?
        synchronized(lock) {
            deferred = activeDeferred
            activeDeferred = null
            activeTurn = false
            setupDone = false
            outbox.clear()
            ws = socket
            socket = null
        }
        deferred?.completeExceptionally(IllegalStateException("Gemini Transcribe Live closed"))
        runCatching { ws?.close(1000, "bye") }
    }

    private fun flushChunkLocked() {
        if (chunkFill == 0) return
        val json = KayaGeminiLiveStt.encodePcmChunk(chunkBuffer, chunkFill)
        chunkFill = 0
        sendOrQueueLocked(json)
    }

    private fun sendOrQueueLocked(message: String) {
        val ws = socket
        if (setupDone && ws != null) {
            if (ws.send(message)) return
        }
        // Bound the pre-setup queue (~65 s of 100 ms chunks, enough for the VAD's
        // 60 s utterance cap) so a dead handshake cannot grow memory forever.
        if (outbox.size >= MAX_QUEUED_MESSAGES) outbox.removeFirst()
        outbox.addLast(message)
    }

    private fun handleMessage(webSocket: WebSocket, raw: String) {
        val event = KayaGeminiLiveStt.parseServerMessage(raw)
        if (event.setupComplete) {
            var ready = false
            synchronized(lock) {
                if (socket !== webSocket || closedByUser.get()) return
                setupDone = true
                readyAtMs = System.currentTimeMillis()
                while (outbox.isNotEmpty()) {
                    val next = outbox.removeFirst()
                    if (!webSocket.send(next)) {
                        outbox.addFirst(next)
                        break
                    }
                }
                ready = true
            }
            if (ready) listener.onReady()
            return
        }
        if (event.error != null) {
            failConnection(webSocket, event.error)
            runCatching { webSocket.close(1011, "error") }
            return
        }
        if (event.goAway) {
            // Let the next turn reconnect after the server closes the socket.
            return
        }
        if (event.interimText != null) {
            listener.onInterimTranscript(event.interimText)
        }
        if (event.finalReceived) {
            synchronized(lock) {
                if (socket !== webSocket) return
                turnFinal.append(event.finalText)
            }
        }
        if (event.turnComplete) {
            var completed: Pair<CompletableDeferred<String>, String>? = null
            synchronized(lock) {
                if (socket !== webSocket) return
                val text = turnFinal.toString().trim()
                turnFinal.setLength(0)
                val deferred = activeDeferred
                if (deferred != null) {
                    activeDeferred = null
                    completed = deferred to text
                }
            }
            completed?.let { (deferred, text) -> deferred.complete(text) }
        }
    }

    private fun failConnection(webSocket: WebSocket, message: String?) {
        val deferred: CompletableDeferred<String>?
        val errorMessage: String?
        synchronized(lock) {
            if (socket !== webSocket) return
            socket = null
            setupDone = false
            outbox.clear()
            activeTurn = false
            deferred = activeDeferred
            activeDeferred = null
            turnFinal.setLength(0)
            errorMessage = if (closedByUser.get()) null else message
            if (!closedByUser.get()) lastTurnError = message ?: "Gemini Transcribe Live disconnected"
        }
        deferred?.completeExceptionally(IllegalStateException(message ?: "Gemini Transcribe Live disconnected"))
        if (errorMessage != null) listener.onError(errorMessage)
    }

    companion object {
        private const val CHUNK_SAMPLES = 1_600 // 100 ms at 16 kHz
        private const val MAX_QUEUED_MESSAGES = 700
        private const val SESSION_REFRESH_MS = 8 * 60 * 1000L
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
