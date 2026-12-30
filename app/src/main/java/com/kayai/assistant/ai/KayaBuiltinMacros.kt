package com.kayai.assistant.ai

import java.util.Locale

/**
 * One deterministic step in a built-in macro.
 * `args` values may contain `{param}` placeholders.
 */
data class MacroStep(
    val tool: String,
    val args: Map<String, String> = emptyMap(),
    val optional: Boolean = false,
    val why: String = ""
)

data class BuiltinMacro(
    val name: String,
    val intent: String,
    val params: List<String>,
    val steps: List<MacroStep>
)

data class MacroMatch(
    val macro: BuiltinMacro,
    val params: Map<String, String>
)

/**
 * Built-in screen macros (ported from Maya's bundled macros).
 * Rules kept from the original config:
 * - Prefer label taps (tap_text) over coordinates.
 * - Use wait_for_screen_text for variable-duration work instead of fixed waits.
 * - Mark optional reset/cleanup steps so a clean screen never fails the macro.
 */
object KayaBuiltinMacros {
    const val VERSION = 3

    private fun tap(text: String, optional: Boolean = false, why: String = "") =
        MacroStep("tap_text", mapOf("text" to text), optional, why)

    private fun wait(seconds: Int) = MacroStep("wait", mapOf("seconds" to seconds.toString()))

    private fun waitText(text: String, mode: String, timeoutSeconds: Int) =
        MacroStep(
            "wait_for_screen_text",
            mapOf("text" to text, "mode" to mode, "timeout_seconds" to timeoutSeconds.toString())
        )

    private fun type(text: String) = MacroStep("type_text", mapOf("text" to text))

    private fun open(name: String) = MacroStep("open_app_by_name", mapOf("name" to name))

    private val goBack = MacroStep("go_back")
    private val readScreen = MacroStep("read_screen_text")

    val all: List<BuiltinMacro> = listOf(
        BuiltinMacro(
            name = "chatgpt image",
            intent = "ChatGPT app me image generate karo aur gallery me save karo",
            params = listOf("image prompt"),
            steps = listOf(
                open("ChatGPT"),
                wait(4),
                tap(
                    "New chat",
                    optional = true,
                    why = "ChatGPT purani chat par khul sakta hai; 'New chat' sirf tab dabao jab screen par ho."
                ),
                wait(5),
                type("Create an image: {image_prompt}"),
                tap("Send Message"),
                wait(6),
                waitText("Creating image", "disappear", 300),
                wait(3),
                tap("Share"),
                wait(2),
                tap("Download"),
                wait(3),
                goBack
            )
        ),
        BuiltinMacro(
            name = "gemini image",
            intent = "Gemini app me Images tool se image banao aur gallery me save karo",
            params = listOf("image prompt"),
            steps = listOf(
                open("Gemini"),
                wait(4),
                tap("New chat", optional = true),
                wait(3),
                tap("Add attachments"),
                wait(2),
                tap("Images"),
                wait(3),
                type("{image_prompt}"),
                tap("Send"),
                waitText("Generated image", "appear", 300),
                wait(2),
                tap(
                    "Generated image 1",
                    why = "Lightbox kholta hai jahan 'Save' button ek hi hota hai."
                ),
                wait(3),
                tap("Save"),
                wait(3),
                goBack
            )
        ),
        BuiltinMacro(
            name = "gemini video",
            intent = "Gemini app me Videos tool se video banao aur save karo",
            params = listOf("video prompt"),
            steps = listOf(
                open("Gemini"),
                wait(4),
                tap("New chat", optional = true),
                wait(3),
                tap("Add attachments"),
                wait(2),
                tap("Videos"),
                wait(3),
                type("{video_prompt}"),
                tap("Send"),
                waitText("Your video is ready", "appear", 600),
                wait(2),
                tap("More options"),
                wait(2),
                tap("Save video"),
                wait(4)
            )
        ),
        BuiltinMacro(
            name = "chatgpt se poochho",
            intent = "ChatGPT app me sawaal poochho aur jawab padhke sunao",
            params = listOf("sawaal"),
            steps = listOf(
                open("ChatGPT"),
                wait(4),
                tap("New chat", optional = true),
                wait(5),
                type("{sawaal}"),
                tap("Send Message"),
                wait(15),
                readScreen
            )
        ),
        BuiltinMacro(
            name = "gemini se poochho",
            intent = "Gemini app me sawaal poochho aur jawab padhke sunao",
            params = listOf("sawaal"),
            steps = listOf(
                open("Gemini"),
                wait(4),
                tap("New chat", optional = true),
                wait(3),
                type("{sawaal}"),
                tap("Send"),
                wait(15),
                readScreen
            )
        )
    )

    fun byName(name: String): BuiltinMacro? {
        val wanted = name.trim().lowercase(Locale.ROOT)
        return all.firstOrNull { it.name.lowercase(Locale.ROOT) == wanted }
    }

    fun summaryForPrompt(): String = all.joinToString("; ") { macro ->
        "${macro.name} (param: ${macro.params.joinToString(", ")})"
    }

    fun render(template: String, params: Map<String, String>): String {
        var out = template
        params.forEach { (key, value) ->
            out = out.replace("{$key}", value)
            out = out.replace("{${key.replace(' ', '_')}}", value)
        }
        return out
    }

    /**
     * Matches a natural-language request (Hinglish/Hindi/English) or an explicit
     * `macro <name> | <param>` command. Returns null when the request is not a confident
     * built-in macro match so the AI agent handles it instead.
     */
    fun match(request: String): MacroMatch? {
        val raw = request.trim()
        if (raw.isBlank()) return null
        matchExplicit(raw)?.let { return it }
        val q = raw.lowercase(Locale.ROOT)
        val chatgpt = hasWord(q, "chatgpt", "chat gpt", "gpt")
        val gemini = hasWord(q, "gemini", "जेमिनी")
        if (chatgpt == gemini) return null

        val image = hasWord(
            q, "image", "images", "photo", "photos", "picture", "pictures",
            "tasveer", "तस्वीर", "फोटो", "इमेज"
        )
        val video = hasWord(q, "video", "videos", "वीडियो")
        val create = hasWord(
            q, "banao", "bana", "banaao", "banado", "banade", "generate", "create",
            "make", "draw", "render", "chahiye", "बनाओ", "बनाएं", "बना"
        )
        val ask = hasWord(
            q, "poochho", "poocho", "puchho", "pucho", "pooch", "puch", "puche",
            "ask", "question", "sawaal", "sawal", "पूछो", "पूछ", "सवाल"
        )

        if (chatgpt) {
            if (image && create) {
                val macro = byName("chatgpt image") ?: return null
                val prompt = extractPrompt(raw, media = "image") ?: return null
                return MacroMatch(macro, mapOf("image prompt" to prompt))
            }
            if (ask) {
                val macro = byName("chatgpt se poochho") ?: return null
                val question = extractQuestion(raw) ?: return null
                return MacroMatch(macro, mapOf("sawaal" to question))
            }
            return null
        }

        // Gemini has image, video and question macros.
        if (video && create) {
            val macro = byName("gemini video") ?: return null
            val prompt = extractPrompt(raw, media = "video") ?: return null
            return MacroMatch(macro, mapOf("video prompt" to prompt))
        }
        if (image && create) {
            val macro = byName("gemini image") ?: return null
            val prompt = extractPrompt(raw, media = "image") ?: return null
            return MacroMatch(macro, mapOf("image prompt" to prompt))
        }
        if (ask) {
            val macro = byName("gemini se poochho") ?: return null
            val question = extractQuestion(raw) ?: return null
            return MacroMatch(macro, mapOf("sawaal" to question))
        }
        return null
    }

    private fun matchExplicit(raw: String): MacroMatch? {
        val prefix = Regex("^(?:run\\s+|chalao\\s+|chala\\s+)?macro\\s+", RegexOption.IGNORE_CASE)
            .find(raw) ?: return null
        val rest = raw.substring(prefix.range.last + 1).trim()
        if (rest.isBlank()) return null
        val macro = all.sortedByDescending { it.name.length }.firstOrNull { candidate ->
            rest.startsWith(candidate.name, ignoreCase = true) &&
                (rest.length == candidate.name.length || !rest[candidate.name.length].isLetterOrDigit())
        } ?: return null
        val param = rest.substring(macro.name.length).trim()
            .trimStart(':', '|', '-', '=')
            .trim()
            .trim('"', '\'', '“', '”')
            .trim()
        val paramName = macro.params.firstOrNull() ?: return MacroMatch(macro, emptyMap())
        if (param.isBlank()) return null
        return MacroMatch(macro, mapOf(paramName to param))
    }

    private fun hasWord(q: String, vararg words: String): Boolean = words.any { word ->
        if (word.any { it.code > 127 }) q.contains(word)
        else Regex("(?<![a-z0-9])${Regex.escape(word)}(?![a-z0-9])").containsMatchIn(q)
    }

    private val appPrefix = Regex(
        "^(?:(?:hey|ok|okay|kaya|please|kripya|zara)\\s+)*(?:chat\\s*gpt|chatgpt|gemini)\\s*(?:app\\s*)?(?:me|mein|par|pe|se|ka|ki|ke)?\\s*",
        RegexOption.IGNORE_CASE
    )

    private fun extractPrompt(raw: String, media: String): String? {
        val text = raw.trim()
        val mediaWords = if (media == "video") {
            "(?:video|वीडियो)"
        } else {
            "(?:image|photo|picture|tasveer|तस्वीर|फोटो|इमेज)"
        }
        // 1) Explicit "prompt: ..." / "prompt=..."
        Regex("(?i)\\bprompt\\s*[:=]\\s*(.+)$").find(text)?.groupValues?.getOrNull(1)?.let { candidate ->
            cleanPrompt(candidate)?.let { return it }
        }
        // 2) Colon form: "Gemini me video banao: a cat dancing"
        if (":" in text) {
            cleanPrompt(text.substringAfter(":"))?.let { return it }
        }
        // 3) Quoted prompt
        Regex("[\"“']([^\"”']{2,200})[\"”']").find(text)?.groupValues?.getOrNull(1)?.let { candidate ->
            cleanPrompt(candidate)?.let { return it }
        }
        // 4) "image of X" / "photo of X" / "video of X"
        Regex("(?i)\\b$mediaWords\\s+(?:of|ka|ki|for)\\s+(.+)$").find(text)?.groupValues?.getOrNull(1)
            ?.let { candidate -> cleanPrompt(candidate)?.let { return it } }
        // 5) Hinglish "X ki image ..." / "X ka video ..."
        Regex("(?i)^(.+?)\\s+(?:ki|ka|ke)\\s+$mediaWords\\b.*$").find(text)?.groupValues?.getOrNull(1)
            ?.let { candidate -> cleanPrompt(candidate)?.let { return it } }
        // 6) "X image banao" / "X video generate karo" (no ki/ka)
        Regex(
            "(?i)^(.+?)\\s+$mediaWords\\s+(?:banao|bana\\s*(?:do|de|kar(?:o|do|de|na)?)?|banaao|generate\\s*(?:kar(?:o|do|de|na)?)?|create\\s*(?:kar(?:o|do|de|na)?)?|make|draw|render|बनाओ|बनाएं|बना)\\b.*$"
        ).find(text)?.groupValues?.getOrNull(1)?.let { candidate -> cleanPrompt(candidate)?.let { return it } }
        return null
    }

    private fun cleanPrompt(candidate: String): String? {
        var s = candidate.trim().trim('"', '\'', '“', '”', '`', '.', ',', '!', '?', '।', ';', ':')
        repeat(2) { s = s.replace(appPrefix, "").trim() }
        s = s.replace(Regex("^(?:(?:please|kripya|zara|kaya|hey|ok|okay)\\s+)+", RegexOption.IGNORE_CASE), "").trim()
        s = s.replace(
            Regex("(?i)^(?:image|images|video|videos)\\s+(?:tool|option|feature)\\s+(?:se|me|mein|par|pe)(?:\\s+|$)"),
            ""
        ).trim()
        s = s.replace(Regex("^(?:ek)\\s+", RegexOption.IGNORE_CASE), "").trim()
        // Only strip trailing clauses that are clearly commands, never mid-prompt words like "and".
        s = s.replace(
            Regex(
                "[\\s,]+(?:aur|and|then|phir|uske\\s+baad)\\s+(?:use\\s+|ise\\s+|isko\\s+)?(?:gallery|save|download|share|bhej|bhejo|photo\\s+save|फोटो|गैलरी)\\b.*$",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()
        s = s.replace(Regex("(?i)\\s+(?:gallery|गैलरी)\\b.*$"), "").trim()
        s = s.replace(
            Regex(
                "[\\s,]+(?:banao|bana\\s*(?:do|de|kar(?:o|do|de|na)?)?|banaao|generate\\s*(?:kar(?:o|do|de|na)?)?|create\\s*(?:kar(?:o|do|de|na)?)?|save\\s*(?:kar(?:o|do|de|na)?)?|download\\s*(?:kar(?:o|do|de|na)?)?)\\b.*$",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()
        s = s.replace(
            Regex("(?i)\\s+(?:ki|ka|ke)\\s+(?:image|photo|picture|video|tasveer|इमेज|फोटो|तस्वीर|वीडियो)\\b.*$"),
            ""
        ).trim()
        s = s.replace(Regex("^(?:(?:ki|ka|ke|of)\\s+)+", RegexOption.IGNORE_CASE), "").trim()
        // Trailing app mention: "dog in space in ChatGPT" / "cat Gemini me"
        s = s.replace(
            Regex("(?i)[\\s,]+(?:(?:in|on|using|via|through|me|mein|par|pe)\\s+)?(?:chat\\s*gpt|chatgpt|gpt|gemini)(?:\\s+app)?\\s*$"),
            ""
        ).trim()
        s = s.trim('"', '\'', '“', '”', '`', '.', ',', '!', '?', '।', ';', ':')
        if (s.isBlank() || s.length > 160) return null
        if (isBareCommand(s)) return null
        return s
    }

    private val stopWords = setOf(
        "image", "images", "photo", "photos", "picture", "pictures", "video", "videos",
        "tasveer", "chahiye", "generate", "create", "make", "draw", "render",
        "banao", "bana", "banaao", "banado", "banade", "karo", "kar", "kardo", "karna",
        "do", "de", "dijiye", "aur", "and", "then", "phir", "gallery", "me", "mein",
        "par", "pe", "se", "save", "download", "share", "chatgpt", "chat", "gpt",
        "gemini", "app", "please", "kripya", "zara", "ki", "ka", "ke", "of", "ek",
        "a", "an", "it", "isko", "ise", "usko", "bhej", "bhejo", "upload", "में", "और",
        "करो", "बनाओ", "बनाएं", "बना", "इमेज", "फोटो", "तस्वीर", "वीडियो", "गैलरी"
    )

    private fun isBareCommand(s: String): Boolean {
        val tokens = Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase(Locale.ROOT)).map { it.value }.toList()
        if (tokens.isEmpty()) return true
        return tokens.all { it in stopWords }
    }

    private val questionTail = Regex(
        "\\s+(?:aur|and|then|phir)\\s+(?:jawab|answer|jawaab)?\\s*(?:padh(?:ke|kar)?\\s*)?(?:batao|bata\\s*do|bata\\s*de|sunao|suna\\s*do|bhejo|tell\\s+me|read\\s+it).*$",
        RegexOption.IGNORE_CASE
    )

    private fun extractQuestion(raw: String): String? {
        val trimmed = raw.trim().replace(questionTail, "").trim()
        // 1) Colon form: "ChatGPT se poochho: bharat ki rajdhani kya hai"
        if (":" in trimmed) {
            cleanQuestion(trimmed.substringAfter(":"))?.let { return it }
        }
        // 2) Quoted question
        Regex("[\"“']([^\"”']{2,300})[\"”']").find(trimmed)?.groupValues?.getOrNull(1)?.let { candidate ->
            cleanQuestion(candidate)?.let { return it }
        }
        // 3) Question after the ask verb: "ChatGPT se poochho bharat ki rajdhani kya hai"
        Regex("(?i)\\b(?:poochho|poocho|puchho|pucho|pooch|puch|puche|ask|question|sawaal|sawal)\\s*[:\\-]?\\s+(.+)$")
            .find(trimmed)?.groupValues?.getOrNull(1)?.let { candidate ->
                cleanQuestion(candidate)?.let { return it }
            }
        // 4) Question before the ask verb: "ChatGPT se bharat ki rajdhani kya hai poochho"
        Regex("(?i)^(.+?)\\s+(?:poochho|poocho|puchho|pucho|pooch|puch|puche|ask|question|sawaal|sawal)\\s*$")
            .find(trimmed)?.groupValues?.getOrNull(1)?.let { candidate ->
                cleanQuestion(candidate)?.let { return it }
            }
        return null
    }

    private fun cleanQuestion(candidate: String): String? {
        var s = candidate.trim().trim('"', '\'', '“', '”', '`', '.', ',', '!', '?', '।', ';', ':')
        repeat(2) { s = s.replace(appPrefix, "").trim() }
        s = s.replace(
            Regex("^(?:(?:please|kripya|zara|kaya|hey|ok|okay|se|me|mein|that|whether)\\s+)+", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        s = s.replace(Regex("^(?:ki)\\s+", RegexOption.IGNORE_CASE), "").trim()
        s = s.replace(questionTail, "").trim()
        s = s.trim('"', '\'', '“', '”', '`', '.', ',', '!', '?', '।', ';', ':')
        if (s.isBlank() || s.length > 300) return null
        val bare = setOf(
            "poochho", "poocho", "puchho", "pucho", "pooch", "puch", "ask", "question",
            "sawaal", "sawal", "chatgpt", "gemini", "app", "se", "me", "mein", "kya",
            "ki", "ka", "ke", "hai", "hain"
        )
        val tokens = Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase(Locale.ROOT)).map { it.value }.toList()
        if (tokens.isEmpty() || tokens.all { it in bare }) return null
        return s
    }
}
