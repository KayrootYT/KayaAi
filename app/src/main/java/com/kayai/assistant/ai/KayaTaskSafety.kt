package com.kayai.assistant.ai

/** Pure safety policy for multi-step app/web tasks. */
object KayaTaskSafety {
    enum class Risk { SAFE, REVIEW, CONFIRMATION_REQUIRED }

    private val secretWords = listOf(
        "password", "passcode", "otp", "one time password", "cvv", "card number",
        "pin", "पासवर्ड", "पिन", "ओटीपी", "सीवीवी",
    )

    private val finalCommitWords = listOf(
        "payment", "pay now", "checkout", "place order", "buy now", "confirm booking",
        "confirm order", "book now", "reserve", "send money", "transfer", "submit payment",
        "pay and", "purchase", "booking confirm", "book it",
    )

    fun classify(text: String): Risk {
        val lower = text.lowercase().trim()
        if (secretWords.any { it in lower }) return Risk.CONFIRMATION_REQUIRED
        if (finalCommitWords.any { it in lower }) return Risk.CONFIRMATION_REQUIRED
        val reviewWords = listOf("login", "sign in", "submit", "send", "message", "email", "install", "delete", "unsubscribe", "call")
        if (reviewWords.any { it in lower }) return Risk.REVIEW
        return Risk.SAFE
    }

    fun isSensitiveFieldLabel(label: String): Boolean {
        val lower = label.lowercase()
        return secretWords.any { it in lower }
    }
}
