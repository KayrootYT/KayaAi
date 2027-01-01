package com.kayai.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import com.kayai.assistant.KayaOnboarding
import com.kayai.assistant.MainActivity

/**
 * Routes an OS assistant invocation to the same Kaya voice screen used by the
 * app and overlay. It deliberately does not create a second microphone loop.
 */
class KayaVoiceInteractionSession(private val appContext: Context) :
    VoiceInteractionSession(appContext) {

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val launch = Intent(appContext, MainActivity::class.java)
            .putExtra(KayaOnboarding.EXTRA_OPEN_VOICE, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        runCatching { startVoiceActivity(launch) }
            .onSuccess { hide() }
    }
}
