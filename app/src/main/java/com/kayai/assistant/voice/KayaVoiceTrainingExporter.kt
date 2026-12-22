package com.kayai.assistant.voice

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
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

    /** Opens the exported folder in the device Files app when a file manager supports folder URIs. */
    fun openFolder(context: Context): Boolean {
        val target = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download/KayaAI/VoiceTraining"
        )
        val downloads = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download"
        )
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(target, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW).setDataAndType(downloads, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://downloads/my_downloads"),
                "vnd.android.document/directory"
            )
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching { context.startActivity(intent) }.isSuccess
            if (opened) return true
        }
        return false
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
