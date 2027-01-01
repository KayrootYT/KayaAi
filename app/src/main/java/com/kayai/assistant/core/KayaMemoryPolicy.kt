package com.kayai.assistant.core

/** Privacy gate for user-authored long-term memory notes. */
internal object KayaMemoryPolicy {
    private const val MAX_LENGTH = 500

    private val SECRET_PATTERNS = listOf(
        Regex("""(?i)\b(?:otp|cvv|pin|password|passcode|card\s*number|secret\s*key|api\s*key)\b"""),
        Regex("""\b(?:\d[ -]?){6,}\b"""), // OTPs, card/phone-like long numbers
        Regex("""(?i)\b(?:screen|screenshot|ui\s*tree)\s*(?:text|dump|content)\b"""),
    )

    fun isSafe(text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank() || clean.length > MAX_LENGTH) return false
        return SECRET_PATTERNS.none { it.containsMatchIn(clean) }
    }
}
