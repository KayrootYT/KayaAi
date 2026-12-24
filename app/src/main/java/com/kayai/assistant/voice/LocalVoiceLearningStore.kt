package com.kayai.assistant.voice

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Private, opt-in voice-learning workspace.
 *
 * Opt-in local dataset workspace for KayAI's own Hindi/Hinglish/English STT model.
 * Each imported audio sample is paired with a user-supplied ground-truth transcript.
 * This prepares supervised training data; it does not itself train or update model weights.
 */
class LocalVoiceLearningStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "kayai_voice_learning")
    private val samples = File(root, "samples")
    private val prefs = app.getSharedPreferences("kayai_voice_learning", Context.MODE_PRIVATE)

    data class Sample(
        val name: String,
        val sizeBytes: Long,
        val addedAt: Long,
        val transcript: String = "",
        val speakerId: String = "",
        val language: String = "hinglish",
        val mediaType: String = "audio"
    )

    init {
        check(samples.exists() || samples.mkdirs()) { "Could not create the private voice-learning folder." }
    }

    fun isAutoLearningEnabled(): Boolean = prefs.getBoolean(KEY_AUTO, false)

    fun setAutoLearningEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    @Synchronized
    fun recordApprovedTranscript(text: String) {
        if (!isAutoLearningEnabled()) return
        val clean = text.trim().replace(Regex("\\s+"), " ").take(1_000)
        if (clean.isBlank()) return
        val current = runCatching { JSONArray(prefs.getString(KEY_TRANSCRIPTS, "[]")) }.getOrElse { JSONArray() }
        current.put(JSONObject().put("text", clean).put("at", System.currentTimeMillis()))
        while (current.length() > MAX_TRANSCRIPTS) current.remove(0)
        prefs.edit().putString(KEY_TRANSCRIPTS, current.toString()).apply()
    }

    fun learnedTranscriptCount(): Int =
        runCatching { JSONArray(prefs.getString(KEY_TRANSCRIPTS, "[]")).length() }.getOrDefault(0)

    fun speakingStyleHints(): String {
        val data = runCatching { JSONArray(prefs.getString(KEY_TRANSCRIPTS, "[]")) }.getOrElse { JSONArray() }
        if (data.length() == 0) return ""
        val examples = buildList {
            for (i in maxOf(0, data.length() - 12) until data.length()) {
                data.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        if (examples.isEmpty()) return ""
        val devanagari = examples.sumOf { s -> s.count { it.code in 0x0900..0x097F } }
        val latin = examples.sumOf { s -> s.count { it in 'A'..'Z' || it in 'a'..'z' } }
        val languageHint = when {
            devanagari > latin * 2 -> "The user usually speaks Hindi; respond naturally in Hindi."
            latin > devanagari * 2 -> "The user usually speaks in Latin-script English/Hinglish; mirror that naturally."
            else -> "The user naturally code-switches Hindi and English; mirror their Hindi-English mix."
        }
        return "$languageHint Learn conversational rhythm and wording preferences from these user-provided examples, " +
            "but do not quote them or imitate sensitive/private content: " +
            examples.joinToString(" | ").take(1_600)
    }

    @Synchronized
    fun importSample(uri: Uri, transcript: String, speakerId: String = "", language: String = "hinglish"): Sample {
        val cleanSpeakerId = KayaDatasetPolicy.sanitizeSpeaker(speakerId)
            ?: throw IllegalArgumentException("Speaker ID zaroori hai.")
        KayaDatasetPolicy.validateLanguage(language)?.let { throw IllegalArgumentException(it) }
        val cleanLanguage = language.trim().lowercase()
        val cleanTranscript = KayaDatasetPolicy.sanitizeTranscript(transcript)
        if (cleanTranscript.isNotBlank()) {
            KayaDatasetPolicy.validateTranscript(cleanTranscript)?.let { throw IllegalArgumentException(it) }
        }
        val resolver = app.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: "voice-sample"
        val mimeExtension = when (mime.substringBefore(';').trim()) {
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/webm" -> "webm"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/quicktime" -> "mov"
            else -> mime.substringAfter('/').substringBefore(';').substringAfter('+').trim()
                .takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
        }
        val extension = displayName.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
            ?: mimeExtension ?: when {
                mime.startsWith("audio/") -> "audio"
                mime.startsWith("video/") -> "video"
                else -> "bin"
            }
        val allowedExtensions = setOf(
            "wav", "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "amr", "wma",
            "mp4", "mkv", "webm", "3gp", "3gpp", "mov", "m4v", "avi"
        )
        require(mime.startsWith("audio/") || mime.startsWith("video/") || extension in allowedExtensions) {
            "Choose an audio or video file."
        }
        val target = File(samples, "${UUID.randomUUID()}.$extension")
        try {
            val input = resolver.openInputStream(uri) ?: error("Could not open the selected file.")
            input.use { source ->
                target.outputStream().buffered().use { sink ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_SAMPLE_BYTES) { "Each training sample must be 250 MB or smaller." }
                        sink.write(buffer, 0, count)
                    }
                }
            }
            require(target.length() > 0L) { "The selected file is empty." }
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
        val validated = try {
            validateAudioFile(target, fromDecodedWav = false)
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
        val sample = Sample(target.name, target.length(), target.lastModified(), cleanTranscript)
        val manifest = readSamplesManifest()
        manifest.put(
            JSONObject()
                .put("name", sample.name)
                .put("transcript", cleanTranscript)
                .put("speakerId", cleanSpeakerId)
                .put("language", cleanLanguage)
                .put("mediaType", if (mime.startsWith("video/")) "video" else "audio")
                .put("mimeType", mime)
                .put("addedAt", sample.addedAt)
                .put("audioSha256", validated.first)
                .put("durationMs", validated.second.durationMs)
                .put("rms", validated.second.rms)
                .put("speechRatio", validated.second.speechRatio)
        )
        prefs.edit().putString(KEY_SAMPLES, manifest.toString()).apply()
        return sample
    }

    @Synchronized
    fun importRecordedWav(source: File, transcript: String, speakerId: String = "", language: String = "hinglish"): Sample {
        val cleanSpeakerId = KayaDatasetPolicy.sanitizeSpeaker(speakerId)
            ?: throw IllegalArgumentException("Speaker ID zaroori hai.")
        KayaDatasetPolicy.validateLanguage(language)?.let { throw IllegalArgumentException(it) }
        val cleanLanguage = language.trim().lowercase()
        val cleanTranscript = KayaDatasetPolicy.sanitizeTranscript(transcript)
        if (cleanTranscript.isNotBlank()) {
            KayaDatasetPolicy.validateTranscript(cleanTranscript)?.let { throw IllegalArgumentException(it) }
        }
        require(source.isFile && source.length() in 45L..MAX_SAMPLE_BYTES) { "The recorded WAV file is missing or exceeds the sample limit." }
        source.inputStream().use { input ->
            val header = ByteArray(12)
            require(input.read(header) == 12 &&
                String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WAVE"
            ) { "Recorded sample is not a valid WAV file." }
        }
        val target = File(samples, "${UUID.randomUUID()}.wav")
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        val validated = try {
            validateAudioFile(target, fromDecodedWav = true)
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
        val sample = Sample(target.name, target.length(), target.lastModified(), cleanTranscript)
        val manifest = readSamplesManifest()
        manifest.put(
            JSONObject()
                .put("name", sample.name)
                .put("transcript", cleanTranscript)
                .put("speakerId", cleanSpeakerId)
                .put("language", cleanLanguage)
                .put("addedAt", sample.addedAt)
                .put("sampleRateHz", SttSampleRecorder.SAMPLE_RATE)
                .put("channels", 1)
                .put("encoding", "pcm_s16le")
                .put("audioSha256", validated.first)
                .put("durationMs", validated.second.durationMs)
                .put("rms", validated.second.rms)
                .put("speechRatio", validated.second.speechRatio)
        )
        prefs.edit().putString(KEY_SAMPLES, manifest.toString()).apply()
        source.delete()
        return sample
    }

    /**
     * Imports an already-downloaded media file (e.g. from a link) as a labeled training
     * sample. The file is validated by decoding it (quality + duplicate hash); long
     * videos/audios are accepted here and split into chunks by the trainer.
     */
    @Synchronized
    fun importMediaFile(
        source: File,
        transcript: String,
        speakerId: String,
        language: String,
        extension: String,
    ): Sample {
        val cleanSpeakerId = KayaDatasetPolicy.sanitizeSpeaker(speakerId)
            ?: throw IllegalArgumentException("Speaker ID zaroori hai.")
        KayaDatasetPolicy.validateLanguage(language)?.let { throw IllegalArgumentException(it) }
        val cleanLanguage = language.trim().lowercase()
        val cleanTranscript = KayaDatasetPolicy.sanitizeTranscript(transcript)
        KayaDatasetPolicy.validateTranscript(cleanTranscript)?.let { throw IllegalArgumentException(it) }
        val allowed = setOf("wav", "mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "webm", "mp4", "mkv", "3gp", "mov", "m4v")
        val cleanExt = extension.lowercase().trim().trimStart('.').takeIf { it in allowed } ?: "mp3"
        require(source.isFile && source.length() in 45L..MAX_SAMPLE_BYTES) {
            "Downloaded file missing hai ya bahut badi hai (max 250 MB)."
        }
        val target = File(samples, "${UUID.randomUUID()}.$cleanExt")
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        val validated = try {
            validateAudioFile(target, fromDecodedWav = false)
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
        val sample = Sample(target.name, target.length(), target.lastModified(), cleanTranscript)
        val isVideo = cleanExt in setOf("mp4", "mkv", "webm", "3gp", "mov", "m4v")
        val manifest = readSamplesManifest()
        manifest.put(
            JSONObject()
                .put("name", sample.name)
                .put("transcript", cleanTranscript)
                .put("speakerId", cleanSpeakerId)
                .put("language", cleanLanguage)
                .put("mediaType", if (isVideo) "video" else "audio")
                .put("mimeType", "")
                .put("addedAt", sample.addedAt)
                .put("audioSha256", validated.first)
                .put("durationMs", validated.second.durationMs)
                .put("rms", validated.second.rms)
                .put("speechRatio", validated.second.speechRatio)
                .put("source", "link_import")
        )
        prefs.edit().putString(KEY_SAMPLES, manifest.toString()).apply()
        return sample
    }

    /**
     * Decodes and validates a stored sample's audio (quality, format, duplicate hash).
     * Returns (decoded PCM SHA-256, audio stats) so callers can persist them in the manifest.
     */
    private fun validateAudioFile(
        target: File,
        fromDecodedWav: Boolean
    ): Pair<String, KayaDatasetPolicy.AudioStats> {
        val tempWav = File(app.cacheDir, "kaya-import-${UUID.randomUUID()}.wav")
        try {
            val pcm: ShortArray = if (fromDecodedWav) {
                KayaLogMelFrontend.readPcm16(target)
            } else {
                if (!KayaMediaAudioDecoder.decodeFileToWav(target, tempWav)) {
                    throw IllegalArgumentException("Audio/video decode nahi hua (corrupt ya unsupported codec).")
                }
                KayaLogMelFrontend.readPcm16(tempWav)
            }
            val stats = KayaDatasetPolicy.analyzePcm16(pcm)
            KayaDatasetPolicy.validateAudio(stats)?.let { throw IllegalArgumentException(it) }
            val hash = KayaDatasetPolicy.sha256Hex(pcmToBytes(pcm))
            val manifest = readSamplesManifest()
            for (i in 0 until manifest.length()) {
                val item = manifest.optJSONObject(i) ?: continue
                if (item.optString("audioSha256") == hash) {
                    throw IllegalArgumentException("Duplicate audio sample pehle se dataset mein maujood hai.")
                }
            }
            return hash to stats
        } finally {
            tempWav.delete()
        }
    }

    private fun pcmToBytes(pcm: ShortArray): ByteArray =
        ByteArray(pcm.size * 2) { i ->
            val sample = pcm[i / 2].toInt()
            if (i % 2 == 0) (sample and 0xff).toByte() else ((sample shr 8) and 0xff).toByte()
        }

    fun sampleFile(name: String): File? {
        if (!name.matches(Regex("[a-f0-9-]{36}\\.[a-z0-9]{1,8}"))) return null
        return File(samples, name).takeIf { it.isFile }
    }

    fun totalStorageBytes(): Long =
        samples.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun listSamples(): List<Sample> {
        val manifest = readSamplesManifest()
        val meta = buildMap {
            for (i in 0 until manifest.length()) {
                val item = manifest.optJSONObject(i) ?: continue
                put(item.optString("name"), item)
            }
        }
        return samples.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val item = meta[file.name]
                Sample(
                    name = file.name,
                    sizeBytes = file.length(),
                    addedAt = file.lastModified(),
                    transcript = item?.optString("transcript").orEmpty(),
                    speakerId = item?.optString("speakerId").orEmpty(),
                    language = item?.optString("language", "hinglish").orEmpty().ifBlank { "hinglish" },
                    mediaType = item?.optString("mediaType", "audio").orEmpty().ifBlank { "audio" }
                )
            }.orEmpty()
    }

    /**
     * Exports a portable supervised-STT dataset archive.
     * The caller owns the destination URI; this method writes a manifest plus original media.
     */
    @Synchronized
    fun exportDataset(output: OutputStream) {
        val entries = JSONArray()
        val manifest = readSamplesManifest()
        val available = samples.listFiles()?.filter { it.isFile }?.associateBy { it.name }.orEmpty()
        val zip = ZipOutputStream(output.buffered())
        zip.use { archive ->
            for (i in 0 until manifest.length()) {
                val item = manifest.optJSONObject(i) ?: continue
                val name = item.optString("name")
                val file = available[name] ?: continue
                val transcript = KayaDatasetPolicy.sanitizeTranscript(item.optString("transcript"))
                if (KayaDatasetPolicy.validateTranscript(transcript) != null) continue
                entries.put(
                    JSONObject()
                        .put("file", "media/" + file.name)
                        .put("transcript", transcript)
                        .put("speakerId", item.optString("speakerId", ""))
                        .put("language", item.optString("language", "other"))
                        .put("mediaType", item.optString("mediaType", "audio"))
                        .put("mimeType", item.optString("mimeType", ""))
                        .put("sizeBytes", file.length())
                        .put("addedAt", item.optLong("addedAt"))
                        .put("sampleRateHz", item.optInt("sampleRateHz", 0))
                        .put("channels", item.optInt("channels", 0))
                        .put("encoding", item.optString("encoding", "source_format_unknown"))
                        .put("audioSha256", item.optString("audioSha256", ""))
                        .put("durationMs", item.optLong("durationMs", 0))
                        .put("rms", item.optDouble("rms", 0.0))
                        .put("speechRatio", item.optDouble("speechRatio", 0.0))
                )
            }
            require(entries.length() > 0) { "Add at least one labeled audio sample before exporting." }
            val metadata = JSONObject()
                .put("schemaVersion", 2)
                .put("dataset", "KayaAI Hindi-Hinglish speech corpus")
                .put("languages", JSONArray().put("Hindi").put("Hinglish").put("English"))
                .put("recordedAudioProfile", "16000 Hz mono PCM16 little-endian")
                .put("importedAudioNote", "Imported source files retain their original encoding and may require preprocessing.")
                .put("createdAt", System.currentTimeMillis())
                .put("sampleCount", entries.length())
                .put("samples", entries)
            archive.putNextEntry(ZipEntry("manifest.json"))
            archive.write(metadata.toString(2).toByteArray(Charsets.UTF_8))
            archive.closeEntry()
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val entryName = item.getString("file")
                val fileName = entryName.substringAfterLast('/')
                val file = available[fileName] ?: continue
                archive.putNextEntry(ZipEntry(entryName))
                file.inputStream().buffered().use { it.copyTo(archive) }
                archive.closeEntry()
            }
            archive.finish()
        }
    }


    /**
     * Writes a transparent, human-readable language adaptation artifact.
     * This is a phrase/word lexicon derived from approved labels, not acoustic
     * model weights and not a trained speech recognizer.
     */
    @Synchronized
    fun exportLexicon(output: OutputStream) {
        val manifest = readSamplesManifest()
        val examples = JSONArray()
        val wordCounts = linkedMapOf<String, Int>()
        for (i in 0 until manifest.length()) {
            val item = manifest.optJSONObject(i) ?: continue
            val text = item.optString("transcript").trim()
            if (text.isBlank()) continue
            examples.put(
                JSONObject()
                    .put("text", text)
                    .put("speakerId", item.optString("speakerId", ""))
                    .put("language", item.optString("language", "other"))
            )
            Regex("[\\p{L}\\p{M}']+").findAll(text.lowercase())
                .forEach { match -> wordCounts[match.value] = (wordCounts[match.value] ?: 0) + 1 }
        }
        require(examples.length() > 0) { "Add at least one labeled sample before exporting the Kaya voice lexicon." }
        val words = JSONArray()
        wordCounts.entries.sortedByDescending { it.value }.forEach { (word, count) ->
            words.put(JSONObject().put("word", word).put("count", count))
        }
        val artifact = JSONObject()
            .put("format", "kaya-voice-lexicon")
            .put("schemaVersion", 1)
            .put("artifactType", "labeled-language-adaptation-data")
            .put("trainedAcousticWeights", false)
            .put("note", "This file contains approved speech transcripts and word frequencies. It is not an acoustic ASR model.")
            .put("createdAt", System.currentTimeMillis())
            .put("sampleCount", examples.length())
            .put("wordVocabulary", words)
            .put("examples", examples)
        output.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(artifact.toString(2)) }
    }

    private fun readSamplesManifest(): JSONArray =
        runCatching { JSONArray(prefs.getString(KEY_SAMPLES, "[]")) }.getOrElse { JSONArray() }

    /** Adds or edits the ground-truth transcript for an already saved sample. */
    @Synchronized
    fun updateSampleTranscript(name: String, transcript: String) {
        require(name.matches(Regex("[a-f0-9-]{36}\\.[a-z0-9]{1,8}"))) { "Invalid sample name." }
        val cleanTranscript = KayaDatasetPolicy.sanitizeTranscript(transcript)
        KayaDatasetPolicy.validateTranscript(cleanTranscript)?.let { throw IllegalArgumentException(it) }
        val old = readSamplesManifest()
        val next = JSONArray()
        var found = false
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("name") == name) {
                item.put("transcript", cleanTranscript)
                found = true
            }
            next.put(item)
        }
        require(found) { "Selected sample was not found in the local workspace." }
        prefs.edit().putString(KEY_SAMPLES, next.toString()).apply()
    }

    @Synchronized
    fun deleteSample(name: String) {
        require(name.matches(Regex("[a-f0-9-]{36}\\.[a-z0-9]{1,8}"))) { "Invalid sample name." }
        val file = File(samples, name)
        if (file.exists()) check(file.delete()) { "Could not delete the selected sample." }
        val old = readSamplesManifest()
        val next = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("name") != name) next.put(item)
        }
        prefs.edit().putString(KEY_SAMPLES, next.toString()).apply()
    }

    @Synchronized
    fun clearAll() {
        samples.listFiles()?.forEach { it.delete() }
        prefs.edit().remove(KEY_TRANSCRIPTS).remove(KEY_SAMPLES).apply()
    }

    companion object {
        private const val KEY_AUTO = "auto_learning"
        private const val KEY_TRANSCRIPTS = "approved_transcripts"
        private const val KEY_SAMPLES = "stt_labeled_samples"
        private const val MAX_TRANSCRIPTS = 300
        private const val MAX_SAMPLE_BYTES = 250L * 1024L * 1024L
    }
}
