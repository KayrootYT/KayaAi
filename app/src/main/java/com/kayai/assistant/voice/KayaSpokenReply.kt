package com.kayai.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kayai.assistant.ai.KayAiSpeechStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Speaks a typed or agent reply aloud. The selected voice engine is independent
 * from the selected text/brain provider. If a network voice is unavailable,
 * the installed device voice is the safe fallback.
 */
object KayaSpokenReply {
    suspend fun speak(context: Context, text: String): Boolean {
        val clean = text.trim().take(1_500)
        if (clean.isBlank()) return false
        val voicePrefs = context.applicationContext.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, Context.MODE_PRIVATE)
        val selectedBackend = KayaOwnTtsEngine.resolveBackend(voicePrefs)
        if (!KayaOwnTtsEngine.isBackendEnabled(voicePrefs, selectedBackend)) return false
        if (KayaOwnTtsEngine.isCloudQuotaCooling(context)) return speakDeviceOnly(context, clean)
        val engine = KayaOwnTtsEngine(context)
        val spoken = try {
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
        // Restore the old installed Android voice as the safety fallback. This
        // deliberately does not download, select, or invoke the Shruti model.
        return spoken || speakDeviceOnly(context, clean)
    }

    /** Uses only Android's installed speech engine; never calls Gemini. */
    suspend fun speakDeviceOnly(
        context: Context,
        text: String,
        style: KayAiSpeechStyle? = null,
    ): Boolean = speakViaDeviceTts(context, text.trim().take(1_500), style)

    /** Audible device-voice fallback: returns true only on a real onDone. */
    private suspend fun speakViaDeviceTts(
        context: Context,
        text: String,
        style: KayAiSpeechStyle? = null,
    ): Boolean {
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
                    val prefs = app.getSharedPreferences(KayaOwnTtsEngine.VOICE_PREFS, Context.MODE_PRIVATE)
                    val params = KayaVoicePlaybackProfile.resolve(prefs, style, text)
                    val locale = Locale.forLanguageTag(params.languageTag)
                    val availability = local.setLanguage(locale)
                    if (availability < TextToSpeech.LANG_AVAILABLE) {
                        local.setLanguage(Locale.getDefault())
                    }
                    local.setSpeechRate(params.rate)
                    local.setPitch(params.pitch)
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
