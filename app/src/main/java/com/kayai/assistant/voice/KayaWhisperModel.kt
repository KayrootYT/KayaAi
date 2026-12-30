package com.kayai.assistant.voice

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Which downloadable offline voice model is in which lifecycle state. */
sealed class VoiceModelState {
    object NotDownloaded : VoiceModelState()
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : VoiceModelState()
    object Downloaded : VoiceModelState()
    object Loading : VoiceModelState()
    object Active : VoiceModelState()
    data class Error(val message: String) : VoiceModelState()
}

/** Pure specification helpers for the downloadable Whisper Tiny Int8 model (JVM-testable). */
object KayaWhisperModelSpec {
    const val MODEL_NAME = "Whisper Tiny Int8 (Multilingual)"
    const val DIR_NAME = "whisper-tiny-int8"
    const val LANGUAGE = "hi"
    const val FREE_SPACE_MARGIN_BYTES = 16L * 1024L * 1024L

    data class ModelFile(val name: String, val url: String, val sizeBytes: Long)

    private const val BASE_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/"

    val files: List<ModelFile> = listOf(
        ModelFile("tiny-encoder.int8.onnx", BASE_URL + "tiny-encoder.int8.onnx", 12_937_772L),
        ModelFile("tiny-decoder.int8.onnx", BASE_URL + "tiny-decoder.int8.onnx", 89_855_401L),
        ModelFile("tiny-tokens.txt", BASE_URL + "tiny-tokens.txt", 816_730L),
    )

    val totalBytes: Long = files.sumOf { it.sizeBytes }

    enum class FilesStatus { MISSING, INCOMPLETE, READY }

    /** Validates the expected files against their actual on-disk sizes (null = missing). */
    fun filesStatus(fileSizes: Map<String, Long?>): FilesStatus {
        val anyPresent = files.any { file ->
            val size = fileSizes[file.name]
            size != null && size > 0L
        }
        if (!anyPresent) return FilesStatus.MISSING
        val allExact = files.all { fileSizes[it.name] == it.sizeBytes }
        return if (allExact) FilesStatus.READY else FilesStatus.INCOMPLETE
    }

    fun hasFreeSpace(availableBytes: Long): Boolean = availableBytes >= totalBytes + FREE_SPACE_MARGIN_BYTES

    /** Auto-load only an applied, intact model whose previous load did not crash. */
    fun shouldAutoLoad(applied: Boolean, loadInterrupted: Boolean, filesReady: Boolean): Boolean =
        applied && !loadInterrupted && filesReady

    fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}

/**
 * Owns the downloadable Whisper Tiny Int8 model files, background download, off-main-thread
 * recognizer loading, crash-safe auto-load, and delete lifecycle.
 *
 * A single application-wide instance keeps downloads and state alive across rotation and
 * while the app is backgrounded (as long as the process stays alive).
 */
class KayaWhisperModelManager private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val dir = File(app.filesDir, "voice_models/${KayaWhisperModelSpec.DIR_NAME}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val lock = Any()

    private val _state = MutableStateFlow<VoiceModelState>(VoiceModelState.NotDownloaded)
    val state: StateFlow<VoiceModelState> = _state.asStateFlow()

    private val _transcribing = MutableStateFlow(false)
    val transcribing: StateFlow<Boolean> = _transcribing.asStateFlow()

    @Volatile private var downloadJob: Job? = null
    @Volatile private var loadJob: Job? = null
    private var recognizer: KayaSherpaAsr? = null

    init {
        _state.value = computeInitialState()
    }

    private fun computeInitialState(): VoiceModelState {
        cleanupPartFiles()
        val status = currentFilesStatus()
        val loadInterrupted = prefs.getBoolean(KEY_LOAD_STARTED, false)
        val applied = prefs.getBoolean(KEY_APPLIED, false)
        return when (status) {
            KayaWhisperModelSpec.FilesStatus.MISSING -> {
                if (applied || loadInterrupted) {
                    prefs.edit().putBoolean(KEY_APPLIED, false).putBoolean(KEY_LOAD_STARTED, false).commit()
                }
                VoiceModelState.NotDownloaded
            }
            KayaWhisperModelSpec.FilesStatus.INCOMPLETE ->
                VoiceModelState.Error("Model files incomplete ya corrupt hain. Retry karke dobara download karo ya Delete karo.")
            KayaWhisperModelSpec.FilesStatus.READY -> {
                if (applied && loadInterrupted) {
                    VoiceModelState.Error(
                        "Pichhli baar model load karte waqt app band/crash ho gayi thi. " +
                            "Safety ke liye auto-load band hai — Retry dabao."
                    )
                } else {
                    VoiceModelState.Downloaded
                }
            }
        }
    }

    private fun cleanupPartFiles() {
        runCatching {
            dir.listFiles()?.filter { it.isFile && it.name.endsWith(PART_SUFFIX) }?.forEach { it.delete() }
        }
    }

    private fun currentFilesStatus(): KayaWhisperModelSpec.FilesStatus {
        val sizes = KayaWhisperModelSpec.files.associate { file ->
            val target = File(dir, file.name)
            file.name to if (target.isFile) target.length() else null
        }
        return KayaWhisperModelSpec.filesStatus(sizes)
    }

    private fun filesReady(): Boolean = currentFilesStatus() == KayaWhisperModelSpec.FilesStatus.READY

    /** Auto-loads the applied model on process start when the previous load ended cleanly. */
    fun ensureAutoLoad() {
        synchronized(lock) {
            if (_state.value !is VoiceModelState.Downloaded) return
            if (loadJob?.isActive == true) return
            val applied = prefs.getBoolean(KEY_APPLIED, false)
            val interrupted = prefs.getBoolean(KEY_LOAD_STARTED, false)
            val ready = filesReady()
            if (!KayaWhisperModelSpec.shouldAutoLoad(applied, interrupted, ready)) return
            startLoadLocked(selectBackend = false)
        }
    }

    /** Starts downloading all model files to app-private storage. */
    fun download() {
        synchronized(lock) {
            if (_state.value is VoiceModelState.Downloading ||
                _state.value is VoiceModelState.Loading ||
                _state.value is VoiceModelState.Active
            ) return
            if (downloadJob?.isActive == true) return
            if (filesReady()) {
                _state.value = VoiceModelState.Downloaded
                return
            }
        }
        val available = runCatching { StatFs(app.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
        if (!KayaWhisperModelSpec.hasFreeSpace(available)) {
            _state.value = VoiceModelState.Error(
                "Storage kam hai. Download ke liye lagbhag " +
                    "${KayaWhisperModelSpec.formatMb(KayaWhisperModelSpec.totalBytes + KayaWhisperModelSpec.FREE_SPACE_MARGIN_BYTES)} " +
                    "free chahiye, abhi ${KayaWhisperModelSpec.formatMb(available)} available hai."
            )
            return
        }
        _state.value = VoiceModelState.Downloading(
            progress = 0f,
            downloadedBytes = 0L,
            totalBytes = KayaWhisperModelSpec.totalBytes,
        )
        // Keep the process alive and show progress while downloading in background.
        ModelDownloadService.start(app)
        downloadJob = scope.launch { runDownload() }
    }

    private suspend fun runDownload() {
        try {
            dir.deleteRecursively()
            dir.mkdirs()
            prefs.edit().putBoolean(KEY_APPLIED, false).putBoolean(KEY_LOAD_STARTED, false).commit()
            var completedBytes = 0L
            for (file in KayaWhisperModelSpec.files) {
                currentCoroutineContext().ensureActive()
                val target = File(dir, file.name)
                val part = File(dir, file.name + PART_SUFFIX)
                val request = Request.Builder().url(file.url).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("${file.name}: HTTP ${response.code}")
                    val body = response.body ?: error("${file.name}: empty response")
                    body.byteStream().use { input ->
                        part.outputStream().buffered(64 * 1024).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            var lastUpdate = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                written += read
                                val cumulative = completedBytes + written
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate >= 150L || cumulative >= KayaWhisperModelSpec.totalBytes) {
                                    lastUpdate = now
                                    _state.value = VoiceModelState.Downloading(
                                        progress = (cumulative.toFloat() / KayaWhisperModelSpec.totalBytes).coerceIn(0f, 1f),
                                        downloadedBytes = cumulative,
                                        totalBytes = KayaWhisperModelSpec.totalBytes,
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }
                if (!part.isFile || part.length() != file.sizeBytes) {
                    error("${file.name}: file size verify nahi hui (${if (part.isFile) part.length() else 0} / ${file.sizeBytes} bytes).")
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) error("${file.name}: file save nahi hui.")
                completedBytes += file.sizeBytes
                _state.value = VoiceModelState.Downloading(
                    progress = (completedBytes.toFloat() / KayaWhisperModelSpec.totalBytes).coerceIn(0f, 1f),
                    downloadedBytes = completedBytes,
                    totalBytes = KayaWhisperModelSpec.totalBytes,
                )
            }
            currentCoroutineContext().ensureActive()
            _state.value = VoiceModelState.Downloaded
        } catch (cancelled: CancellationException) {
            runCatching { dir.deleteRecursively() }
            _state.value = VoiceModelState.NotDownloaded
            throw cancelled
        } catch (failure: Throwable) {
            runCatching { dir.deleteRecursively() }
            _state.value = VoiceModelState.Error(
                "Download fail hua: ${failure.message ?: "network error"}. Internet check karke Retry karo."
            )
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    /** Validates files and loads the recognizer off the main thread. */
    fun applyModel() {
        synchronized(lock) {
            if (_state.value is VoiceModelState.Loading || _state.value is VoiceModelState.Active) return
            if (_transcribing.value) return
            if (!filesReady()) {
                val incomplete = currentFilesStatus() != KayaWhisperModelSpec.FilesStatus.MISSING
                _state.value = VoiceModelState.Error(
                    if (incomplete) "Model files incomplete hain. Retry karke dobara download karo."
                    else "Model download nahi hua hai. Pehle Download karo."
                )
                return
            }
            downloadJob?.cancel()
            downloadJob = null
            startLoadLocked(selectBackend = true)
        }
    }

    private fun startLoadLocked(selectBackend: Boolean) {
        _state.value = VoiceModelState.Loading
        loadJob = scope.launch { runLoad(selectBackend) }
    }

    private suspend fun runLoad(selectBackend: Boolean) {
        prefs.edit().putBoolean(KEY_APPLIED, true).putBoolean(KEY_LOAD_STARTED, true).commit()
        try {
            val loaded = KayaSherpaAsr.load(dir, whisperLanguage = KayaWhisperModelSpec.LANGUAGE)
            if (!currentCoroutineContext().isActive) {
                loaded.close()
                return
            }
            synchronized(lock) {
                val previous = recognizer
                recognizer = loaded
                previous?.close()
                prefs.edit().putBoolean(KEY_APPLIED, true).putBoolean(KEY_LOAD_STARTED, false).commit()
                if (selectBackend) {
                    KayaSttBackend.write(app, KayaSttBackend.WHISPER)
                }
                _state.value = VoiceModelState.Active
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            prefs.edit().putBoolean(KEY_APPLIED, false).putBoolean(KEY_LOAD_STARTED, false).commit()
            _state.value = VoiceModelState.Error(
                "Model load nahi hua: ${failure.message ?: "unknown error"}. Retry karo."
            )
        }
    }

    fun retry() {
        if (downloadJob?.isActive == true) return
        if (filesReady()) applyModel() else download()
    }

    /**
     * Waits for/auto-loads an applied model before a voice session starts using it.
     * Never applies a merely downloaded model without the user's Apply action.
     */
    suspend fun ensureLoadedForUse(): Boolean {
        if (_state.value is VoiceModelState.Active) return true
        ensureAutoLoad()
        val job = loadJob
        if (job != null && job.isActive) {
            withTimeoutOrNull(LOAD_WAIT_TIMEOUT_MS) { job.join() }
        }
        return _state.value is VoiceModelState.Active
    }

    /** Runs recognition on the shared active recognizer and tracks transcription for Delete safety. */
    fun transcribePcm(pcm: ShortArray): KayaSherpaAsr.Detail = synchronized(lock) {
        if (_state.value !is VoiceModelState.Active) {
            error("Voice Model active nahi hai. Settings > Voice Model se download karke Apply karo.")
        }
        val active = recognizer ?: error("Voice Model load nahi hua. Dobara Apply karo.")
        _transcribing.value = true
        try {
            active.transcribePcm(pcm)
        } finally {
            _transcribing.value = false
        }
    }

    /**
     * Stops/cleans up the model: refuses while transcribing, releases the recognizer,
     * clears persisted markers, and removes all downloaded files.
     */
    fun deleteModel(): Boolean {
        synchronized(lock) {
            if (_transcribing.value) return false
            downloadJob?.cancel()
            downloadJob = null
            loadJob?.cancel()
            loadJob = null
            runCatching { recognizer?.close() }
            recognizer = null
            prefs.edit().putBoolean(KEY_APPLIED, false).putBoolean(KEY_LOAD_STARTED, false).commit()
            runCatching { dir.deleteRecursively() }
            if (KayaSttBackend.isWhisper(app)) {
                KayaSttBackend.write(app, KayaSttBackend.CLOUD)
            }
            _state.value = VoiceModelState.NotDownloaded
            return true
        }
    }

    companion object {
        private const val PREFS = "kaya_whisper_model_prefs"
        private const val KEY_APPLIED = "applied"
        private const val KEY_LOAD_STARTED = "load_started"
        private const val PART_SUFFIX = ".part"
        private const val LOAD_WAIT_TIMEOUT_MS = 45_000L

        @Volatile private var instance: KayaWhisperModelManager? = null

        fun get(context: Context): KayaWhisperModelManager {
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: KayaWhisperModelManager(app).also { instance = it }
            }
        }
    }
}
