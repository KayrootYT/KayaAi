package com.kayai.assistant.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

sealed class KayaSkillFileLoad {
    data class Success(val fileName: String, val text: String, val byteSize: Int) : KayaSkillFileLoad()
    data class Error(val fileName: String, val message: String) : KayaSkillFileLoad()
}

/** Reads user-picked SKILL.md documents with a hard 100 KB cap before decoding. */
object KayaSkillImporter {
    fun load(context: Context, uri: Uri): KayaSkillFileLoad {
        val fileName = displayName(context, uri)
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > KayaSkillMarkdown.MAX_FILE_BYTES + 1) return KayaSkillFileLoad.Error(
                        fileName,
                        "File 100 KB se badi hai (max 100 KB).",
                    )
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (error: Throwable) {
            return KayaSkillFileLoad.Error(fileName, "File read nahi ho payi: ${error.message ?: "unknown error"}")
        } ?: return KayaSkillFileLoad.Error(fileName, "File open nahi ho payi.")

        if (bytes.size > KayaSkillMarkdown.MAX_FILE_BYTES) {
            return KayaSkillFileLoad.Error(fileName, "File 100 KB se badi hai (max 100 KB).")
        }
        return KayaSkillFileLoad.Success(fileName, bytes.toString(Charsets.UTF_8), bytes.size)
    }

    private fun displayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "skill.md"
    }
}
