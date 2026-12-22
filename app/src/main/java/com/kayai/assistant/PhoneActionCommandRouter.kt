package com.kayai.assistant

/** Deterministic allow-list parser for explicit app-launch requests; it never executes an action. */
internal data class InstalledAppTarget(val label: String, val packageName: String)

internal object PhoneActionCommandRouter {
    internal data class Match(
        val targets: List<InstalledAppTarget>,
        val message: String,
        val recognized: Boolean = true
    )

    private val hindiReplacements = listOf(
        "व्हाट्सएप" to "whatsapp",
        "व्हाट्सऐप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp",
        "वाट्सएप" to "whatsapp",
        "व्हाट्स ऐप" to "whatsapp",
        "व्हाट्सप्प" to "whatsapp",
        "यूट्यूब" to "youtube",
        "युट्यूब" to "youtube",
        "क्रोम" to "chrome",
        "ब्राउज़र" to "chrome",
        "ब्राउजर" to "chrome",
        "टेलीग्राम" to "telegram",
        "फेसबुक" to "facebook",
        "कैमरा" to "camera",
        "चैट जीपीटी" to "chatgpt",
        "इंस्टाग्राम" to "instagram",
        "इंस्टा" to "instagram",
        "कैलकुलेटर" to "calculator",
        "गैलरी" to "gallery",
        "फोटोज" to "photos",
        "फोटो" to "photos",
        "स्पॉटिफाई" to "spotify",
        "मैप्स" to "maps",
        "गूगल मैप्स" to "google maps",
        "जीमेल" to "gmail",
        "पेटीएम" to "paytm",
        "फोनपे" to "phonepe",
        "गूगल पे" to "google pay",
        "जीपे" to "google pay",
        "प्ले स्टोर" to "play store",
        "प्लेस्टोर" to "play store",
        "स्नैपचैट" to "snapchat",
        "फ्लिपकार्ट" to "flipkart",
        "अमेज़न" to "amazon",
        "अमेजन" to "amazon",
        "नेटफ्लिक्स" to "netflix",
        "हॉटस्टार" to "hotstar",
        "ज़ोमैटो" to "zomato",
        "जोमैटो" to "zomato",
        "स्विगी" to "swiggy",
        "ट्रूकॉलर" to "truecaller",
        "जेमिनी" to "gemini",
        "कैलेंडर" to "calendar",
        "कॉन्टैक्ट्स" to "contacts",
        "कांटेक्ट" to "contacts",
        "मैसेज" to "messages",
        "मैसेजेस" to "messages",
        "फाइल मैनेजर" to "files",
        "फाइल्स" to "files",
        "क्लॉक" to "clock",
        "घड़ी" to "clock",
        "सेटिंग्स" to "settings",
        "सेटिंग" to "settings",
        "ओपन" to "open",
        "ऑन करो" to "open",
        "चालू करो" to "open",
        "कर दो" to "kar do",
        "कर दे" to "kar do",
        "करो" to "karo",
        "खोल दो" to "khol do",
        "खोल दे" to "khol do",
        "खोलो" to "kholo",
        "चला दो" to "chala do",
        "चला दे" to "chala do",
        "चलाओ" to "chalao",
        "दिखाओ" to "dikhao",
        "दिखा दो" to "dikha do"
    )

    private val aliasMap = mapOf(
        "gpay" to listOf("google pay", "gpay"),
        "g pay" to listOf("google pay", "gpay"),
        "google pay" to listOf("google pay", "gpay"),
        "insta" to listOf("instagram"),
        "yt" to listOf("youtube"),
        "fb" to listOf("facebook"),
        "wa" to listOf("whatsapp"),
        "browser" to listOf("chrome", "google chrome", "samsung internet", "brave", "firefox"),
        "chrome" to listOf("chrome", "google chrome"),
        "gallery" to listOf("gallery", "photos", "google photos", "album"),
        "photos" to listOf("photos", "google photos", "gallery"),
        "playstore" to listOf("google play store", "play store"),
        "play store" to listOf("google play store", "play store"),
        "maps" to listOf("maps", "google maps"),
        "files" to listOf("files", "file manager", "my files", "files by google"),
        "messages" to listOf("messages", "messaging", "sms"),
        "dialer" to listOf("phone", "dialer", "contacts"),
        "hotstar" to listOf("hotstar", "jiohotstar", "disney+ hotstar")
    )

    private fun normalizeLabel(label: String): String =
        label.replace('\u00A0', ' ')
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun resolve(command: String, installedApps: List<InstalledAppTarget>): Match {
        var normalized = command.trim().lowercase()
        for ((src, dst) in hindiReplacements) {
            normalized = normalized.replace(src, dst)
        }
        normalized = normalized
            .replace(Regex("[.!?।,]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        var phrase = normalized
        listOf(
            "hey kaya ", "ok kaya ", "hi kaya ", "kaya ", "hey kay ", "ok kay ", "kay ",
            "please ", "can you ", "could you ", "mujhe ", "mere liye ", "zara ", "jara ",
            "yaar ", "bhai ", "ek kaam karo ", "plz "
        ).forEach { prefix ->
            if (phrase.startsWith(prefix)) phrase = phrase.removePrefix(prefix).trim()
        }
        listOf(" na", " please", " yaar", " bhai", " jaldi", " karke do", " karke de").forEach { suffix ->
            if (phrase.endsWith(suffix) && phrase.length > suffix.length + 2) {
                phrase = phrase.removeSuffix(suffix).trim()
            }
        }

        val actionPrefixes = listOf(
            "open ", "launch ", "start ", "app kholo ", "app khol do ",
            "kholo ", "khol do ", "chalao ", "chala do ", "dikhao ", "dikha do "
        )
        val actionSuffixes = listOf(
            " open karo", " open kar do", " open kar de", " open kar", " open karna",
            " kholo", " khol do", " khol de", " kholna", " khol", " khol ke do",
            " chalao", " chala do", " chala de", " chalu kar", " start karo", " launch karo",
            " dikhao", " dikha do", " on karo", " on kar"
        )
        var appQuery = when {
            actionPrefixes.any { phrase.startsWith(it) } -> {
                val prefix = actionPrefixes.first { phrase.startsWith(it) }
                phrase.removePrefix(prefix).trim()
            }
            actionSuffixes.any { phrase.endsWith(it) } -> phrase
            installedApps.any { normalizeLabel(it.label) == normalizeLabel(phrase) } -> phrase
            else -> return Match(emptyList(), "", recognized = false)
        }
        val suffix = actionSuffixes.firstOrNull { appQuery.endsWith(it) }
        if (suffix != null) appQuery = appQuery.removeSuffix(suffix).trim()
        appQuery = appQuery.removePrefix("the ").removePrefix("app ")
            .removeSuffix(" application").removeSuffix(" app").removeSuffix(" wala").trim()
        if (appQuery.isBlank()) return Match(emptyList(), "Tell me which app to open.")

        val queryNorm = normalizeLabel(appQuery)
        val queryCompact = queryNorm.replace(" ", "")

        fun findMatchesFor(q: String): List<InstalledAppTarget> {
            val qCompact = q.replace(" ", "")
            // 1. Exact label match
            val exact = installedApps.filter { normalizeLabel(it.label) == q }
            if (exact.isNotEmpty()) return exact

            // 2. Compact match (e.g. "playstore" == "play store", "youtube" == "you tube")
            val compact = installedApps.filter { normalizeLabel(it.label).replace(" ", "") == qCompact }
            if (compact.isNotEmpty()) return compact

            // 3. Stripping vendor prefix ("Google Chrome" -> "Chrome", "Samsung Gallery" -> "Gallery")
            val stripped = installedApps.filter {
                val l = normalizeLabel(it.label)
                l.removePrefix("google ") == q || l.removePrefix("samsung ") == q ||
                    l.removePrefix("mi ") == q || l.removePrefix("microsoft ") == q
            }
            if (stripped.isNotEmpty()) return stripped

            // 4. Word-boundary / startsWith / contains match
            val wordMatches = installedApps.filter {
                val l = normalizeLabel(it.label)
                l.startsWith("$q ") || l.endsWith(" $q") || " $q " in l || q.startsWith("$l ")
            }
            if (wordMatches.isNotEmpty()) return wordMatches

            if (q.length >= 3) {
                return installedApps.filter { normalizeLabel(it.label).contains(q) }
            }
            return emptyList()
        }

        var matches = findMatchesFor(queryNorm)
        if (matches.isEmpty()) {
            val aliases = aliasMap[queryNorm] ?: aliasMap[queryCompact]
            if (aliases != null) {
                for (alias in aliases) {
                    val found = findMatchesFor(alias)
                    if (found.isNotEmpty()) {
                        matches = found
                        break
                    }
                }
            }
        }

        // If e.g. "WhatsApp" matches both "WhatsApp" and "WhatsApp Business", prefer shortest exact/prefix match if one is clearly primary
        if (matches.size > 1) {
            val shortest = matches.minByOrNull { it.label.length }
            if (shortest != null && normalizeLabel(shortest.label) == queryNorm) {
                matches = listOf(shortest)
            }
        }

        return when (matches.size) {
            0 -> Match(emptyList(), "I couldn't find an installed app named $appQuery.")
            1 -> Match(matches, "Opening ${matches.first().label}.")
            else -> Match(matches.take(8), "I found multiple apps matching $appQuery.")
        }
    }
}
