package com.kayai.assistant.voice

import java.util.Locale

/**
 * Plausibility check for decoded speech text.
 *
 * A poorly/reset-trained CTC model can emit character soup (random Devanagari/Latin
 * characters, endless unbroken strings, repeated fragments). Before this check, that
 * soup was shown to the user as if it were a real translation. [isPlausible] accepts
 * only text that structurally looks like spoken Hindi/English/Hinglish:
 *  - normal word lengths with real spaces,
 *  - healthy vowel/matras ratio,
 *  - diverse character bigrams (not one fragment repeated),
 *  - a reasonable share of words from the model's training lexicon or everyday words.
 * Pure Kotlin (JVM-testable), no Android APIs.
 */
object KayaTextSanity {
    /** Everyday Hindi/Hinglish/English words; a decoded sentence made of these is real speech. */
    val COMMON_WORDS: Set<String> = setOf(
        // Hinglish/Hindi (Roman)
        "namaste", "kaise", "ho", "kaisa", "kaisi", "kya", "hai", "hain", "mein", "main", "mujhe", "tum", "tumhe",
        "aap", "aapko", "ka", "ki", "ke", "ko", "aur", "ya", "nahi", "nahin", "mat", "kab", "kabhi", "aaj", "kal",
        "abhi", "phir", "bhi", "bahut", "bohat", "bohot", "acha", "achha", "theek", "bilkul", "kuch", "kuchh",
        "sab", "sabhi", "log", "baat", "baatein", "bolo", "batao", "suno", "dekho", "karo", "karna", "hota", "hoti",
        "hoga", "haye", "arre", "arey", "wah", "waah", "haan", "han", "na", "to", "par", "se", "ne", "liye",
        "iska", "iska", "uska", "usko", "isko", "yeh", "woh", "ye", "wo", "mere", "mera", "meri", "tumhara",
        "tumhari", "apna", "apni", "khud", "saath", "bina", "bina", "pehle", "baad", "andar", "upar", "neeche",
        "idhar", "udhar", "kahan", "kidhar", "kyun", "kyunki", "kyon", "kaun", "kaunsa", "kitna", "kitne",
        "kaisa", "kaisi", "wala", "wali", "wale", "gaya", "gayi", "gaye", "aaya", "aayi", "aaye", "raha", "rahi",
        "rahe", "tha", "thi", "the", "unka", "unko", "apne", "zara", "thoda", "thodi", "zyada", "kam", "ab",
        "tab", "jab", "agar", "magar", "lekin", "parantu", "isliye", "vaisa", "jaisa", "taisa", "aisa", "aisi",
        "ek", "do", "teen", "chaar", "paanch", "chhah", "saat", "aath", "nau", "das", "pehla", "dusra",
        "subah", "shaam", "raat", "din", "samay", "waqt", "saal", "mahina", "hafta", "aajkal",
        "kaya", "kaia", "namaskar", "dhanyavaad", "shukriya", "alvida", "phir milte", "kripya", "maaf",
        "sorry", "please", "thank", "thanks", "hello", "hi", "hey", "ok", "okay", "yes", "no",
        // English everyday
        "the", "is", "are", "was", "were", "what", "when", "where", "who", "why", "how", "you", "your", "yours",
        "me", "my", "mine", "we", "our", "they", "them", "he", "she", "his", "her", "it", "its", "this", "that",
        "these", "those", "and", "or", "but", "if", "then", "else", "because", "so", "very", "much", "many",
        "today", "tomorrow", "yesterday", "now", "later", "always", "never", "sometimes", "often",
        "good", "bad", "happy", "sad", "tired", "hungry", "thirsty", "sick", "fine", "great", "nice", "bad",
        "tell", "say", "speak", "listen", "hear", "see", "look", "come", "go", "going", "wants", "want", "need",
        "needs", "like", "love", "know", "think", "feel", "feels", "help", "please", "thank", "thanks",
        "morning", "evening", "afternoon", "night", "day", "time", "name", "friend", "family", "home", "house",
        "water", "food", "eat", "sleep", "work", "study", "school", "music", "song",
        // Devanagari everyday words
        "नमस्ते", "कैसे", "हो", "क्या", "है", "हैं", "में", "मैं", "मुझे", "तुम", "आप", "का", "की", "के", "को",
        "और", "या", "नहीं", "मत", "कब", "आज", "कल", "अभी", "फिर", "भी", "बहुत", "अच्छा", "ठीक", "बिल्कुल",
        "कुछ", "सब", "लोग", "बात", "बोलो", "बताओ", "सुनो", "देखो", "करो", "करना", "होता", "हाँ", "ना", "तो",
        "पर", "से", "ने", "लिए", "इसका", "उसका", "उसको", "इसको", "यह", "वह", "ये", "वो", "मेरे", "मेरा", "मेरी",
        "तुम्हारा", "अपना", "अपनी", "साथ", "बिना", "पहले", "बाद", "अंदर", "ऊपर", "नीचे", "कहाँ", "क्यों", "कौन",
        "कितना", "वाला", "वाली", "गया", "गयी", "आया", "आयी", "रहा", "रही", "था", "थी", "थे", "थोड़ा", "ज़्यादा",
        "कम", "अब", "तब", "जब", "अगर", "लेकिन", "इसलिए", "जैसा", "ऐसा", "एक", "दो", "तीन", "चार", "पाँच",
        "छह", "सात", "आठ", "नौ", "दस", "सुबह", "शाम", "रात", "दिन", "समय", "काया", "धन्यवाद", "कृपया", "माफ़",
    )

    fun isPlausible(text: String, lexiconWords: Set<String> = emptySet()): Boolean {
        val clean = text.trim()
        if (clean.length < 2) return false
        if (clean.contains('\uFFFD')) return false

        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return false

        var letterCount = 0
        var vowelCount = 0
        var maxWordLen = 0
        for (word in words) {
            if (word.length > maxWordLen) maxWordLen = word.length
            for (ch in word) {
                val code = ch.code
                val isDevanagariMark = code in 0x0901..0x094F
                if (ch.isLetter() || isDevanagariMark) {
                    letterCount++
                    val lower = ch.lowercaseChar()
                    val isLatinVowel = lower in "aeiou"
                    val isDevaVowel = code in 0x0905..0x0914 || code in 0x093E..0x094C || code in 0x0902..0x0903
                    if (isLatinVowel || isDevaVowel) vowelCount++
                }
            }
        }
        if (letterCount < 2) return false
        if (maxWordLen > 18) return false
        val avgWordLen = letterCount.toFloat() / words.size
        if (words.size >= 2 && avgWordLen > 11f) return false
        if (clean.length >= 30 && words.size < 2) return false

        // Bigram diversity on letters only (repeated-fragment soup scores low).
        val lettersOnly = clean.lowercase(Locale.ROOT).filter { it.isLetter() || it.code in 0x0901..0x094F }
        var bigramDiversity = 1f
        if (lettersOnly.length >= 10) {
            val total = lettersOnly.length - 1
            val distinct = HashSet<String>(total)
            for (i in 0 until total) distinct.add(lettersOnly.substring(i, i + 2))
            bigramDiversity = distinct.size.toFloat() / total
        }

        // Hard veto: one fragment repeated forever (decode loop) is never real speech.
        if (lettersOnly.length >= 15 && bigramDiversity < 0.20f) return false

        val knownWords = COMMON_WORDS + lexiconWords.map { it.lowercase(Locale.ROOT) }
        val normalizedWords = words.map { w ->
            w.lowercase(Locale.ROOT).trim('.', ',', '?', '!', '।', '\'', '"', '(', ')')
        }.filter { it.isNotBlank() }
        val knownHits = normalizedWords.count { it in knownWords }
        val knownRatio = if (normalizedWords.isEmpty()) 0f else knownHits.toFloat() / normalizedWords.size
        val vowelRatio = vowelCount.toFloat() / letterCount

        var score = 0
        if (words.size >= 2 && avgWordLen <= 8f) score += 2
        if (bigramDiversity >= 0.50f) score += 2
        if (vowelRatio in 0.18f..0.60f) score += 1
        if (knownRatio >= 0.30f) score += 2
        if (maxWordLen <= 12) score += 1
        return score >= 4
    }

    /** For a short phrase, allow the model's own training lexicon to rescue it. */
    fun isPlausibleShort(text: String, lexiconWords: Set<String>): Boolean =
        isPlausible(text, lexiconWords) ||
            lexiconWords.isNotEmpty() && text.trim().lowercase(Locale.ROOT) in lexiconWords.map { it.lowercase(Locale.ROOT) }
}
