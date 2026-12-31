package com.kayai.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Global ON/OFF switch for saved chat history (Settings → Preferences).
 * When OFF, ChatStore.append is a no-op and the Chat history sheet is hidden;
 * turning it back ON resumes saving new conversations.
 */
object KayaChatHistoryState {
    private const val PREFS = "kayai_ai_settings"
    private const val KEY = "chat_history_enabled"

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    @Volatile private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return@synchronized
            _enabled.value = prefs(context).getBoolean(KEY, true)
            initialized = true
        }
    }

    fun isEnabled(context: Context): Boolean {
        if (!initialized) init(context)
        return _enabled.value
    }

    fun set(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY, value).apply()
        _enabled.value = value
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
