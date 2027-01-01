package com.kayai.assistant.voice

import android.content.Intent
import android.service.voice.VoiceInteractionSession
import com.kayai.assistant.KayaOnboarding
import com.kayai.assistant.MainActivity

/**
 * Routes an OS assistant invocation to the same Kaya voice screen used by the
 * app and overlay. It deliberately does not create a second microphone loop.
 */
class KayaVoiceInteractionSession(context: android.content.Context) :
    VoiceInteractionSession(context) {

    override fun onShow(args: android.os.Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val launch = Intent(context, MainActivity::class.java)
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
