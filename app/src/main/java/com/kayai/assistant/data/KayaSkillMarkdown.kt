package com.kayai.assistant.data

import java.util.Locale

data class KayaParsedSkill(
    val name: String,
    val description: String,
    val instructions: String,
)

enum class SkillConflictChoice { REPLACE, KEEP_BOTH, CANCEL }

/** Pure SKILL.md parser: optional YAML frontmatter + Markdown instruction body. */
object KayaSkillMarkdown {
    const val MAX_FILE_BYTES = 100 * 1024
    private const val MAX_NAME = 80
    private const val MAX_DESCRIPTION = 240

    sealed class Result {
        data class Success(val skill: KayaParsedSkill) : Result()
        data class Failure(val message: String) : Result()
    }

    fun parse(fileName: String, text: String, byteSize: Int = text.toByteArray(Charsets.UTF_8).size): Result {
        val displayName = fileName.trim().ifBlank { "skill.md" }
        if (!displayName.endsWith(".md", ignoreCase = true)) {
            return Result.Failure("Sirf .md / SKILL.md files import ho sakti hain.")
        }
        if (byteSize > MAX_FILE_BYTES) {
            return Result.Failure("File 100 KB se badi hai (max 100 KB).")
        }
        if (byteSize == 0 || text.isBlank()) {
            return Result.Failure("File khali hai.")
        }
        val normalized = text.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val lines = normalized.split('\n')
        val fallbackName = displayName.substringBeforeLast('.').trim()
            .ifBlank { "Untitled skill" }
            .take(MAX_NAME)

        var frontName = ""
        var frontDescription = ""
        var body: String
        if (lines.firstOrNull()?.trim() == "---") {
            val closing = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
                ?: return Result.Failure("YAML frontmatter galat hai: closing --- nahi mila.")
            for (line in lines.subList(1, closing)) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val separator = trimmed.indexOf(':')
                if (separator <= 0) continue
                val key = trimmed.substring(0, separator).trim().lowercase(Locale.ROOT)
                val value = unquote(trimmed.substring(separator + 1).trim())
                when (key) {
                    "name" -> frontName = value
                    "description" -> frontDescription = value
                }
            }
            body = lines.drop(closing + 1).joinToString("\n").trim()
        } else {
            body = normalized.trim()
        }
        if (body.isBlank()) return Result.Failure("Skill ki instructions khali hain.")
        val name = frontName.trim().take(MAX_NAME).ifBlank { fallbackName }
        val description = frontDescription.trim().take(MAX_DESCRIPTION).ifBlank {
            body.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty().take(MAX_DESCRIPTION)
        }
        return Result.Success(KayaParsedSkill(name = name, description = description, instructions = body))
    }

    private fun unquote(value: String): String {
        if (value.length >= 2) {
            val first = value.first()
            val last = value.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length - 1)
            }
        }
        return value
    }
}

/** Chooses at most one enabled skill: explicit "skill <name>" or best description/name match. */
object KayaSkillMatcher {
    private val stopwords = setOf(
        "skill", "karo", "kar", "karna", "kardo", "kar", "do", "de", "di", "dena", "ko", "ki", "ka",
        "ke", "se", "me", "mein", "par", "pe", "aur", "or", "and", "the", "a", "an", "to", "for",
        "with", "my", "meri", "mere", "mujhe", "please", "plz", "kya", "kaise", "hai", "ho", "is",
        "it", "this", "that", "use", "using", "run", "chalao", "batao", "bata", "dedo", "hai", "he",
        "help", "madad", "kuch", "koi", "bhi", "na", "nahi", "mat", "abhi", "zara", "ek", "ye", "yeh",
    )

    fun tokens(value: String): Set<String> = Regex("[\\p{L}\\p{N}]{2,}")
        .findAll(value.lowercase(Locale.ROOT))
        .map { it.value }
        .filterNot { it in stopwords }
        .toSet()

    fun match(skills: List<KayaSkillEntity>, request: String): KayaSkillEntity? {
        val enabled = skills.filter { it.enabled }
        if (enabled.isEmpty()) return null
        val clean = request.trim()
        if (clean.isBlank()) return null

        val explicit = Regex("(?:^|[\\s,;])skill\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(clean)?.groupValues?.getOrNull(1)?.trim()
            ?.trimEnd('.', '!', '?', '।', ',')
        if (!explicit.isNullOrBlank()) {
            val wanted = explicit.lowercase(Locale.ROOT)
            val exact = enabled.firstOrNull { it.name.trim().lowercase(Locale.ROOT) == wanted }
            if (exact != null) return exact
            // Allow "skill morning brief please" / minor trailing words after the skill name.
            val prefixed = enabled.filter { wanted.startsWith(it.name.trim().lowercase(Locale.ROOT)) }
                .maxByOrNull { it.name.length }
            if (prefixed != null) return prefixed
            // If the user typed a wrong exact name, fall through to description matching only
            // when no skill name prefix matched.
        }

        val requestTokens = tokens(clean)
        if (requestTokens.isEmpty()) return null
        var best: KayaSkillEntity? = null
        var bestScore = 0.0
        for (skill in enabled) {
            val score = score(skill, clean, requestTokens)
            if (score > bestScore) {
                bestScore = score
                best = skill
            }
        }
        return if (bestScore >= 1.0) best else null
    }

    private fun score(skill: KayaSkillEntity, request: String, requestTokens: Set<String>): Double {
        val lowerRequest = request.lowercase(Locale.ROOT)
        val namePhrase = skill.name.trim().lowercase(Locale.ROOT)
        if (namePhrase.length >= 3 && lowerRequest.contains(namePhrase)) return 100.0

        val nameTokens = tokens(skill.name)
        val descTokens = tokens(skill.description)
        val allTokens = nameTokens + descTokens
        if (allTokens.isEmpty()) return 0.0
        val overlap = requestTokens.count { it in allTokens }
        if (overlap == 0) return 0.0
        val nameOverlap = requestTokens.count { it in nameTokens }
        val descOverlap = requestTokens.count { it in descTokens }
        val coverage = overlap.toDouble() / allTokens.size
        val requestCoverage = overlap.toDouble() / requestTokens.size

        if (nameTokens.isNotEmpty() && nameTokens.all { it in requestTokens }) {
            return 50.0 + overlap
        }
        if (overlap >= 2 && (coverage >= 0.34 || requestCoverage >= 0.5)) {
            return 10.0 + overlap * 2.0 + coverage * 5.0
        }
        if (nameOverlap >= 1 && descOverlap >= 1 && allTokens.size <= 6) {
            return 10.0 + overlap * 2.0 + coverage * 5.0
        }
        if (overlap >= 1 && allTokens.size <= 2 && coverage >= 0.5) {
            return 10.0 + overlap * 2.0
        }
        return 0.0
    }
}

/** Extra confirmation gate for installed skills that may call/message/email/delete. */
object KayaSkillSafety {
    private val riskyWords = listOf(
        "call", "phone", "dial", "sms", "message", "messages", "whatsapp", "email", "mail",
        "gmail", "delete", "remove", "trash", "erase", "send", "forward", "upload", "share",
        "pay", "payment", "order", "book", "purchase",
        "कॉल", "फोन", "मैसेज", "संदेश", "ईमेल", "डिलीट", "हटाओ", "मिटाओ", "भेजो", "भेज", "कॉल",
        "bhejo", "bhej", "bhejna", "hatao", "mitao", "delete karo",
    )
    private val nonExecuting = setOf("TODO", "REMEMBER", "FORGET", "LEARN_SKILL")

    fun skillIsRisky(skill: KayaSkillEntity): Boolean {
        val text = "${skill.name}\n${skill.description}\n${skill.instructions}".lowercase(Locale.ROOT)
        return riskyWords.any { word ->
            val pattern = "(^|[^\\p{L}\\p{N}])" + Regex.escape(word.lowercase(Locale.ROOT)) + "([^\\p{L}\\p{N}]|$)"
            Regex(pattern).containsMatchIn(text)
        }
    }

    fun actionsNeedConfirmation(skill: KayaSkillEntity?, actionTypes: List<String>): Boolean {
        if (skill == null || !skill.enabled) return false
        if (!skillIsRisky(skill)) return false
        return actionTypes.any { it !in nonExecuting }
    }
}
