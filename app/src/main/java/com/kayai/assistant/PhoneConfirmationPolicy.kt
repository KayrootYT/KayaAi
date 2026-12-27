package com.kayai.assistant

/** Pure reply classifier for one-time, short-lived phone-action confirmations. */
internal object PhoneConfirmationPolicy {
    enum class Reply { CONFIRM, CANCEL, OTHER, EXPIRED }

    private val confirmations = setOf(
        "haan", "ha", "haa", "yes", "yup", "sure", "bhejo", "bhej do", "bhej de",
        "kar do", "kardo", "theek hai", "thik hai", "ok", "okay", "bilkul",
        "हाँ", "हां", "हा", "बिल्कुल", "ठीक है", "भेजो", "भेज दो", "भेज दे", "कर दो"
    )
    private val cancellations = setOf(
        "nahi", "na", "no", "nope", "cancel", "ruko", "mat bhejo", "rehne do",
        "नहीं", "ना", "मत भेजो", "रुको", "कैंसल", "रहने दो"
    )

    fun classify(input: String, createdAtMs: Long, nowMs: Long, timeoutMs: Long = 60_000L): Reply {
        if (nowMs < createdAtMs || nowMs - createdAtMs > timeoutMs) return Reply.EXPIRED
        val normalized = input.lowercase().trim().trimEnd('.', '!', '?', '।')
        return when (normalized) {
            in confirmations -> Reply.CONFIRM
            in cancellations -> Reply.CANCEL
            else -> Reply.OTHER
        }
    }
}
