package com.kayai.assistant.voice

import android.content.Context
import java.io.File

/**
 * One-time migration: remove downloaded third-party STT and neural TTS model
 * payloads from older KayaAI installations. User-created training samples are
 * intentionally preserved in kayai_voice_learning.
 */
object LegacyVoiceModelCleanup {
    private const val PREFS = "kayai_voice_migration"
    private const val KEY_DONE = "external_voice_models_removed_v1"

    @Synchronized
    fun run(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return false
        val removed = listOf(
            File(app.filesDir, "kayai_stt_models"),
            File(app.filesDir, "kayai_tts"),
            File(app.filesDir, "kayai_wake_models"),
            File(app.filesDir, "kayai_wake_keywords.txt")
        ).map { directory ->
            if (directory.exists()) directory.deleteRecursively() else true
        }.all { it }
        check(removed) { "Could not remove all previously downloaded voice model files. Retry on next launch." }
        app.getSharedPreferences("kayai_voice_studio", Context.MODE_PRIVATE).edit()
            .remove("active_stt_model").apply()
        app.getSharedPreferences("kayai_neural_voice", Context.MODE_PRIVATE).edit()
            .clear().apply()
        prefs.edit().putBoolean(KEY_DONE, true).commit()
        return true
    }
}
