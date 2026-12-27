package com.kayai.assistant.agent

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Pure URL boundary for the in-app browser; never accepts file/content/javascript URLs. */
object KayaBrowserUrlPolicy {
    private val SCHEME_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    fun resolve(input: String): String? {
        val value = input.trim()
        if (value.isEmpty()) return null
        // Reject explicit non-web schemes instead of treating them as search text.
        val schemeMatch = SCHEME_PREFIX.find(value)
        if (schemeMatch != null && !value.startsWith("https://", ignoreCase = true) &&
            !value.startsWith("http://", ignoreCase = true)
        ) return null
        val target = when {
            value.startsWith("https://", ignoreCase = true) ||
                value.startsWith("http://", ignoreCase = true) -> value
            value.contains('.') && !value.any(Char::isWhitespace) -> "https://$value"
            else -> "https://www.google.com/search?q=" +
                URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        }
        return runCatching { URI(target) }.getOrNull()?.takeIf { uri ->
            uri.scheme?.lowercase() in setOf("http", "https") &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null
        }?.toASCIIString()
    }
}
