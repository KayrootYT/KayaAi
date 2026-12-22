package com.kayai.assistant.data

import android.content.Context
import com.kayai.assistant.security.SecureSecretStore
import org.json.JSONArray
import org.json.JSONObject

data class StoredMessage(val id: Long, val text: String, val fromUser: Boolean, val createdAt: Long)

/** Chat and memory content is encrypted at rest with the device-bound Android Keystore key. */
class ChatStore(context: Context) {
    private val secrets = SecureSecretStore(context.applicationContext)

    @Synchronized
    fun load(): List<StoredMessage> {
        val array = runCatching { JSONArray(secrets.get(KEY_MESSAGES) ?: "[]") }.getOrElse { JSONArray() }
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = item.optString("text")
                if (text.isNotBlank()) add(
                    StoredMessage(item.optLong("id"), text, item.optBoolean("user"), item.optLong("at"))
                )
            }
        }
    }

    @Synchronized
    fun append(message: StoredMessage) {
        val current = (load().takeLast(MAX_MESSAGES) + message).takeLast(MAX_MESSAGES)
        val array = JSONArray()
        current.forEach { item ->
            array.put(JSONObject().put("id", item.id).put("text", item.text)
                .put("user", item.fromUser).put("at", item.createdAt))
        }
        secrets.put(KEY_MESSAGES, array.toString())
    }

    @Synchronized
    fun clear() = secrets.remove(KEY_MESSAGES)

    companion object {
        private const val KEY_MESSAGES = "chat.history.v1"
        private const val MAX_MESSAGES = 300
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
