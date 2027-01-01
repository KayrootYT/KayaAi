package com.kayai.assistant.voice

import android.service.voice.VoiceInteractionService

/**
 * Android's optional default-assistant integration.
 *
 * This service does not capture audio itself. Android owns assistant invocation;
 * Kaya hands the invocation to its existing foreground/in-app voice pipeline.
 */
class KayaVoiceInteractionService : VoiceInteractionService()
