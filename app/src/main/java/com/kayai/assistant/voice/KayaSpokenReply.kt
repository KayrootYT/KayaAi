package com.kayai.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Speaks a typed or agent reply aloud. Tries the selected Kaya voice backend
 * (Google Cloud by default) and, if that fails (missing key, network, model),
 * falls back to the device's installed speech voice. Returns true only when a
 * real playback completed — never claims success on failure.
 */
object KayaSpokenReply {
    suspend fun speak(context: Context, text: String): Boolean {
        val clean = text.trim().take(1_500)
        if (clean.isBlank()) return false
        if (KayaOwnTtsEngine.isCloudQuotaCooling(context)) {
            return speakViaDeviceTts(context, clean)
        }
        val engine = KayaOwnTtsEngine(context)
        val cloudOk = try {
            withTimeoutOrNull(60_000L) {
                suspendCancellableCoroutine { cont ->
                    var resumed = false
                    fun resumeOnce(value: Boolean) {
                        if (cont.isActive && !resumed) {
                            resumed = true
                            cont.resume(value)
                        }
                    }
                    val started = engine.speak(
                        clean,
                        finished = { resumeOnce(true) },
                        failed = { resumeOnce(false) },
                    )
                    if (!started) resumeOnce(false)
                    cont.invokeOnCancellation { engine.stop() }
                }
            } ?: false
        } catch (e: CancellationException) {
            engine.release()
            throw e
        } catch (e: Exception) {
            false
        } finally {
            engine.release()
        }
        return cloudOk || speakViaDeviceTts(context, clean)
    }

    /** Uses only Android's installed speech engine; never calls Gemini. */
    suspend fun speakDeviceOnly(context: Context, text: String): Boolean =
        speakViaDeviceTts(context, text.trim().take(1_500))

    /** Audible device-voice fallback: returns true only on a real onDone. */
    private suspend fun speakViaDeviceTts(context: Context, text: String): Boolean {
        val app = context.applicationContext
        return withTimeoutOrNull(50_000L) {
            suspendCancellableCoroutine { cont ->
                var tts: TextToSpeech? = null
                var resumed = false
                fun resumeOnce(value: Boolean) {
                    if (cont.isActive && !resumed) {
                        resumed = true
                        runCatching { tts?.stop() }
                        runCatching { tts?.shutdown() }
                        cont.resume(value)
                    }
                }
                val engine = TextToSpeech(app) { status ->
                    if (status != TextToSpeech.SUCCESS) {
                        resumeOnce(false)
                        return@TextToSpeech
                    }
                    val local = tts
                    if (local == null) {
                        resumeOnce(false)
                        return@TextToSpeech
                    }
                    // Prefer Hindi pronunciation, but do not fail if this
                    // device has only an English/system voice installed.
                    val hindi = runCatching { local.setLanguage(Locale("hi", "IN")) }
                        .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    if (hindi == TextToSpeech.LANG_NOT_SUPPORTED || hindi == TextToSpeech.LANG_MISSING_DATA) {
                        runCatching { local.setLanguage(Locale.getDefault()) }
                    }
                    local.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            resumeOnce(true)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            resumeOnce(false)
                        }
                        override fun onError(utteranceId: String?, errorCode: Int) {
                            resumeOnce(false)
                        }
                    })
                    val result = local.speak(text.take(1_200), TextToSpeech.QUEUE_FLUSH, null, "kaya-spoken-reply")
                    if (result != TextToSpeech.SUCCESS) resumeOnce(false)
                }
                tts = engine
                cont.invokeOnCancellation {
                    runCatching { engine.stop() }
                    runCatching { engine.shutdown() }
                }
            }
        } ?: false
    }
}
