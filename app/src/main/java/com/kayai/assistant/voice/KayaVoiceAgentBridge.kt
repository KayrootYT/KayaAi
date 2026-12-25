package com.kayai.assistant.voice

import android.content.Context
import com.kayai.assistant.agent.KayaAgentOrchestrator

/**
 * Runs named-agent commands inside the current voice session.
 *
 * The normal PhoneActionDispatcher opens Agent Room for typed commands. That
 * is correct for text, but a floating voice session must not open another
 * screen and then claim that the agent answered. This bridge executes the
 * real orchestrator without its separate voice step; the shared voice session
 * speaks the returned summary exactly once.
 */
object KayaVoiceAgentBridge {
    suspend fun executeIfAddressed(context: Context, command: String): KayaVoiceReply? {
        val clean = command.trim()
        val addressed = KayaAgentOrchestrator.matchedAgents(clean)
        val group = KayaAgentOrchestrator.isGroupAddress(clean)
        if (addressed.size != 1 && !group) return null

        val summary = KayaAgentOrchestrator.execute(
            context = context.applicationContext,
            task = clean,
            imageJpeg = null,
            speakAnswer = false,
            onEvent = {},
        )
        val spoken = summary.trim().ifBlank { "Agent ne koi jawab nahi diya." }.take(1_500)
        return KayaVoiceReply(
            speech = spoken,
            displayText = spoken,
            style = com.kayai.assistant.ai.KayAiSpeechStyle.NEUTRAL,
            trace = if (group) "Agent Room: sab agents" else "Agent Room: ${addressed.single().name}",
        )
    }
}
