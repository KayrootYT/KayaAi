package com.kayai.assistant.data

import android.content.Context
import com.kayai.assistant.security.SecureSecretStore
import org.json.JSONArray
import org.json.JSONObject

data class StoredMessage(val id: Long, val text: String, val fromUser: Boolean, val createdAt: Long)

/** A single bounded chat window (ChatGPT-style thread). */
data class ChatThread(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messages: List<StoredMessage>,
    val parentThreadId: String? = null,
    val referenceSummary: String = "",
)

/**
 * Encrypted, cached, windowed chat history (Android Keystore-backed).
 *
 * - Keeps every window bounded to [MAX_MESSAGES_PER_WINDOW] messages so Chat UI stays fast.
 * - When a window hits its limit, a new window is created automatically carrying a compact
 *   reference summary of the old window ([referenceSummary] + [parentThreadId]).
 * - Existing [load], [append], and [clear] methods operate on the active window so Voice,
 *   Overlay, and agent callers keep working seamlessly.
 */
class ChatStore(context: Context) {
    private val appContext = context.applicationContext
    private val secrets = SecureSecretStore(appContext)

    fun load(): List<StoredMessage> = synchronized(cacheLock) {
        activeThreadLocked().messages
    }

    fun threads(): List<ChatThread> = synchronized(cacheLock) {
        ensureLoadedLocked().sortedByDescending { it.updatedAt }
    }

    fun activeThread(): ChatThread = synchronized(cacheLock) {
        activeThreadLocked()
    }

    fun threadById(id: String): ChatThread? = synchronized(cacheLock) {
        ensureLoadedLocked().firstOrNull { it.id == id }
    }

    fun isActiveWindowFull(): Boolean = synchronized(cacheLock) {
        activeThreadLocked().messages.size >= MAX_MESSAGES_PER_WINDOW
    }

    /** Compact reference context from the previous window, if the active window continued from one. */
    fun activeReferenceContext(): String = synchronized(cacheLock) {
        val active = activeThreadLocked()
        if (active.referenceSummary.isBlank()) return ""
        val parentTitle = active.parentThreadId
            ?.let { pid -> ensureLoadedLocked().firstOrNull { it.id == pid }?.title }
            ?.takeIf { it.isNotBlank() }
        buildString {
            appendLine("[PREVIOUS CHAT WINDOW REFERENCE${if (parentTitle != null) " — continued from '$parentTitle'" else ""}]")
            appendLine(active.referenceSummary.take(700))
            append("Use this reference naturally if the user continues the earlier topic; newer messages take priority.")
        }.trim()
    }

    /**
     * If the active window has reached [MAX_MESSAGES_PER_WINDOW], archives it and opens a new
     * window with a compact reference summary. Returns the newly created thread, or null if not full.
     */
    fun rolloverIfFull(): ChatThread? = synchronized(cacheLock) {
        val active = activeThreadLocked()
        if (active.messages.size < MAX_MESSAGES_PER_WINDOW) return null
        val ref = buildReferenceSummary(active)
        return createThreadLocked(parentThreadId = active.id, referenceSummary = ref)
    }

    /** Starts a fresh chat window. Optionally carries a reference summary from [referenceFromThreadId]. */
    fun startNewThread(
        referenceFromThreadId: String? = null,
        referenceSummary: String = "",
    ): ChatThread = synchronized(cacheLock) {
        val list = ensureLoadedLocked()
        val ref = if (referenceSummary.isNotBlank()) {
            referenceSummary.take(700)
        } else {
            referenceFromThreadId
                ?.let { id -> list.firstOrNull { it.id == id } }
                ?.takeIf { it.messages.isNotEmpty() }
                ?.let { buildReferenceSummary(it) }
                .orEmpty()
        }
        createThreadLocked(parentThreadId = referenceFromThreadId, referenceSummary = ref)
    }

    fun selectThread(threadId: String): ChatThread = synchronized(cacheLock) {
        val list = ensureLoadedLocked()
        val found = list.firstOrNull { it.id == threadId } ?: return activeThreadLocked()
        cachedActiveId = found.id
        persistLocked(list, found.id)
        found
    }

    fun deleteThread(threadId: String): ChatThread = synchronized(cacheLock) {
        val current = ensureLoadedLocked().filterNot { it.id == threadId }.toMutableList()
        if (current.isEmpty()) {
            val fresh = newEmptyThread()
            cachedThreads = listOf(fresh)
            cachedActiveId = fresh.id
            persistLocked(cachedThreads!!, fresh.id)
            return fresh
        }
        val nextActive = if (cachedActiveId == threadId) {
            current.maxByOrNull { it.updatedAt }!!.id
        } else {
            cachedActiveId ?: current.maxByOrNull { it.updatedAt }!!.id
        }
        cachedThreads = current
        cachedActiveId = nextActive
        persistLocked(current, nextActive)
        current.first { it.id == nextActive }
    }

    fun append(message: StoredMessage) = synchronized(cacheLock) {
        if (!KayaChatHistoryState.isEnabled(appContext)) return
        var list = ensureLoadedLocked().toMutableList()
        var active = activeThreadLocked()
        // Auto-rollover cleanly when a new user turn arrives on a full window.
        if (message.fromUser && active.messages.size >= MAX_MESSAGES_PER_WINDOW) {
            val ref = buildReferenceSummary(active)
            active = createThreadLocked(parentThreadId = active.id, referenceSummary = ref)
            list = ensureLoadedLocked().toMutableList()
        }
        val idx = list.indexOfFirst { it.id == active.id }
        val updatedMessages = (active.messages + message).takeLast(MAX_MESSAGES_PER_WINDOW + 1)
        val updatedTitle = if (active.title == DEFAULT_TITLE && message.fromUser && message.text.isNotBlank()) {
            deriveTitle(message.text)
        } else {
            active.title
        }
        val updated = active.copy(
            title = updatedTitle,
            updatedAt = maxOf(active.updatedAt, message.createdAt),
            messages = updatedMessages,
        )
        if (idx >= 0) list[idx] = updated else list.add(0, updated)
        val trimmed = list.sortedByDescending { it.updatedAt }.take(MAX_THREADS)
        cachedThreads = trimmed
        cachedActiveId = updated.id
        persistLocked(trimmed, updated.id)
    }

    /** Clears messages in the active window only (keeps older chat history intact). */
    fun clear() = synchronized(cacheLock) {
        val list = ensureLoadedLocked().toMutableList()
        val active = activeThreadLocked()
        val idx = list.indexOfFirst { it.id == active.id }
        val reset = active.copy(
            title = DEFAULT_TITLE,
            updatedAt = System.currentTimeMillis(),
            messages = emptyList(),
            parentThreadId = null,
            referenceSummary = "",
        )
        if (idx >= 0) list[idx] = reset else list.add(0, reset)
        cachedThreads = list
        cachedActiveId = reset.id
        persistLocked(list, reset.id)
    }

    fun clearAllThreads(): ChatThread = synchronized(cacheLock) {
        val fresh = newEmptyThread()
        cachedThreads = listOf(fresh)
        cachedActiveId = fresh.id
        secrets.remove(KEY_MESSAGES)
        persistLocked(cachedThreads!!, fresh.id)
        fresh
    }

    private fun createThreadLocked(parentThreadId: String?, referenceSummary: String): ChatThread {
        val current = ensureLoadedLocked()
            .filterNot { it.messages.isEmpty() && it.referenceSummary.isBlank() }
            .toMutableList()
        val created = newEmptyThread(parentThreadId = parentThreadId, referenceSummary = referenceSummary)
        current.add(0, created)
        val trimmed = current.sortedByDescending { it.updatedAt }.take(MAX_THREADS)
        cachedThreads = trimmed
        cachedActiveId = created.id
        persistLocked(trimmed, created.id)
        return created
    }

    private fun newEmptyThread(parentThreadId: String? = null, referenceSummary: String = ""): ChatThread {
        val now = System.currentTimeMillis()
        val id = "w-$now-${(Math.random() * 9000 + 1000).toInt()}"
        return ChatThread(
            id = id,
            title = DEFAULT_TITLE,
            createdAt = now,
            updatedAt = now,
            messages = emptyList(),
            parentThreadId = parentThreadId,
            referenceSummary = referenceSummary.take(700),
        )
    }

    private fun activeThreadLocked(): ChatThread {
        val list = ensureLoadedLocked()
        val active = cachedActiveId?.let { id -> list.firstOrNull { it.id == id } }
            ?: list.maxByOrNull { it.updatedAt }
        if (active != null) {
            cachedActiveId = active.id
            return active
        }
        val fresh = newEmptyThread()
        cachedThreads = listOf(fresh)
        cachedActiveId = fresh.id
        persistLocked(cachedThreads!!, fresh.id)
        return fresh
    }

    private fun ensureLoadedLocked(): List<ChatThread> {
        cachedThreads?.let { return it }
        val raw = secrets.get(KEY_THREADS)
        if (!raw.isNullOrBlank()) {
            val parsed = parseThreads(raw)
            if (parsed.isNotEmpty()) {
                val activeId = secrets.get(KEY_ACTIVE_THREAD)?.takeIf { id -> parsed.any { it.id == id } }
                    ?: parsed.maxByOrNull { it.updatedAt }!!.id
                cachedThreads = parsed
                cachedActiveId = activeId
                return parsed
            }
        }
        // Migrate legacy single-list chat history into clean 30-message linked windows.
        val legacyRaw = secrets.get(KEY_MESSAGES)
        val legacyMessages = if (!legacyRaw.isNullOrBlank()) parseMessages(legacyRaw) else emptyList()
        val migrated = if (legacyMessages.isEmpty()) {
            listOf(newEmptyThread())
        } else {
            val chunks = legacyMessages.chunked(MAX_MESSAGES_PER_WINDOW)
            val result = mutableListOf<ChatThread>()
            var prev: ChatThread? = null
            chunks.forEachIndexed { idx, chunk ->
                val first = chunk.first()
                val last = chunk.last()
                val title = chunk.firstOrNull { it.fromUser }?.let { deriveTitle(it.text) } ?: "Chat ${idx + 1}"
                val thread = ChatThread(
                    id = "w-${first.createdAt}-$idx",
                    title = title,
                    createdAt = first.createdAt,
                    updatedAt = last.createdAt,
                    messages = chunk,
                    parentThreadId = prev?.id,
                    referenceSummary = prev?.let { buildReferenceSummary(it) }.orEmpty(),
                )
                result += thread
                prev = thread
            }
            result.sortedByDescending { it.updatedAt }.take(MAX_THREADS)
        }
        val activeId = migrated.first().id
        cachedThreads = migrated
        cachedActiveId = activeId
        persistLocked(migrated, activeId)
        return migrated
    }

    private fun persistLocked(threads: List<ChatThread>, activeId: String) {
        val array = JSONArray()
        threads.forEach { t ->
            val msgArray = JSONArray()
            t.messages.forEach { m ->
                msgArray.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("text", m.text)
                        .put("user", m.fromUser)
                        .put("at", m.createdAt)
                )
            }
            val obj = JSONObject()
                .put("id", t.id)
                .put("title", t.title)
                .put("createdAt", t.createdAt)
                .put("updatedAt", t.updatedAt)
                .put("messages", msgArray)
                .put("ref", t.referenceSummary)
            if (t.parentThreadId != null) obj.put("parentId", t.parentThreadId)
            array.put(obj)
        }
        secrets.put(KEY_THREADS, array.toString())
        secrets.put(KEY_ACTIVE_THREAD, activeId)
    }

    private fun parseThreads(raw: String): List<ChatThread> {
        val array = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val messages = obj.optJSONArray("messages")?.let { parseMessages(it) }.orEmpty()
                add(
                    ChatThread(
                        id = id,
                        title = obj.optString("title").ifBlank { DEFAULT_TITLE },
                        createdAt = obj.optLong("createdAt"),
                        updatedAt = obj.optLong("updatedAt"),
                        messages = messages,
                        parentThreadId = obj.optString("parentId").takeIf { it.isNotBlank() },
                        referenceSummary = obj.optString("ref"),
                    )
                )
            }
        }
    }

    private fun parseMessages(raw: String): List<StoredMessage> {
        val array = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        return parseMessages(array)
    }

    private fun parseMessages(array: JSONArray): List<StoredMessage> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val text = item.optString("text")
            if (text.isNotBlank()) add(
                StoredMessage(item.optLong("id"), text, item.optBoolean("user"), item.optLong("at"))
            )
        }
    }

    private fun deriveTitle(firstUserMessage: String): String {
        val clean = firstUserMessage.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= 42) clean else clean.take(40).trimEnd() + "…"
    }

    private fun buildReferenceSummary(thread: ChatThread): String {
        val recent = thread.messages.takeLast(6)
        return buildString {
            appendLine("Previous topic: ${thread.title}")
            recent.forEach { msg ->
                val who = if (msg.fromUser) "User" else "Kaya"
                val snippet = msg.text.replace(Regex("\\s+"), " ").trim().take(90)
                appendLine("$who: $snippet")
            }
        }.trim().take(680)
    }

    companion object {
        const val MAX_MESSAGES_PER_WINDOW = 30
        private const val MAX_THREADS = 40
        private const val DEFAULT_TITLE = "New Chat"
        private const val KEY_MESSAGES = "chat.history.v1"
        private const val KEY_THREADS = "chat.threads.v1"
        private const val KEY_ACTIVE_THREAD = "chat.active_thread.v1"

        private val cacheLock = Any()
        @Volatile private var cachedThreads: List<ChatThread>? = null
        @Volatile private var cachedActiveId: String? = null
    }
}

class MemoryStore(context: Context) {
    private val secrets = SecureSecretStore(context.applicationContext)

    @Synchronized
    fun all(): List<String> {
        val array = runCatching { JSONArray(secrets.get(KEY_MEMORIES) ?: "[]") }.getOrElse { JSONArray() }
        return buildList {
            for (i in 0 until array.length()) {
                array.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    @Synchronized
    fun add(value: String) {
        val clean = value.trim().take(500)
        require(clean.isNotBlank()) { "Memory cannot be empty" }
        require(com.kayai.assistant.core.KayaMemoryPolicy.isSafe(clean)) {
            "Sensitive content (OTP/password/card/screen dump) is not stored in memory."
        }
        val items = (all().filterNot { it.equals(clean, true) } + clean).takeLast(200)
        val array = JSONArray()
        items.forEach { item -> array.put(item) }
        secrets.put(KEY_MEMORIES, array.toString())
    }

    @Synchronized
    fun remove(value: String) {
        val array = JSONArray()
        all().filterNot { it == value }.forEach { item -> array.put(item) }
        secrets.put(KEY_MEMORIES, array.toString())
    }

    @Synchronized
    fun clear() = secrets.remove(KEY_MEMORIES)

    companion object {
        private const val KEY_MEMORIES = "memory.notes.v1"
    }
}
