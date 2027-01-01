package com.kayai.assistant.ai

/** Pure safety policy for multi-step app/web tasks. */
object KayaTaskSafety {
    enum class Risk { SAFE, REVIEW, CONFIRMATION_REQUIRED }

    private val secretWords = listOf(
        "password", "passcode", "otp", "one time password", "cvv", "card number",
        "pin", "पासवर्ड", "पिन", "ओटीपी", "सीवीवी",
    )

    private val finalCommitWords = listOf(
        "payment", "pay now", "proceed to pay", "confirm payment", "make payment",
        "checkout", "place order", "place your order", "submit order", "buy now",
        "confirm booking", "confirm order", "complete booking", "book now", "reserve",
        "send money", "transfer", "submit payment", "pay and", "purchase",
        "booking confirm", "book it", "confirm & pay", "confirm and pay", "pay ₹", "pay rs",
    )

    fun classify(text: String): Risk {
        val lower = text.lowercase().trim()
        if (secretWords.any { it in lower }) return Risk.CONFIRMATION_REQUIRED
        if (finalCommitWords.any { it in lower }) return Risk.CONFIRMATION_REQUIRED
        val reviewWords = listOf("login", "sign in", "submit", "send", "message", "email", "install", "delete", "unsubscribe", "call")
        if (reviewWords.any { it in lower }) return Risk.REVIEW
        return Risk.SAFE
    }

    /** True when an on-screen control label looks like a final payment/order/booking commit button. */
    fun isFinalCommitLabel(label: String): Boolean {
        val lower = label.lowercase().trim()
        if (lower.isBlank()) return false
        return finalCommitWords.any { it in lower }
    }

    /** True when the user's own message explicitly approves the final payment/order/booking step. */
    fun hasExplicitFinalCommit(text: String): Boolean {
        val q = text.lowercase(java.util.Locale.ROOT)
            .replace("don't", "dont")
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (q.isBlank()) return false
        val negatives = setOf("no", "not", "dont", "don't", "nahi", "nahin", "mat", "cancel", "stop", "ruko")
        if (q.split(' ').any { it in negatives }) return false
        val phrases = listOf(
            "pay now", "pay karo", "pay kar", "pay kar do", "payment karo", "payment kar do",
            "make payment", "proceed to pay", "place order", "place the order", "order place",
            "confirm order", "confirm booking", "confirm karo", "confirm kar do", "book kar",
            "book karo", "book kar do", "book now", "buy now", "checkout", "check out",
            "submit payment", "final submit", "send money", "transfer karo", "transfer kar do"
        )
        return phrases.any { it in q }
    }

    /**
     * Short, unambiguous affirmative reply used only after a confirmation stop.
     * Generic acknowledgements ("ok", "theek hai"), politeness ("please") and
     * conversational continuations ("aage", "chalo", "ji") are not authorization.
     */
    fun isExplicitConfirmation(text: String): Boolean {
        val q = text.lowercase(java.util.Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (q.isBlank()) return false
        val tokens = q.split(' ').filter { it.isNotBlank() }
        val negatives = setOf(
            "nahi", "nahin", "na", "no", "not", "cancel", "mat", "stop", "ruko", "band", "dont"
        )
        if (tokens.any { it in negatives }) return false
        val affirmatives = setOf(
            "haan", "ha", "han", "yes", "yeah", "yep", "confirm", "confirmed", "sure", "bilkul",
            "kar", "karo", "kardo", "kijiye"
        )
        return tokens.any { it in affirmatives }
    }

    fun isSensitiveFieldLabel(label: String): Boolean {
        val lower = label.lowercase()
        return secretWords.any { it in lower }
    }
}
