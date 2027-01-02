package com.kayai.assistant.device

import java.util.Locale

/** Pure command parsing for device controls + payment-safety guard. No Android APIs. */
object KayaDeviceCommands {
    private fun normalize(text: String): String = text
        .map { ch -> if (ch in '०'..'९') ('0' + (ch - '०')) else ch }
        .joinToString("")
        .lowercase(Locale.ROOT)
        .replace(Regex("[.!?।,]+$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun containsWord(t: String, words: List<String>): Boolean =
        words.any { w ->
            if (w.all { it.isLetter() && it.code < 128 }) Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(t)
            else w in t
        }

    fun extractPercent(text: String, allowBareNumber: Boolean = false): Int? {
        val t = normalize(text)
        if (containsWord(t, listOf("full", "poora", "poori", "pura", "puri", "max", "maximum", "फुल", "पूरा", "मैक्स"))) return 100
        if (containsWord(t, listOf("half", "aadha", "adha", "50%", "medium", "आधा", "मीडियम"))) return 50
        if (containsWord(t, listOf("minimum", "zero", "bilkul kam", "मिनिमम", "जीरो"))) return 0
        val explicit = Regex("(\\d{1,3})\\s*(%|percent|pratishat|प्रतिशत|per\\s*cent)").find(t)
        if (explicit != null) return explicit.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
        if (allowBareNumber) {
            val bare = Regex("\\b(\\d{1,3})\\b").find(t)
            if (bare != null) {
                val n = bare.groupValues[1].toIntOrNull()
                if (n != null && n in 0..100) return n
            }
        }
        return null
    }

    private fun hasBrightnessWord(t: String): Boolean = listOf(
        "brightness", "brightnes", "brighness", "britness", "ब्राइटनेस",
        "chamak", "चमक", "roshni", "रोशनी",
        "screen light", "display light", "phone light", "screen ki light",
        "फोन की लाइट", "स्क्रीन की रोशनी", "स्क्रीन लाइट", "डिस्प्ले लाइट", "स्क्रीन चमक"
    ).any { it in t }

    private fun hasUpWord(t: String): Boolean = listOf(
        "up", "badha", "badhao", "badha do", "badha de", "increase", "raise", "high", "higher",
        "zyada", "jyada", "jada", "tez", "bright", "brighter", "plus", "more", "ऊपर", "बढ़ा",
        "बढा", "ज्यादा", "ज़्यादा", "तेज", "तेज़", "अधिक"
    ).any { w -> if (w.all { it.isLetter() && it.code < 128 }) Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(t) else w in t }

    private fun hasDownWord(t: String): Boolean = listOf(
        "down", "kam", "kum", "ghata", "ghatao", "decrease", "lower", "low", "dim", "dheem", "dheemi",
        "slow", "less", "minus", "नीचे", "कम", "घटा", "धीमी", "धीमा", "हल्का", "मद्धम"
    ).any { w -> if (w.all { it.isLetter() && it.code < 128 }) Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(t) else w in t }

    private fun hasOnWord(t: String): Boolean = listOf(
        "on", "enable", "chalu", "start", "jala", "jalao", "open", "ऑन", "चालू", "जला"
    ).any { w -> if (w.all { it.isLetter() && it.code < 128 }) Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(t) else w in t }

    private fun hasOffWord(t: String): Boolean = listOf(
        "off", "disable", "band", "stop", "bujha", "bujhao", "close", "ऑफ", "बंद", "बुझा"
    ).any { w -> if (w.all { it.isLetter() && it.code < 128 }) Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(t) else w in t }

    fun autoBrightnessCommand(text: String): Boolean? {
        val t = normalize(text)
        if (!hasBrightnessWord(t) || (!t.contains("auto") && !t.contains("adaptive") && !t.contains("ऑटो"))) return null
        return when {
            hasOffWord(t) -> false
            hasOnWord(t) -> true
            else -> true
        }
    }

    /** Exact brightness percentage (0..100). Returns null for relative up/down (see [brightnessDelta]). */
    fun brightnessPercent(text: String): Int? {
        val t = normalize(text)
        if (!hasBrightnessWord(t)) return null
        if (t.contains("auto") || t.contains("adaptive") || t.contains("ऑटो")) return null
        return extractPercent(t, allowBareNumber = true)
    }

    /** Relative brightness step (+20 or -20 percent) for phrases like "brightness up", "brightness kam karo". */
    fun brightnessDelta(text: String): Int? {
        val t = normalize(text)
        if (!hasBrightnessWord(t)) return null
        if (t.contains("auto") || t.contains("adaptive") || t.contains("ऑटो")) return null
        if (extractPercent(t, allowBareNumber = true) != null) return null
        return when {
            hasDownWord(t) -> -20
            hasUpWord(t) -> 20
            else -> null
        }
    }

    enum class VolumeStream { MEDIA, RING, NOTIFICATION, ALARM }

    private fun hasVolumeWord(t: String): Boolean = listOf(
        "volume", "volum", "vol", "sound", "awaz", "awaaz", "aawaz", "avaaz", "ringtone",
        "वॉल्यूम", "वाल्यूम", "आवाज", "आवाज़", "अवाज", "साउंड", "रिंगटोन"
    ).any { it in t }

    private fun detectStream(t: String): VolumeStream = when {
        "ring" in t || "ringtone" in t || "रिंगटोन" in t || "कॉल" in t -> VolumeStream.RING
        "notif" in t || "notification" in t || "नोटिफिकेशन" in t -> VolumeStream.NOTIFICATION
        "alarm" in t || "अलार्म" in t -> VolumeStream.ALARM
        else -> VolumeStream.MEDIA
    }

    fun volumeCommand(text: String): Pair<VolumeStream, Int>? {
        val t = normalize(text)
        if (!hasVolumeWord(t) && !t.contains("ringtone") && !t.contains("notification") && !t.contains("alarm")) return null
        val pct = extractPercent(t, allowBareNumber = true) ?: return null
        return detectStream(t) to pct
    }

    /** Relative volume step (+20 or -20 percent) for natural phrases like "volume up karo", "awaz kam kar do". */
    fun volumeDelta(text: String): Pair<VolumeStream, Int>? {
        val t = normalize(text)
        if (!hasVolumeWord(t)) return null
        if (extractPercent(t, allowBareNumber = true) != null) return null
        val stream = detectStream(t)
        return when {
            hasDownWord(t) -> stream to -20
            hasUpWord(t) -> stream to 20
            else -> null
        }
    }

    fun isMuteCommand(text: String): Boolean {
        val t = normalize(text)
        return Regex("\\bmute\\b").containsMatchIn(t) && !t.contains("unmute") ||
            listOf("awaz band", "awaaz band", "sound band", "sound off", "audio off", "म्यूट", "आवाज बंद", "आवाज़ बंद", "साउंड बंद").any { it in t }
    }

    fun isSilentCommand(text: String): Boolean {
        val t = normalize(text)
        return listOf("silent karo", "silent kar do", "silent kar de", "silent mode", "phone silent", "chaup karo", "chup karo", "साइलेंट", "चुप कर").any { it in t } ||
            (t.contains("mute") && t.contains("phone"))
    }

    fun isVibrateCommand(text: String): Boolean {
        val t = normalize(text)
        return listOf("vibrate", "vibration", "वाइब्रेट", "वाइब्रेशन").any { it in t } && !hasOffWord(t)
    }

    fun isUnmuteCommand(text: String): Boolean {
        val t = normalize(text)
        return listOf(
            "unmute", "awaaz wapas", "awaz wapas", "sound on", "sound chalu", "awaaz chalu", "awaz chalu",
            "normal mode", "ring mode", "silent band", "silent hata", "silent off",
            "अनम्यूट", "आवाज़ चालू", "आवाज चालू", "साइलेंट बंद", "साइलेंट हटा", "नॉर्मल मोड", "रिंग मोड"
        ).any { it in t }
    }

    fun torchCommand(text: String): Boolean? {
        val t = normalize(text)
        val hasTorch = listOf("torch", "flashlight", "flash light", "flash", "टॉर्च", "फ्लैशलाइट", "फ्लैश").any { it in t }
        val isScreenLight = hasBrightnessWord(t)
        if (!hasTorch || isScreenLight) return null
        return when {
            hasOffWord(t) -> false
            hasOnWord(t) -> true
            else -> null
        }
    }

    fun autoRotateCommand(text: String): Boolean? {
        val t = normalize(text)
        val hasRotate = listOf("auto rotate", "autorotate", "auto-rotate", "screen rotate", "screen rotation", "rotation", "ऑटो रोटेट", "रोटेशन").any { it in t }
        if (!hasRotate) return null
        return when {
            hasOffWord(t) || "lock" in t || "band" in t -> false
            hasOnWord(t) -> true
            else -> null
        }
    }

    /** Returns one of "play_pause", "play", "pause", "next", "previous", or null. */
    fun mediaControlCommand(text: String): String? {
        val t = normalize(text)
        if ("youtube" in t || "यूट्यूब" in t) return null
        val next = listOf("next song", "next track", "next music", "agla gana", "agla gaana", "skip song", "अगला गाना", "गाना बदलो", "नेक्स्ट सॉन्ग").any { it in t }
        if (next) return "next"
        val prev = listOf("previous song", "prev song", "pichhla gana", "pichla gaana", "previous track", "पिछला गाना").any { it in t }
        if (prev) return "previous"
        val pause = listOf("pause music", "pause song", "gana roko", "gaana roko", "gana pause", "music band", "music pause", "stop music", "गाना रोको", "म्यूजिक बंद", "गाना बंद", "पॉज़").any { it in t }
        if (pause) return "pause"
        val play = listOf("resume music", "resume song", "play music", "gana chalu", "gaana chalu", "music on", "music resume", "गाना फिर से चलाओ", "म्यूजिक चलाओ").any { it in t }
        if (play) return "play"
        if (t in setOf("pause", "पॉज़", "रोको")) return "pause"
        if (t in setOf("resume", "play pause", "play/pause")) return "play_pause"
        return null
    }

    /** Extracts timer duration in seconds (1..86400) for phrases like "5 minute ka timer". */
    fun timerSeconds(text: String): Long? {
        val t = normalize(text)
        if ("timer" !in t && "टाइमर" !in t) return null
        if ("aadhe ghante" in t || "आधे घंटे" in t) return 1_800L
        val m = Regex("(\\d{1,4})\\s*(seconds?|secs?|sec|सेकंड|minutes?|mins?|min|मिनट|hours?|hrs?|hr|ghanta|ghante|घंटा|घंटे)").find(t)
            ?: return null
        val amount = m.groupValues[1].toLongOrNull() ?: return null
        val unit = m.groupValues[2]
        val secs = when {
            unit.startsWith("sec") || unit.startsWith("सेक") -> amount
            unit.startsWith("min") || unit.startsWith("मिन") -> amount * 60L
            else -> amount * 3_600L
        }
        return secs.takeIf { it in 1L..86_400L }
    }

    /** Screen timeout in ms from phrases like "2 minute", "30 second", "1 ghanta". */
    fun screenTimeoutMs(text: String): Long? {
        val t = normalize(text)
        if (!t.contains("screen timeout") && !t.contains("screen band") && !t.contains("स्क्रीन") && !t.contains("screen off")) return null
        val m = Regex("(\\d+)\\s*(second|sec|minute|min|ghanta|ghante|hour|hr|सेकंड|मिनट|घंटा|घंटे)").find(t) ?: return null
        val amount = m.groupValues[1].toLongOrNull() ?: return null
        val unit = m.groupValues[2]
        val ms = when {
            unit.startsWith("second") || unit == "sec" || unit.startsWith("सेक") -> amount * 1_000L
            unit.startsWith("min") || unit.startsWith("मिन") -> amount * 60_000L
            else -> amount * 3_600_000L
        }
        return ms.takeIf { it in 5_000L..30 * 60_000L }
    }

    /** Maps common system toggle/settings requests to (kind, label). */
    fun settingsTarget(text: String): Pair<String, String>? {
        val t = normalize(text)
        val hasIntent = hasOnWord(t) || hasOffWord(t) || listOf("khol", "open", "setting", "dikha", "panel", "check", "बदल", "खोल", "दिखा", "सेटिंग", "मोड").any { it in t }
        if (!hasIntent) return null
        return when {
            listOf("hotspot", "tethering", "हॉटस्पॉट").any { it in t } -> "hotspot" to "Hotspot settings"
            listOf("airplane", "aeroplane", "flight mode", "फ्लाइट मोड", "एयरप्लेन").any { it in t } -> "airplane" to "Airplane mode settings"
            listOf("mobile data", "cellular data", "data on", "data off", "net on", "net off", "internet", "मोबाइल डेटा", "डेटा").any { it in t } -> "internet_panel" to "Internet panel"
            listOf("wifi", "wi-fi", "वाईफाई", "वाई-फाई").any { it in t } -> "wifi_panel" to "Wi-Fi panel"
            listOf("bluetooth", "ब्लूटूथ").any { it in t } -> "bluetooth" to "Bluetooth settings"
            listOf("location", "gps", "लोकेशन", "जीपीएस").any { it in t } -> "location" to "Location settings"
            listOf("dnd", "do not disturb", "डू नॉट डिस्टर्ब").any { it in t } -> "dnd" to "Do Not Disturb settings"
            listOf("dark mode", "night mode", "display setting", "डार्क मोड", "डिस्प्ले सेटिंग").any { it in t } -> "display" to "Display settings"
            listOf("sound setting", "audio setting", "volume panel", "साउंड सेटिंग").any { it in t } -> "volume_panel" to "Volume panel"
            listOf("battery saver", "power saving", "बैटरी सेवर").any { it in t } -> "battery_saver" to "Battery saver settings"
            listOf("storage setting", "स्टोरेज सेटिंग").any { it in t } -> "storage" to "Storage settings"
            listOf("accessibility", "एक्सेसिबिलिटी").any { it in t } -> "accessibility" to "Accessibility settings"
            listOf("date setting", "time setting", "डेट सेटिंग").any { it in t } -> "date" to "Date & time settings"
            listOf("show alarm", "alarm khol", "alarms khol", "alarm list", "अलार्म खोल", "अलार्म दिखा").any { it in t } -> "alarms" to "Alarms"
            listOf("open settings", "settings khol", "phone settings", "सेटिंग खोल", "सेटिंग्स खोल").any { it in t } -> "settings" to "Android Settings"
            else -> null
        }
    }

    data class UpiPaymentRequest(
        val upiId: String,
        val amountRupees: Double,
        val payeeName: String?,
    )

    private val upiIdRegex = Regex("""[\w.\-]{2,}@[a-zA-Z]{2,}""")
    private val amountRegex = Regex("""(?:rs\.?|₹|inr)?\s*(\d+(?:\.\d{1,2})?)\s*(?:rs|rupees|rupaye|रुपये)?""", RegexOption.IGNORE_CASE)

    /** Safe parse only: a UPI id plus an amount in the same command. Never auto-sends. */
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
