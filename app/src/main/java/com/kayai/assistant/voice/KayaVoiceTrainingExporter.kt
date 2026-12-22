package com.kayai.assistant.voice

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream

/**
 * Publishes user-inspectable training artifacts in Download/KayaAI/VoiceTraining.
 * No network upload or model download is performed.
 */
object KayaVoiceTrainingExporter {
    const val VISIBLE_FOLDER = "Download/KayaAI/VoiceTraining"

    fun export(context: Context, store: LocalVoiceLearningStore): List<String> {
        check(Build.VERSION.SDK_INT >= 29) {
            "Automatic folder export requires Android 10 or newer. Use the ZIP export picker on this Android version."
        }
        val created = mutableListOf<android.net.Uri>()
        try {
            write(context, "kaya_voice_training_dataset.zip", "application/zip", created) { output ->
                store.exportDataset(output)
            }
            write(context, "kaya_voice_lexicon.json", "application/json", created) { output ->
                store.exportLexicon(output)
            }
            return listOf(
                "$VISIBLE_FOLDER/kaya_voice_training_dataset.zip",
                "$VISIBLE_FOLDER/kaya_voice_lexicon.json"
            )
        } catch (failure: Throwable) {
            created.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
            throw failure
        }
    }

    private fun write(
        context: Context,
        name: String,
        mime: String,
        created: MutableList<android.net.Uri>,
        writer: (OutputStream) -> Unit
    ) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KayaAI/VoiceTraining")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create $name in the public Downloads folder.")
        created += uri
        val output = context.contentResolver.openOutputStream(uri, "w")
            ?: error("Could not open $name for writing.")
        output.use(writer)
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(context.contentResolver.update(uri, published, null, null) > 0) {
            "Could not publish $name to the Downloads folder."
        }
    }
}
