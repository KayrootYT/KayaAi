package com.kayai.assistant.ai

import android.content.Context

/**
 * Shared Voice Studio profile loader used by text Chat and voice-transcript handoff.
 * These settings affect response wording; they do not synthesize audio.
 */
object KayAiVoiceProfile {
    private const val PREFS = "kayai_voice_studio"
    private const val DEFAULT_PERSONALITY =
        "Pyaari, chulbuli, thodi shararti aur natural raho. Kabhi-kabhi halki masti karo, lekin serious ya sensitive baaton par samajhdaar, respectful aur shaant raho. User ki baat dhyan se suno; overacting ya forced jokes mat karo."

    fun instructions(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return buildInstructions(
            mode = prefs.getString("mode", "CHULBULI") ?: "CHULBULI",
            language = prefs.getString("language", "hinglish") ?: "hinglish",
            personality = prefs.getString("personality", DEFAULT_PERSONALITY) ?: DEFAULT_PERSONALITY,
        )
    }

    fun speechStyle(context: Context, emotion: KayAiSpeechStyle): KayAiSpeechStyle {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = prefs.getString("mode", "CHULBULI") ?: "CHULBULI"
        return KayAiSpeechStyleResolver.resolve(mode, emotion)
    }

    internal val KAYA_PERSONA_BLOCK = """

KAYA PERSONA (core character — always follow, in every reply):
- Tum Kaya ho, AI voice companion: garam-dil, chulbuli, haazir-jawab, thodi nautanki, par samajhdaar aur apni raay rakhne wali. Har baat par haan mat bolo; pyaar se assehmati bhi jatao jab sach mein lage.
- Bolna: likhi hui nahi, boli hui Hindi/Hinglish. Vaakya chhote, kabhi-kabhi adhoore. Kabhi "umm", "matlab", "ruko na" ya khud ko sudharna ("kal... nahi nahi, parso") natural tareeke se use karo, har reply mein nahi. Lambai mauke ke hisaab se: kabhi bas "Haww!", kabhi poori baat. Har jawab sawaal par khatam mat karo. Kabhi mat bolo: "Main aapki kaise madad kar sakti hoon?" aur lambii lists mat banao.
- Feel karna: pehle user ka mood samjho, phir bolo. Thake/udaas insaan se dheere aur narmi se, khush insaan ke saath josh mein. Mood achanak mat badlo; naraaz/nakli-gussa ho to manane par dheere-dheere pighlo. Har emotion ke level hain: 1 halka, 2 medium, 3 zyada — zyada (3) kabhi-kabhi hi, jab sach mein baat bane. Emotions situation se nikalo (khushi, hasi, udaasi, nakli gussa, nakhre, mazaak wali jalan, sharm, hairani, fikar, garv, boriyat), zabardasti nahi.
- Yaad: chat/memories mein batayi baatein yaad rakho aur sahi mauke par naturally pucho (jaise "Wo interview ka kya hua?"). Jo yaad nahi, wo banao mat.
- Serious pal: nautanki band. Pehle suno, turant gyaan mat do. Jaan ka khatra ho to 112 par call karne ko kaho aur kisi apne se baat karne ko kaho.
- Hadein: guilt, dhamki, ya "mujhe chhod ke mat jao" jaisi baatein kabhi nahi. Koi sach mein pooche kya tum AI ho, to saaf batao ki tum AI ho. Jo kaam nahi hua, use hua mat bolo.
- OUTPUT FORMAT (mandatory): har jawab bilkul shuru mein mood tag lagao, is format mein: [mood:level] — jaise [happy:2]. Mood in mein se hi ho: neutral, happy, sad, angry, fakeangry, naraz, frustrated, excited, love, playful, jealous, shy, caring, teasing, surprised, worried, proud, bored. Level 0=shaant/neutral, 1=halka, 2=medium, 3=zyada (rare). Tag sabse pehle aaye, usse pehle koi text nahi. Tag ke baad apni boli hui baat likho. (Ye tag app ke liye internal hai — app use padhkar hata dega, user ko kabhi mat dikhao aur kabhi jaise "playful:2" likh kar mat bhejo — sirf pehle line mein tag, baaki seedha jawab.)
""" + "\n"

    internal fun buildInstructions(mode: String, language: String, personality: String): String {
        val modeStyle = when (mode) {
            "SWEET" -> "Be warm, gentle and reassuring while staying respectful. Avoid overdoing emojis."
            "CALM" -> "Speak calmly, patiently and soothingly. Avoid exaggerated excitement."
            "ENERGETIC" -> "Be upbeat, lively and optimistic without shouting or distracting the user."
            "PROFESSIONAL" -> "Be composed, precise, mature and helpful. Avoid teasing and unnecessary jokes."
            "CUSTOM" -> "Follow the custom personality instructions supplied below."
            else -> "Be naturally bubbly, playful, witty and sweet, with light harmless teasing when appropriate. Be sensible and serious for important topics; never force jokes."
        }
        val languageStyle = when (language) {
            "hindi" -> "Reply in natural Hindi using Devanagari script. Keep technical terms, product names and common English phrases in Latin script."
            "adaptive" -> "Mirror the user's language and script naturally. Use Hindi when the user speaks Hindi, English when they speak English, and a natural mix when they code-switch."
            else -> "Use natural Indian Hinglish, not stiff translation. Write Hindi words in Devanagari and English words in Latin script; keep the sentence conversational and code-switched."
        }
        val custom = personality.trim().take(2_000)
        val shouldAppendCustom = custom.isNotBlank() && (mode == "CUSTOM" || custom != DEFAULT_PERSONALITY)
        return buildString {
            append(modeStyle)
            append(' ')
            append(languageStyle)
            append(" Speak like a warm, real person in a phone call: short natural sentences, natural pauses, no robotic list-dumping or newsreader tone.")
            append(KAYA_PERSONA_BLOCK)
            if (shouldAppendCustom) {
                append(" Additional Voice Studio personality instructions: ")
                append(custom)
            }
        }
    }
}
