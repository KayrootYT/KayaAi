package com.kayai.assistant.core

import com.kayai.assistant.ai.KayaAgentLoop
import com.kayai.assistant.ai.KayaSmartRouter
import com.kayai.assistant.weather.WeatherVoice
import java.util.Locale

/**
 * Phase 1 Intent Router & typed command schema.
 * Pure, deterministic classification (no second AI brain). Existing runtime
 * components — PhoneActionDispatcher, FeatureAiService, WeatherVoice — remain
 * the sole executors.
 */
internal object KayaIntentRouter {
    enum class Intent { INTERRUPT, CONFIRMATION, WEATHER, PHONE_ACTION, AUTOMATION, CHAT, CLARIFICATION }

    sealed interface KayaCommand {
        val raw: String
        data class Interrupt(override val raw: String) : KayaCommand
        data class Confirmation(override val raw: String, val approved: Boolean) : KayaCommand
        data class Weather(override val raw: String, val city: String?) : KayaCommand
        data class PhoneAction(override val raw: String) : KayaCommand
        data class Automation(override val raw: String) : KayaCommand
        data class Chat(override val raw: String) : KayaCommand
    }

    fun classify(input: String): Intent {
        val q = input.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return Intent.CLARIFICATION
        if (KayaAgentLoop.isInterruptCommand(input)) return Intent.INTERRUPT
        if (isConfirmation(q)) return Intent.CONFIRMATION
        if (KayaSmartRouter.isWeatherQuery(q)) return Intent.WEATHER
        if (AUTOMATION_HINTS.any { it in q }) return Intent.AUTOMATION
        if (PHONE_HINTS.any { it in q }) return Intent.PHONE_ACTION
        return Intent.CHAT
    }

    fun toCommand(input: String): KayaCommand = when (classify(input)) {
        Intent.INTERRUPT -> KayaCommand.Interrupt(input)
        Intent.CONFIRMATION -> KayaCommand.Confirmation(input, isApproval(input))
        Intent.WEATHER -> KayaCommand.Weather(input, WeatherVoice.extractCityName(input.lowercase(Locale.ROOT)))
        Intent.AUTOMATION -> KayaCommand.Automation(input)
        Intent.PHONE_ACTION -> KayaCommand.PhoneAction(input)
        Intent.CHAT, Intent.CLARIFICATION -> KayaCommand.Chat(input)
    }

    /** Validates model-generated screen actions against the existing action allowlist. */
    fun isValidAction(type: String, payload: String): Boolean {
        if (type !in ALLOWED_SCREEN_ACTIONS) return false
        if (payload.length > 600) return false
        val lower = payload.lowercase(Locale.ROOT)
        return listOf("otp", "cvv", "password", "passcode", "card number").none { it in lower }
    }

    private fun isConfirmation(q: String): Boolean =
        APPROVAL_WORDS.any { Regex("""(^|\s)${Regex.escape(it)}(\s|$)""").containsMatchIn(q) } ||
        REJECTION_WORDS.any { Regex("""(^|\s)${Regex.escape(it)}(\s|$)""").containsMatchIn(q) }

    fun isApproval(input: String): Boolean {
        val q = input.trim().lowercase(Locale.ROOT)
        return APPROVAL_WORDS.any { Regex("""(^|\s)${Regex.escape(it)}(\s|$)""").containsMatchIn(q) }
    }

    private val APPROVAL_WORDS = listOf("haan", "हाँ", "हां", "yes", "confirm", "approve", "theek hai", "haan karo")
    private val REJECTION_WORDS = listOf("nahi", "ना", "no", "cancel", "mat karo", "ruko", "reject")
    private val AUTOMATION_HINTS = listOf(
        "order ", "mangwa", " automating", "screen", "tap ", "click ", "scroll", "type ", "open app", "app khol"
    )
    private val PHONE_HINTS = listOf(
        "alarm", "aalam", "alaram", "alram", "timer", "reminder", "call ", "phone", "message", "whatsapp", "sms",
        "torch", "flashlight", "टॉर्च", "फ्लैशलाइट",
        "volume", "वॉल्यूम", "sound", "awaz", "awaaz", "आवाज", "आवाज़",
        "brightness", "brightnes", "brighness", "ब्राइटनेस", "chamak", "चमक", "roshni", "रोशनी",
        "mute", "unmute", "silent", "vibrate", "dnd", "do not disturb",
        "wifi", "wi-fi", "bluetooth", "hotspot", "airplane", "aeroplane", "flight mode", "mobile data", "internet",
        "auto rotate", "rotation", "screen timeout", "screenshot", "camera",
        "pause", "resume", "next song", "previous song", "agla gana", "pichhla gana", "gana roko",
        "settings", "calendar", "battery", "बैटरी", "storage", "time", "date"
    )
    private val ALLOWED_SCREEN_ACTIONS = setOf(
        "READ_SCREEN", "TAP_ID", "CLICK_TEXT", "CLICK_DESCRIPTION", "CLICK_POINT", "VISION_TAP",
        "SCROLL", "TYPE_TEXT", "PRESS_ENTER", "GLOBAL_ACTION", "OPEN_APP", "OPEN_URL",
        "BROWSER_SEARCH", "WAIT", "WAIT_FOR_TEXT", "VERIFY_TEXT", "CAPTURE_AND_ANALYZE",
        "LONG_PRESS", "SWIPE", "FIND_UI", "RUN_MACRO", "CONFIRM_ACTION", "TODO",
        "SET_ALARM", "REMINDER", "CALL", "SEND_WHATSAPP", "SEND_SMS", "YOUTUBE_PLAY",
        "TORCH", "VOLUME", "SETTINGS", "REMEMBER", "FORGET", "LEARN_SKILL"
    )
}
