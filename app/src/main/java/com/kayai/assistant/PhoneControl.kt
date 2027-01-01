package com.kayai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager

/** Voice/text commands that control the phone: calls, SMS, WhatsApp, email, answering calls. Sending always asks first. */
internal object PhoneControl {
    private class Pending(val prompt: String, val at: Long, val run: () -> String)
    private var pending: Pending? = null

    private val callRe = listOf(
        Regex("^(.+?)\\s+(?:ko|को)\\s+(?:call|phone|कॉल|फोन|फ़ोन)\\s+(?:karo|lagao|laga do|kar do|kardo|karna|करो|लगाओ|लगा दो|कर दो|कर दे)$", RegexOption.IGNORE_CASE),
        Regex("^(?:call|phone|कॉल|फोन)\\s+(?:karo|lagao|laga do|करो|लगाओ)\\s+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:call|phone|dial)\\s+(.+)$", RegexOption.IGNORE_CASE),
    )
    private val smsRe = listOf(
        Regex("^(.+?)\\s+(?:ko|को)\\s+(?:sms|message|msg|मैसेज|एसएमएस)\\s+(?:bhejo|karo|bhej do|bhej de|भेजो|करो|भेज दो|भेज दे)\\s+(?:ki\\s+|कि\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:sms|मैसेज)\\s+(?:bhejo|karo|भेजो|करो)\\s+(.+?)\\s+(?:ko|को)\\s+(?:ki\\s+|कि\\s+)?(.+)$", RegexOption.IGNORE_CASE),
    )
    private val waRe = listOf(
        Regex("^(.+?)\\s+(?:ko|को)\\s+(?:whatsapp|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप)\\s+(?:bhejo|karo|par|pe|पर|पे)?\\s*(?:message|msg|मैसेज)?\\s*(?:bhejo|karo|bhej do|bhej de|भेजो|करो|भेज दो)?\\s+(?:ki\\s+|कि\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:whatsapp|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप)\\s+(?:bhejo|karo|भेजो|करो)\\s+(.+?)\\s+(?:ko|को)\\s+(?:ki\\s+|कि\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:whatsapp|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप)\\s+(?:par|pe|पर|पे)\\s+(.+?)\\s+(?:ko|को)\\s+(?:message|msg|मैसेज)\\s+(?:bhejo|karo|bhej do|bhej de|भेजो|करो|भेज दो)\\s+(?:ki\\s+|कि\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:send|msg)\\s+(.+?)\\s+on\\s+whatsapp\\s+(.+)$", RegexOption.IGNORE_CASE),
    )
    private val mailRe = Regex("^email\\s+(?:bhejo|karo)\\s+(\\S+@\\S+)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private const val WA = "(?:whatsapp|व्हाट्सएप|व्हाट्सऐप|वॉट्सऐप|वाट्सएप|व्हाट्सप्प)"
    private val hindiWa = Regex("^$WA\\s+(?:पे|पर|pe|par)\\s+(?:(?:मेरा|मेरे|mera|mere)\\s+(?:दोस्त|dost)\\s+(?:है\\s+|hai\\s+)?)?(.+?)\\s+(?:को|ko|उसको|usko)\\s+(?:(?:message|मैसेज)\\s+(?:कर\\s*(?:दे|दो)|karo|kar de|kar do)[,\\s]+)?(.+?)(?:\\s+(?:लिख\\s*(?:के|कर)|likh ?ke))?(?:\\s+(?:भेज\\s*(?:दे|दो)|भेजो|bhej de|bhej do|bhejo))?$", RegexOption.IGNORE_CASE)
    private val playRe = Regex("^(?:(?:youtube|यूट्यूब)\\s+(?:पे|पर|में|pe|par|me)\\s+)?(.*?)\\s*(?:प्ले\\s*कर(?:\\s*(?:दो|दे))?|play\\s*(?:karo|kar do|kar de)|चलाओ|चला\\s*(?:दो|दे)|chalao|baja do|बजाओ|बजा\\s*(?:दो|दे)|lagao|लगाओ|लगा\\s*(?:दो|दे)|dikhao|दिखाओ)$", RegexOption.IGNORE_CASE)

    /**
     * Extracts the song/search phrase from a compound sentence like
     * "youtube kholo aur gana play karo" or "youtube open karke arijit singh ka gana chalao".
     */
    internal fun songQueryFromCompoundCommand(raw: String): String {
        var text = raw.lowercase()
        val filler = listOf(
            "youtube", "यूट्यूब", "युट्यूब", "yt",
            "kholo", "khol", "khol kar", "kholke", "open", "karke", "karke", "karo", "kar do", "kar de",
            "chalu", "start", "launch", "aur", "or", "and", "phir", "fir", "then",
            "usme", "usmein", "us par", "uspe", "me", "mein", "pe", "par",
            "play", "chalao", "chala do", "chala", "baja do", "bajao", "baja", "bajaao", "lagao", "laga do",
            "gaana", "gana", "गाना", "सॉन्ग", "song", "songs", "video", "वीडियो", "music", "म्यूजिक",
            "koi", "kuch", "please", "zara", "jara", "hey", "ok", "kaya"
        ).sortedByDescending { it.length }
        filler.forEach { word ->
            text = text.replace(Regex("(?<![a-z0-9])" + Regex.escape(word) + "(?![a-z0-9])"), " ")
        }
        return text.replace(Regex("\\s+"), " ").trim().trim('-', ',', '.', '!', '?', '।')
    }

    fun hasPendingConfirmation(): Boolean {
        val p = pending ?: return false
        val age = System.currentTimeMillis() - p.at
        return age in 0..60_000
    }

    /** Sound-alike key so "रवि" matches "Ravi" (transliteration needs Android 10+). */
    private fun skeleton(text: String): List<String> {
        val latin = if (android.os.Build.VERSION.SDK_INT >= 29)
            android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(text) else text
        return latin.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.map {
            val w = it.replace('w', 'v')
            w.take(1) + w.drop(1).filterNot { c -> c in "aeiou" }
        }
    }

    private fun play(context: Context, query: String, preferYouTube: Boolean = false): String {
        val cleanQuery = query.trim().ifBlank { "hindi songs" }
        val playSearch = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(android.app.SearchManager.QUERY, cleanQuery)
            .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ytResults = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(cleanQuery)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (preferYouTube) {
            // Open YouTube search results in the app, then auto-tap the first video result.
            // This is more reliable than MEDIA_PLAY_FROM_SEARCH across YouTube versions.
            val opened = runCatching {
                context.startActivity(Intent(ytResults).setPackage("com.google.android.youtube"))
            }.isSuccess || runCatching {
                context.startActivity(Intent(playSearch).setPackage("com.google.android.youtube"))
            }.isSuccess || runCatching { context.startActivity(ytResults) }.isSuccess

            if (!opened) return "YouTube nahi khul paya."
            val hasA11y = KayAiAccessibilityService.instance != null
            if (hasA11y) {
                autoTapFirstYouTubeVideo(cleanQuery)
                return "YouTube par $cleanQuery search karke top result play kar rahi hoon."
            }
            // Best-effort fallback without accessibility.
            runCatching { context.startActivity(Intent(playSearch).setPackage("com.google.android.youtube")) }
            return "YouTube par $cleanQuery khol diya. Video auto-play ke liye Settings > Accessibility me KayAI ON karo."
        } else {
            // Prefer YouTube Music when the user just asks for a song/gaana.
            if (runCatching { context.startActivity(Intent(playSearch).setPackage("com.google.android.apps.youtube.music")) }.isSuccess) {
                return "$cleanQuery chala rahi hoon."
            }
            if (runCatching { context.startActivity(Intent(playSearch).setPackage("com.google.android.youtube")) }.isSuccess) {
                autoTapFirstYouTubeVideo(cleanQuery)
                return "YouTube par $cleanQuery play kar rahi hoon."
            }
        }

        val opened = runCatching {
            context.startActivity(Intent(ytResults).setPackage("com.google.android.youtube"))
        }.isSuccess || runCatching { context.startActivity(ytResults) }.isSuccess

        if (!opened) return "Gaana play nahi ho paya."
        val willAutoTap = KayAiAccessibilityService.instance != null
        if (willAutoTap) autoTapFirstYouTubeVideo(cleanQuery)
        return if (willAutoTap) "YouTube par $cleanQuery play kar rahi hoon."
        else "YouTube par $cleanQuery khol diya. Automatic video tap karne ke liye Accessibility ON kar do."
    }

    /**
     * Screen-aware YouTube completion loop:
     * 1. waits for the search results to render and reads the visible result list,
     * 2. taps the topmost result (or the next distinct row if the top tap did not start playback),
     * 3. verifies the player actually started (pause/seek controls visible) before finishing,
     * 4. falls back to typing/submitting the search if YouTube opened on Home instead of results.
     */
    private fun autoTapFirstYouTubeVideo(query: String) {
        val initialSvc = KayAiAccessibilityService.instance ?: return
        initialSvc.wakePointer()
        val handler = Handler(Looper.getMainLooper())
        var ticks = 0
        var resultIndex = 0
        var tapsAtThisResult = 0
        var searchPhase = 0 // 0 = waiting/playing results, 1 = opened search, 2 = typed query
        var searchAttempts = 0
        var cooldown = 0
        lateinit var attempt: Runnable
        attempt = Runnable {
            val service = KayAiAccessibilityService.instance ?: return@Runnable
            if (!service.isYouTubeForeground()) {
                if (++ticks < 34) handler.postDelayed(attempt, 700L)
                return@Runnable
            }
            if (service.isYouTubePlaying()) return@Runnable
            // Player page visible but paused/buffering: do not tap related-video rows.
            if (service.isYouTubePlayerVisible()) {
                service.tapYouTubePlayIfPaused()
                if (++ticks < 34) handler.postDelayed(attempt, 700L)
                return@Runnable
            }
            if (cooldown > 0) {
                cooldown--
                if (++ticks < 34) handler.postDelayed(attempt, 700L)
                return@Runnable
            }
            if (service.hasYouTubeResults()) {
                searchPhase = 0
                // First try node/parent click; if that did not open the player, force a real
                // touch gesture on the safe thumbnail/center area where the cursor glides.
                val forceGesture = tapsAtThisResult >= 1
                val clicked = service.clickYouTubeResult(resultIndex, forceGesture = forceGesture)
                if (clicked) {
                    tapsAtThisResult++
                    cooldown = 3
                    if (tapsAtThisResult >= 3) {
                        // Top card did not navigate (e.g. an inline preview/ad); try the next row.
                        tapsAtThisResult = 0
                        resultIndex++
                    }
                } else {
                    if (forceGesture) {
                        tapsAtThisResult = 0
                        resultIndex++
                    } else {
                        tapsAtThisResult++
                        cooldown = 1
                    }
                }
            } else if (ticks >= 4 && searchPhase == 0 && searchAttempts < 2) {
                // YouTube opened on Home/browse instead of results: perform the search visually.
                searchAttempts++
                if (service.openYouTubeSearch()) {
                    searchPhase = 1
                    ticks = 0
                }
            } else if (searchPhase == 1) {
                if (service.typeIntoYouTubeSearch(query)) {
                    searchPhase = 2
                    ticks = 0
                }
            } else if (searchPhase == 2) {
                if (service.submitYouTubeSearch()) {
                    searchPhase = 0
                    ticks = 0
                    resultIndex = 0
                    tapsAtThisResult = 0
                }
            }
            if (++ticks < 34) handler.postDelayed(attempt, 700L)
        }
        handler.postDelayed(attempt, 1_300L)
    }

    fun run(context: Context, text: String): String? {
        val input = text.trim()
            .replace(Regex("^(?:hey|ok|hi)\\s+kaya[,\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:हे|ओके|हाय)\\s*काया[,\\s]+"), "")
            .trim()
        val p = pending
        if (p != null) {
            when (PhoneConfirmationPolicy.classify(input, p.at, System.currentTimeMillis())) {
                PhoneConfirmationPolicy.Reply.CONFIRM -> {
                    pending = null
                    return p.run()
                }
                PhoneConfirmationPolicy.Reply.CANCEL -> {
                    pending = null
                    return "Theek hai, cancel kar diya."
                }
                PhoneConfirmationPolicy.Reply.EXPIRED -> pending = null
                PhoneConfirmationPolicy.Reply.OTHER -> {
                    // A new command must never inherit approval for an older message/call.
                    pending = null
                }
            }
        }
        when (input.lowercase().trim().trimEnd('.', '!', '?', '।')) {
            "call utha lo", "call uthao", "phone uthao", "कॉल उठाओ", "फोन उठाओ" -> return answer(context, true)
            "call kaat do", "call cut karo", "phone kaato", "कॉल काटो", "फोन काटो" -> return answer(context, false)
        }
        hindiWa.matchEntire(input)?.let { return ask(context, it.groupValues[1], it.groupValues[2], "WhatsApp", ::sendWhatsApp) }
        val trimmed = input.trim().trimEnd('.', '!', '?', '।')
        val lowerTrimmed = trimmed.lowercase()
        val hasYouTubeWord = listOf("youtube", "यूट्यूब", "युट्यूब").any { it in lowerTrimmed }
        // Support English "play X on youtube" too.
        Regex("^(?:play|search|chalao)\\s+(.+?)\\s+(?:on|in)\\s+(?:youtube|यूट्यूब)$", RegexOption.IGNORE_CASE)
            .matchEntire(trimmed)?.let { return play(context, it.groupValues[1], preferYouTube = true) }
        // Compound request: "YouTube kholo aur gana play karo" / "open youtube and play arijit singh".
        // Strip the open/play wrapper so only the song/search phrase remains instead of
        // searching YouTube for the literal command words.
        val hasOpenIntent = listOf("khol", "open", "chalu", "start", "launch", "खोल", "चालू").any { it in lowerTrimmed }
        playRe.matchEntire(trimmed)?.let { m ->
            val songWord = listOf("गाना", "सॉन्ग", "song", "gana", "gaana", "video", "वीडियो", "music", "म्यूजिक").any { it in lowerTrimmed }
            val playIntent = songWord || listOf("play", "chalao", "bajao", "baja do", "chala do", "baja", "बजाओ", "चलाओ", "प्ले").any { it in lowerTrimmed }
            if (playIntent) {
                val rawQuery = m.groupValues[1]
                val cleaned = if (hasYouTubeWord && hasOpenIntent) {
                    songQueryFromCompoundCommand(rawQuery)
                } else rawQuery.trim()
                return play(context, cleaned.ifBlank { "hindi songs" }, preferYouTube = hasYouTubeWord)
            }
        }
        callRe.firstNotNullOfOrNull { it.matchEntire(input) }?.let { return call(context, it.groupValues[1]) }
        smsRe.firstNotNullOfOrNull { it.matchEntire(input) }?.let { return ask(context, it.groupValues[1], it.groupValues[2], "SMS", ::sendSms) }
        waRe.firstNotNullOfOrNull { it.matchEntire(input) }?.let { return ask(context, it.groupValues[1], it.groupValues[2], "WhatsApp", ::sendWhatsApp) }
        mailRe.matchEntire(input)?.let { m ->
            return runCatching {
                context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${m.groupValues[1]}")).putExtra(Intent.EXTRA_TEXT, m.groupValues[2]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Email taiyaar hai, email app me Send dabaiye."
            }.getOrElse { "Email app nahi khul paya." }
        }
        return null
    }

    private fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun findNumber(context: Context, name: String): Pair<String, String>? {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return null
        if (name.count { it.isDigit() } >= 8) return name to name
        return runCatching {
            val wanted = skeleton(name)
            val exact = linkedMapOf<String, Pair<String, String>>()
            val close = linkedMapOf<String, Pair<String, String>>()
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val label = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    val key = number.filter(Char::isDigit).takeLast(10)
                    if (label.equals(name, true)) exact[key] = label to number
                    else if (label.contains(name, true) || (wanted.isNotEmpty() && skeleton(label).containsAll(wanted))) close[key] = label to number
                }
            }
            // Never guess between several people.
            exact.ifEmpty { close }.values.singleOrNull()
        }.getOrNull()
    }

    private fun call(context: Context, name: String): String {
        if (!has(context, Manifest.permission.READ_CONTACTS)) return "Contacts permission chahiye. Setup me allow karein."
        val (who, number) = findNumber(context, name) ?: return "$name contacts me nahi mila."
        // Keep the final call confirmation in the system dialer. Never place a call silently,
        // even when CALL_PHONE permission happens to be granted.
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "$who ka number dialer mein taiyaar hai. Call karne ke liye dialer mein green call button khud dabaiye."
        }.getOrElse { "Dialer nahi khul paya." }
    }

    internal fun ask(context: Context, name: String, message: String, via: String, send: (Context, String, String) -> String): String {
        val (who, number) = findNumber(context, name) ?: return "$name naam ka ek pakka contact nahi mila, poora naam boliye."
        val prompt = "$who ko $via par bhejun: \"$message\"? Bhejne ke liye \"haan\" boliye."
        pending = Pending(prompt, System.currentTimeMillis()) { send(context, number, message) }
        return prompt
    }

    private fun sendSms(context: Context, number: String, message: String): String {
        if (!has(context, Manifest.permission.SEND_SMS)) return "SMS permission chahiye. Setup me allow karein."
        return runCatching {
            val sms = context.getSystemService(SmsManager::class.java)
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(message), null, null)
            "SMS bhej diya."
        }.getOrElse { "SMS nahi gaya." }
    }

    internal fun sendWhatsApp(context: Context, number: String, message: String): String {
        var digits = number.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        val uri = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(message))
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!opened) return "WhatsApp nahi khul paya."
        if (KayAiAccessibilityService.instance == null) return "WhatsApp khul gaya, Send dabaiye. Khud bhejne ke liye Accessibility on karein."
        val handler = Handler(Looper.getMainLooper())
        var tries = 0
        lateinit var attempt: Runnable
        attempt = Runnable {
            val service = KayAiAccessibilityService.instance
            // Never send through a generic "Send" button after the user leaves
            // WhatsApp; another app must not receive this delayed action.
            if (service?.currentPackageName != "com.whatsapp") return@Runnable
            if (service?.clickByText("Send") == true || service?.clickByText("भेजें") == true) return@Runnable
            if (++tries < 8) handler.postDelayed(attempt, 800)
        }
        handler.postDelayed(attempt, 2500)
        return "WhatsApp message bhej rahi hoon."
    }

    @Suppress("DEPRECATION")
    private fun answer(context: Context, accept: Boolean): String {
        if (!has(context, Manifest.permission.ANSWER_PHONE_CALLS)) return "Call sambhalne ki permission chahiye. Setup me allow karein."
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        return runCatching {
            if (accept) { telecom.acceptRingingCall(); "Call utha liya." } else { @Suppress("DEPRECATION") telecom.endCall(); "Call kaat diya." }
        }.getOrElse { "Abhi koi call nahi aa rahi." }
    }
}
