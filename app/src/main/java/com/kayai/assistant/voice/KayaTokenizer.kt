package com.kayai.assistant.voice

import org.json.JSONArray
import org.json.JSONObject

/**
 * Character-level tokenizer supporting Devanagari (Hindi / देसी हिंदी / खड़ी बोली),
 * Roman Hinglish / English, numerals, and basic punctuation.
 * Index 0 is always reserved for CTC <blank>.
 */
class KayaTokenizer(val tokens: List<String> = defaultVocabulary()) {
    private val tokenToId: Map<String, Int> = tokens.withIndex().associate { (i, t) -> t to i }
    val blankId: Int = 0
    val spaceId: Int = tokenToId[" "] ?: 1
    val vocabSize: Int get() = tokens.size

    fun encode(text: String): IntArray {
        val clean = text.trim().replace(Regex("\\s+"), " ").lowercase()
        val ids = ArrayList<Int>(clean.length)
        for (ch in clean) {
            val id = tokenToId[ch.toString()]
            if (id != null && id != blankId) {
                ids.add(id)
            }
        }
        return ids.toIntArray()
    }

    /** Standard CTC greedy collapse: merge consecutive duplicates and strip <blank>. */
    fun decodeCtc(frameIds: IntArray): String {
        val sb = StringBuilder()
        var prev = -1
        for (id in frameIds) {
            if (id != prev && id != blankId && id in tokens.indices) {
                sb.append(tokens[id])
            }
            prev = id
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("tokens", JSONArray(tokens))
    }

    companion object {
        fun fromJson(json: JSONObject): KayaTokenizer {
            val arr = json.getJSONArray("tokens")
            val list = List(arr.length()) { i -> arr.getString(i) }
            return KayaTokenizer(list)
        }

        fun defaultVocabulary(): List<String> {
            val list = mutableListOf("<blank>", " ")
            // Latin lowercase + digits + punctuation
            for (c in 'a'..'z') list.add(c.toString())
            for (c in '0'..'9') list.add(c.toString())
            listOf(".", ",", "?", "!", "'", "-", "।").forEach { list.add(it) }
            // Devanagari block (vowels, consonants, matras, anusvara, chandrabindu, visarga, halant, nukta)
            for (cp in 0x0901..0x094F) list.add(cp.toChar().toString())
            for (cp in 0x0958..0x0963) list.add(cp.toChar().toString())
            for (cp in 0x0966..0x096F) list.add(cp.toChar().toString()) // Devanagari digits
            return list.distinct()
        }
    }
}
