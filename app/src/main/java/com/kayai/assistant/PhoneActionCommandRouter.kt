package com.kayai.assistant

/** Deterministic allow-list parser for explicit app-launch requests; it never executes an action. */
internal data class InstalledAppTarget(val label: String, val packageName: String)

internal object PhoneActionCommandRouter {
    internal data class Match(
        val targets: List<InstalledAppTarget>,
        val message: String,
        val recognized: Boolean = true
    )

    fun resolve(command: String, installedApps: List<InstalledAppTarget>): Match {
        val normalized = command.trim().lowercase()
            // Normalize common Hindi-script app names and action words from speech recognition.
            .replace("व्हाट्सएप", "whatsapp")
            .replace("व्हाट्सऐप", "whatsapp")
            .replace("वॉट्सऐप", "whatsapp")
            .replace("वाट्सएप", "whatsapp")
            .replace("व्हाट्स ऐप", "whatsapp")
            .replace("व्हाट्सप्प", "whatsapp")
            .replace("यूट्यूब", "youtube")
            .replace("युट्यूब", "youtube")
            .replace("क्रोम", "chrome")
            .replace("टेलीग्राम", "telegram")
            .replace("फेसबुक", "facebook")
            .replace("कैमरा", "camera")
            .replace("चैट जीपीटी", "chatgpt")
            .replace("इंस्टाग्राम", "instagram")
            .replace("इंस्टा", "instagram")
            .replace("कैलकुलेटर", "calculator")
            .replace("गैलरी", "gallery")
            .replace("स्पॉटिफाई", "spotify")
            .replace("मैप्स", "maps")
            .replace("गूगल मैप्स", "google maps")
            .replace("जीमेल", "gmail")
            .replace("सेटिंग्स", "settings")
            .replace("सेटिंग", "settings")
            .replace("ओपन", "open")
            .replace("ऑन करो", "open")
            .replace("चालू करो", "open")
            .replace("कर दो", "kar do")
            .replace("कर दे", "kar do")
            .replace("करो", "karo")
            .replace("खोल दो", "khol do")
            .replace("खोल दे", "khol do")
            .replace("खोलो", "kholo")
            .replace("चला दो", "chala do")
            .replace("चला दे", "chala do")
            .replace("चलाओ", "chalao")
            .replace("दिखाओ", "dikhao")
            .replace("दिखा दो", "dikha do")
            .replace(Regex("[.!?।,]+$"), "")
            .replace(Regex("\\s+"), " ")
        var phrase = normalized
        listOf(
            "hey kaya ", "ok kaya ", "hi kaya ", "kaya ", "hey kay ", "ok kay ", "kay ",
            "please ", "can you ", "could you ", "mujhe ", "mere liye ", "zara ", "jara ",
            "yaar ", "bhai ", "ek kaam karo ", "plz "
        ).forEach { prefix ->
            if (phrase.startsWith(prefix)) phrase = phrase.removePrefix(prefix).trim()
        }
        listOf(" na", " please", " yaar", " bhai", " jaldi").forEach { suffix ->
            if (phrase.endsWith(suffix) && phrase.length > suffix.length + 2) {
                phrase = phrase.removeSuffix(suffix).trim()
            }
        }

        val actionPrefixes = listOf(
            "open ", "launch ", "start ", "app kholo ", "app khol do ",
            "kholo ", "khol do ", "chalao ", "chala do ", "dikhao ", "dikha do "
        )
        val actionSuffixes = listOf(
            " open karo", " open kar do", " open kar de", " open karna",
            " kholo", " khol do", " khol de", " kholna", " khol",
            " chalao", " chala do", " chala de", " start karo", " launch karo",
            " dikhao", " dikha do", " on karo"
        )
        var appQuery = when {
            actionPrefixes.any { phrase.startsWith(it) } -> {
                val prefix = actionPrefixes.first { phrase.startsWith(it) }
                phrase.removePrefix(prefix).trim()
            }
            actionSuffixes.any { phrase.endsWith(it) } -> phrase
            // Support bare spoken app names like just "WhatsApp" or "YouTube".
            installedApps.any { it.label.trim().equals(phrase, ignoreCase = true) } -> phrase
            else -> return Match(emptyList(), "", recognized = false)
        }
        val suffix = actionSuffixes.firstOrNull { appQuery.endsWith(it) }
        if (suffix != null) appQuery = appQuery.removeSuffix(suffix).trim()
        appQuery = appQuery.removePrefix("the ").removePrefix("app ")
            .removeSuffix(" application").removeSuffix(" app").trim()
        if (appQuery.isBlank()) return Match(emptyList(), "Tell me which app to open.")

        val exact = installedApps.filter { it.label.trim().equals(appQuery, ignoreCase = true) }
        val matches = if (exact.isNotEmpty()) exact else installedApps.filter {
            it.label.equals(appQuery, ignoreCase = true) ||
                appQuery.startsWith(it.label + " ", ignoreCase = true)
        }
        return when (matches.size) {
            0 -> Match(emptyList(), "I couldn't find an installed app named $appQuery.")
            1 -> Match(matches, "Opening ${matches.first().label}.")
            else -> Match(matches.take(8), "I found multiple apps matching $appQuery.")
        }
    }
}
