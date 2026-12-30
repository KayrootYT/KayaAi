package com.kayai.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * System assistant entry point (long-press Home / default digital assistant).
 * Maya exposes a dedicated AssistActivity for the same role; Kaya reuses its
 * existing voice screen so chat history, memory and the shared voice session
 * stay on one pipeline.
 */
class KayaAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchVoice()
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchVoice()
        finish()
    }

    private fun launchVoice() {
        val launch = Intent(this, MainActivity::class.java)
            .putExtra(KayaOnboarding.EXTRA_OPEN_VOICE, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        runCatching { startActivity(launch) }
    }
}
