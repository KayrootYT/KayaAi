package com.kayai.assistant.ai

/** Final safety/recovery rules for an autonomous screen task. */
object KayaFinalSafety {
    private val stopTerms = listOf(
        "captcha", "security challenge", "otp", "password", "passcode", "pin",
        "cvv", "card number", "login", "sign in", "checkout", "payment", "pay now",
        "place order", "confirm booking", "buy now", "submit payment"
    )

    fun mustStop(screenText: String): Boolean {
        val lower = screenText.lowercase()
        return stopTerms.any { it in lower }
    }

    fun normalizeCoordinate(raw: String, screenWidth: Int, screenHeight: Int): Pair<Int, Int>? {
        val parts = raw.split(',', limit = 2).map { it.trim().toFloatOrNull() }
        if (parts.size != 2 || parts.any { it == null }) return null
        val x = parts[0]!!
        val y = parts[1]!!
        val px = if (x in 0f..1f) (x * screenWidth) else x
        val py = if (y in 0f..1f) (y * screenHeight) else y
        if (px !in 0f..screenWidth.toFloat() || py !in 0f..screenHeight.toFloat()) return null
        return px.toInt() to py.toInt()
    }
}
