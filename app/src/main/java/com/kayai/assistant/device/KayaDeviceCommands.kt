package com.kayai.assistant.device

import java.util.Locale

/** Pure command parsing for device controls + payment-safety guard. No Android APIs. */
object KayaDeviceCommands {
    fun extractPercent(text: String): Int? {
        val t = text.lowercase(Locale.ROOT)
        if ("full" in t || "poora" in t || "poori" in t || "max" in t) return 100
        if ("half" in t || "aadha" in t || "50%" in t) return 50
        val m = Regex("(\\d{1,3})\\s*(%|percent|pratishat|प्रतिशत)").find(t) ?: return null
        return m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
    }

    fun brightnessPercent(text: String): Int? {
        val t = text.lowercase(Locale.ROOT)
        val hasBrightnessWord = t.contains("brightness") || t.contains("chamak") ||
            t.contains("चमक") || t.contains("roshni") || t.contains("रोशनी") ||
            t.contains("screen light") || t.contains("display light") ||
            t.contains("phone light") || t.contains("फोन की लाइट") || t.contains("स्क्रीन की रोशनी")
        if (!hasBrightnessWord) return null
        val exact = extractPercent(t)
        if (exact != null) return exact
        if (t.contains("kam") || t.contains("कम") || t.contains("low") || t.contains("dim") ||
            t.contains("घटा") || t.contains("down")) return 25
        if (t.contains("zyada") || t.contains("ज्यादा") || t.contains("high") ||
            t.contains("bright") || t.contains("बढ़ा") || t.contains("up")) return 85
        return null
    }

    enum class VolumeStream { MEDIA, RING, NOTIFICATION, ALARM }

    fun volumeCommand(text: String): Pair<VolumeStream, Int>? {
        val t = text.lowercase(Locale.ROOT)
        val pct = extractPercent(t) ?: return null
        val stream = when {
            "ring" in t || "ringtone" in t -> VolumeStream.RING
            "notif" in t || "notification" in t -> VolumeStream.NOTIFICATION
            "alarm" in t -> VolumeStream.ALARM
            else -> VolumeStream.MEDIA
        }
        return stream to pct
    }

    fun isSilentCommand(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        return listOf("silent karo", "silent kar do", "phone silent", "chaup karo").any { it in t } ||
            (t.contains("mute") && t.contains("phone"))
    }

    fun isUnmuteCommand(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        return listOf("unmute", "awaaz wapas", "sound on karo", "silent band karo").any { it in t }
    }

    /** Screen timeout in ms from phrases like "2 minute", "30 second", "1 ghanta". */
    fun screenTimeoutMs(text: String): Long? {
        val t = text.lowercase(Locale.ROOT)
        if (!t.contains("screen timeout") && !t.contains("screen band") && !t.contains("स्क्रीन") && !t.contains("screen off")) return null
        val m = Regex("(\\d+)\\s*(second|sec|minute|min|ghanta|ghante|hour|hr)").find(t) ?: return null
        val amount = m.groupValues[1].toLongOrNull() ?: return null
        val unit = m.groupValues[2]
        val ms = when {
            unit.startsWith("second") || unit == "sec" -> amount * 1_000L
            unit.startsWith("min") -> amount * 60_000L
            else -> amount * 3_600_000L
        }
        return ms.takeIf { it in 5_000L..30 * 60_000L }
    }

    data class UpiPaymentRequest(
        val upiId: String,
        val amountRupees: Double,
        val payeeName: String?,
    )

    private val upiIdRegex = Regex("""[\w.\-]{2,}@[a-zA-Z]{2,}""")
    private val amountRegex = Regex("""(?:rs\.?|₹|inr)?\s*(\d+(?:\.\d{1,2})?)\s*(?:rs|rupees|rupaye|रुपये)?""", RegexOption.IGNORE_CASE)

    /** Sa parse only: a UPI id plus an amount in the same command. Never auto-sends. */
    fun parseUpiPayment(text: String): UpiPaymentRequest? {
        val upi = upiIdRegex.find(text)?.value?.lowercase(Locale.ROOT) ?: return null
        val withoutUpi = text.replace(upi, " ")
        val amountMatch = amountRegex.find(withoutUpi) ?: return null
        val amount = amountMatch.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount > 100_000.0) return null
        return UpiPaymentRequest(upiId = upi, amountRupees = amount, payeeName = extractPayeeName(text, upi))
    }

    private fun extractPayeeName(text: String, upiId: String): String? {
        val before = text.substringBefore(upiId, "").trim().trimEnd('@', ' ').lowercase(Locale.ROOT)
        val stopWords = listOf("ko", "ko bhejo", "bhejna hai", "bhej do", "pay karo", "payment karo", "rs", "rupees")
        var name = before
        for (w in stopWords.sortedByDescending { it.length }) {
            if (name.endsWith(w)) name = name.dropLast(w.length).trim()
        }
        name = name.removePrefix("kaya ").removePrefix("hey kaya ").removePrefix("ok kaya ").trim()
        return name.takeIf { it.length in 2..40 && it.none { c -> c.isDigit() } }
    }

    /** Masks a UPI id for display: "rahul@okhdfc" -> "ra•••@okhdfc". */
    fun maskUpiId(upiId: String): String {
        val parts = upiId.split("@")
        if (parts.size != 2) return "•••"
        val local = parts[0]
        val visible = local.take(2)
        return "$visible•••@${parts[1]}"
    }

    /**
     * Payment/secret safety guard: true when the user asks Kaya to reveal/use a PIN,
     * OTP, CVV or password, or to send money autonomously. Dispatcher answers with the
     * safety refusal instead of any device action.
     */
    fun isPaymentSecretRequest(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        val secretWord = listOf("upi pin", "pin batao", "pin-number", "pin number", "otp batao", "otp do", "cvv", "atm pin", "password batao", "passcode").any { it in t }
        if (secretWord) return true
        val sendVerb = listOf("paise bhejo", "paise bhej do", "transfer kar do", "payment kar do", "payment bhej do", "rs bhej do", "rupees bhej do", "pay kar do").any { it in t }
        val moneyWord = listOf("paise", "payment", "transfer", "rupees", "rs ", "upi").any { it in t }
        return sendVerb && moneyWord
    }

    fun bankingOpenQuery(text: String): String? {
        val t = text.lowercase(Locale.ROOT)
        val triggers = listOf("banking app", "bank app", "upi app", "payment app", "mera bank", "mera banking", "bank khol", "upi khol")
        if (triggers.none { it in t }) return null
        return t
    }
}
