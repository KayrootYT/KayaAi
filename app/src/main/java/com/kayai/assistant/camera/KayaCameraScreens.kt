package com.kayai.assistant.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.view.ScaleGestureDetector
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture as VideoCaptureUseCase
import androidx.camera.video.VideoRecordEvent
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.kayai.assistant.KayaAvatarCharacter
import com.kayai.assistant.KayaAvatarCharacterPref
import com.kayai.assistant.KayaHologramAvatar
import com.kayai.assistant.ai.KayaCloudStt
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayaVisionClient
import com.kayai.assistant.normalizeThemeMode
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.KayaSharedVoiceSession
import com.kayai.assistant.voice.KayaVoiceReply
import com.kayai.assistant.voice.KayaVoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import androidx.core.graphics.scale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

private fun themeModeOf(context: Context): String {
    val prefs = context.getSharedPreferences("kayai_appearance", Context.MODE_PRIVATE)
    return normalizeThemeMode(prefs.getString("mode", "dark"))
}

class KayaCameraActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val front = intent.getBooleanExtra(EXTRA_FRONT, true)
        val autoRecord = intent.getBooleanExtra(EXTRA_RECORD, false)
        setContent {
            KayaTheme(mode = themeModeOf(this)) {
                KayaCameraScreen(
                    initialFront = front,
                    autoRecord = autoRecord,
                    onClose = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_FRONT = "front"
        const val EXTRA_RECORD = "record"
    }
}

class KayaLiveVideoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KayaTheme(mode = themeModeOf(this)) {
                KayaLiveVideoScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
internal fun KayaCameraScreen(
    initialFront: Boolean = true,
    autoRecord: Boolean = false,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var storageGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= 29 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        )
    }
    var status by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    val storagePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        storageGranted = granted
        if (!granted) status = "Gallery save ke liye Storage permission chahiye (sirf Android 9 aur purane)."
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    LaunchedEffect(hasPermission) {
        if (hasPermission && Build.VERSION.SDK_INT <= 28 && !storageGranted) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    var front by remember { mutableStateOf(initialFront) }
    var lastMediaUri by remember { mutableStateOf<Uri?>(null) }
    var flashOn by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var recording by remember { mutableStateOf(false) }
    var recordingStarting by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var camera by remember { mutableStateOf<Camera?>(null) }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val recorder = remember {
        Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
    }
    val videoCapture = remember { VideoCaptureUseCase.withOutput(recorder) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }

    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    fun applyZoom(target: Float) {
        val cam = camera ?: return
        val zoomState = cam.cameraInfo.zoomState.value
        val min = zoomState?.minZoomRatio ?: 1f
        val max = zoomState?.maxZoomRatio ?: 4f
        val clamped = target.coerceIn(min, max)
        zoom = clamped
        runCatching { cam.cameraControl.setZoomRatio(clamped) }
            .onFailure { status = "Zoom fail hua: ${it.message ?: "unknown"}" }
    }

    DisposableEffect(lifecycleOwner, front, hasPermission) {
        if (!hasPermission) return@DisposableEffect onDispose { }
        var providerRef: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            runCatching {
                val provider = future.get()
                providerRef = provider
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val preview = Preview.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                            .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build()
                    )
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture, videoCapture)
                applyZoom(zoom)
                flashOn = camera?.cameraInfo?.hasFlashUnit() == true && flashOn
                if (autoRecord && activeRecording == null) {
                    // Auto-start only in response to an explicit voice command extra.
                }
            }.onFailure { status = "Camera start nahi hua: ${it.message}" }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            activeRecording?.stop()
            activeRecording = null
            runCatching { providerRef?.unbindAll() }
        }
    }

    LaunchedEffect(recording) {
        recordSeconds = 0
        while (recording) {
            kotlinx.coroutines.delay(1_000)
            recordSeconds++
        }
    }

    fun capturePhoto() {
        if (camera == null) {
            status = "Camera abhi ready nahi hai — thoda ruk kar try karo."
            return
        }
        if (Build.VERSION.SDK_INT <= 28 && !storageGranted) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "kaya_${if (front) "selfie" else "photo"}_$stamp.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KayaAI")
            }
        }
        val options = ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        status = "Photo save ho rahi hai…"
        runCatching {
            imageCapture.takePicture(
                options,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        lastMediaUri = output.savedUri
                        status = if (output.savedUri != null) "Photo save ho gayi: $name" else "Photo save hui lekin gallery URI nahi mila."
                    }

                    override fun onError(exception: ImageCaptureException) {
                        status = "Photo nahi li gayi: ${exception.message}"
                    }
                },
            )
        }.onFailure { status = "Photo nahi li gayi: ${it.message}" }
    }

    fun toggleRecording() {
        if (recording) {
            activeRecording?.stop()
            activeRecording = null
            recording = false
            recordingStarting = false
            status = "Video recording band. Save ho gayi."
            return
        }
        if (recordingStarting) return
        if (camera == null) {
            status = "Camera abhi ready nahi hai — thoda ruk kar try karo."
            return
        }
        if (Build.VERSION.SDK_INT <= 28 && !storageGranted) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "kaya_video_$stamp.mp4"
        val outFile = File(context.cacheDir, name)
        val fileOptions = FileOutputOptions.Builder(outFile).build()
        recordingStarting = true
        runCatching {
            val recordingRef: Recording = videoCapture.output.prepareRecording(context, fileOptions)
                .start(ContextCompat.getMainExecutor(context)) { event ->
                    when (event) {
                        is VideoRecordEvent.Start -> {
                            recordingStarting = false
                        }
                        is VideoRecordEvent.Finalize -> {
                            recordingStarting = false
                            recording = false
                            activeRecording = null
                            if (event.hasError()) {
                                status = "Recording error (${event.error})."
                                runCatching { outFile.delete() }
                            } else {
                                status = "Video save ho raha hai…"
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        runCatching {
                                            if (Build.VERSION.SDK_INT >= 29) {
                                                val values = ContentValues().apply {
                                                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                                                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                                                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/KayaAI")
                                                }
                                                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                                                    ?: error("Gallery mein entry nahi ban payi.")
                                                context.contentResolver.openOutputStream(uri)?.use { out ->
                                                    outFile.inputStream().use { it.copyTo(out) }
                                                } ?: error("Gallery file nahi khuli.")
                                                runCatching { outFile.delete() }
                                                uri to "Video save ho gaya: $name"
                                            } else {
                                                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "KayaAI")
                                                if (!dir.exists() && !dir.mkdirs()) error("Movies/KayaAI folder nahi ban paya.")
                                                val dest = File(dir, name)
                                                outFile.inputStream().use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
                                                runCatching { outFile.delete() }
                                                val uri = MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4")) { _, scanned ->
                                                    if (scanned != null) lastMediaUri = scanned
                                                }
                                                null to "Video save ho gaya: $name"
                                            }
                                        }.getOrElse { error ->
                                            runCatching { outFile.delete() }
                                            null to "Video record hua lekin gallery save fail hua: ${error.message}"
                                        }
                                    }
                                    val (uri, message) = saved
                                    if (uri != null) lastMediaUri = uri
                                    status = message
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            activeRecording = recordingRef
            recording = true
            status = "Recording shuru…"
        }.onFailure { error ->
            recordingStarting = false
            recording = false
            activeRecording = null
            status = "Recording start nahi hua: ${error.message}"
        }
    }

    var autoRecordStarted by remember { mutableStateOf(false) }
    LaunchedEffect(autoRecord, hasPermission, camera) {
        if (autoRecord && hasPermission && camera != null && !autoRecordStarted && !recording) {
            autoRecordStarted = true
            toggleRecording()
        }
    }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Camera", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(999.dp), color = Color(0xFFD92D20)) {
                    Text("● Camera ON", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (!hasPermission) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Camera use karne ke liye permission chahiye. Bina permission camera kabhi on nahi hota.")
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("Camera Permission Do") }
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text("App Settings Kholo") }
                    OutlinedButton(onClick = onClose) { Text("Band Karo") }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                    lastMediaUri?.let { uri ->
                        Text(
                            "Last saved media ready hai — neeche Share/Delete buttons use karo.",
                            Modifier.align(Alignment.BottomCenter).padding(10.dp),
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                    }
                }
                status?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = colors.primary, fontSize = 13.sp) }
                Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Zoom ${"%.1f".format(zoom)}x", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = zoom,
                            onValueChange = { applyZoom(it) },
                            valueRange = 1f..4f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { front = !front; flashOn = false }, Modifier.weight(1f)) { Text(if (front) "Back Camera" else "Front Camera") }
                        OutlinedButton(onClick = {
                            val cam = camera ?: return@OutlinedButton
                            if (!cam.cameraInfo.hasFlashUnit()) {
                                status = "Is camera par flash nahi hai."
                            } else {
                                val next = !flashOn
                                runCatching { cam.cameraControl.enableTorch(next) }
                                    .onSuccess { flashOn = next; status = if (next) "Flash ON" else "Flash OFF" }
                                    .onFailure { status = "Flash change nahi hua: ${it.message}" }
                            }
                        }, Modifier.weight(1f)) { Text(if (flashOn) "Flash OFF" else "Flash ON") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { capturePhoto() }, Modifier.weight(1f)) { Text(if (front) "Selfie Lo" else "Photo Lo") }
                        Button(onClick = { toggleRecording() }, Modifier.weight(1f), enabled = !recordingStarting) {
                            Text(if (recordingStarting) "Starting…" else if (recording) "Stop (${recordSeconds}s)" else "Video Start")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val uri = lastMediaUri ?: run { status = "Pehle photo/video lo, phir share hoga."; return@OutlinedButton }
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = if (uri.toString().contains("video")) "video/mp4" else "image/jpeg"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(share, "Share karo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }, Modifier.weight(1f)) { Text("Share") }
                        OutlinedButton(onClick = {
                            val uri = lastMediaUri ?: run { status = "Delete karne ke liye pehle media lo."; return@OutlinedButton }
                            runCatching {
                                val deleted = context.contentResolver.delete(uri, null, null)
                                status = if (deleted > 0) "Media delete ho gaya." else "Delete nahi hua (system permission)."
                                if (deleted > 0) lastMediaUri = null
                            }
                        }, Modifier.weight(1f)) { Text("Delete") }
                        OutlinedButton(onClick = onClose, Modifier.weight(1f)) { Text("Band Karo") }
                    }
                    Text(
                        "Camera sirf is screen ke khule rehne tak on hai. Band karte hi camera band — koi hidden recording nahi hoti.",
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun KayaLiveVideoScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        hasPermission = grants[Manifest.permission.CAMERA] == true && grants[Manifest.permission.RECORD_AUDIO] == true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    var front by remember { mutableStateOf(true) }
    var cameraOn by remember { mutableStateOf(true) }
    var micOn by remember { mutableStateOf(false) }
    var captionHeard by remember { mutableStateOf("") }
    var captionReply by remember { mutableStateOf("") }
    var visionNote by remember { mutableStateOf<String?>(null) }
    var voiceState by remember { mutableStateOf(KayaVoiceState.IDLE) }
    var latestFrameJpeg by remember { mutableStateOf<ByteArray?>(null) }
    var analyzing by remember { mutableStateOf(false) }

    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val lastFrameAtMs = remember { AtomicLong(0L) }
    DisposableEffect(Unit) { onDispose { analysisExecutor.shutdownNow() } }
    LaunchedEffect(cameraOn) { if (!cameraOn) latestFrameJpeg = null }

    val session = remember {
        KayaSharedVoiceSession(
            context = context,
            onState = { state ->
                voiceState = state
                if (state == KayaVoiceState.ERROR) {
                    micOn = false
                    analyzing = false
                }
            },
            onRecognized = { captionHeard = it },
            onReply = { captionReply = it.displayText; analyzing = false },
            onError = { message ->
                if (message != null) visionNote = message
                analyzing = false
            },
            onUnclear = { captionHeard = "Awaaz clear nahi mili… phir bolo."; analyzing = false },
            onIdleTimeout = { captionHeard = "Kuch sunai nahi diya — mic band."; micOn = false; analyzing = false },
            onTranscriptionError = { message -> visionNote = "Sunne mein dikkat: $message"; analyzing = false },
        ) { command ->
            val lower = command.lowercase()
            val wantsVision = listOf("dekho", "dikhao", "kaisa lag", "kya hai haath", "mera haath", "yeh kya hai", "ye kya hai", "label", "padho", "look at me", "how do i look").any { it in lower }
            val frame = latestFrameJpeg
            if (wantsVision && frame != null) {
                val key = withContext(Dispatchers.IO) {
                    runCatching { SecureSecretStore(context).get("gemini.api_key") }.getOrNull()
                }
                if (key.isNullOrBlank()) {
                    KayaVoiceReply("Vision ke liye Gemini key chahiye — Settings mein key daalo.")
                } else {
                    val prefs = context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                    val preferred = prefs.getString("model_id.gemini", KayaCloudStt.DEFAULT_MODEL) ?: KayaCloudStt.DEFAULT_MODEL
                    runCatching {
                        val answer = KayaVisionClient.analyzeImage(frame, command, key, preferred)
                        visionNote = answer
                        KayaVoiceReply(answer, displayText = answer)
                    }.getOrElse {
                        KayaVoiceReply("Frame dekhne mein dikkat hui: ${it.message}")
                    }
                }
            } else if (wantsVision) {
                KayaVoiceReply("Camera frame abhi available nahi hai — camera on rakho aur phir bolo.")
            } else {
                val result = FeatureAiService.converse(context, command, persistToChatStore = true)
                KayaVoiceReply(
                    speech = result.text,
                    style = result.style,
                    displayText = result.text,
                    trace = "${result.plan.intent.replace('_', ' ')}, ${"%.1f".format(result.durationMs / 1000.0)}s",
                )
            }
        }
    }

    DisposableEffect(session) { onDispose { session.release() } }

    DisposableEffect(lifecycleOwner, front, hasPermission, cameraOn) {
        if (!hasPermission || !cameraOn) return@DisposableEffect onDispose { }
        var providerRef: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            runCatching {
                val provider = future.get()
                providerRef = provider
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastFrameAtMs.get() >= 1_000L) {
                            lastFrameAtMs.set(now)
                            runCatching {
                                val bitmap = proxy.toBitmap()
                                val scaled = bitmap.scale(768, (768f * bitmap.height / bitmap.width.coerceAtLeast(1)).toInt().coerceAtLeast(1))
                                val out = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                                if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
                                if (!bitmap.isRecycled) bitmap.recycle()
                                val bytes = out.toByteArray()
                                mainHandler.post { latestFrameJpeg = bytes }
                            }
                        }
                    } finally {
                        proxy.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose { runCatching { providerRef?.unbindAll() } }
    }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Kaya Live Video", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(999.dp), color = if (cameraOn) Color(0xFFD92D20) else colors.surfaceVariant) {
                    Text(
                        if (cameraOn) "● Camera ON" else "Camera OFF",
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = if (cameraOn) Color.White else colors.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (!hasPermission) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Live video ke liye camera aur mic dono permission chahiye.")
                    Button(onClick = { permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }) { Text("Permissions Do") }
                    OutlinedButton(onClick = onClose) { Text("Band Karo") }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (cameraOn) {
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            Text("Camera band hai", color = Color.White)
                        }
                    }
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(12.dp).size(84.dp).clip(CircleShape)
                            .border(2.dp, colors.primary, CircleShape)
                    ) {
                        KayaHologramAvatar(
                            state = voiceState,
                            level = 0.15f,
                            accent = colors.primary,
                            modifier = Modifier.fillMaxSize(),
                            male = KayaAvatarCharacterPref.read(context) == KayaAvatarCharacter.MALE,
                        )
                    }
                    Text(
                        "Frame sirf tab bheja jata hai jab tum button dabao ya \"dekho\" bolo — har frame upload nahi hota.",
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 100.dp, vertical = 10.dp),
                        color = Color.White,
                        fontSize = 11.sp,
                    )
                }
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (captionHeard.isNotBlank()) Text("Tumne kaha: $captionHeard", fontSize = 13.sp)
                    if (captionReply.isNotBlank()) Text("Kaya: $captionReply", fontSize = 13.sp, color = colors.primary)
                    visionNote?.let { Text(it, fontSize = 13.sp, color = colors.onSurfaceVariant) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (micOn) {
                                session.stop()
                                micOn = false
                                analyzing = false
                            } else {
                                val started = session.start()
                                micOn = started
                            }
                        }, Modifier.weight(1f)) { Text(if (micOn) "Mic Band" else "Mic ON") }
                        OutlinedButton(onClick = { cameraOn = !cameraOn }, Modifier.weight(1f)) { Text(if (cameraOn) "Camera Band" else "Camera ON") }
                        OutlinedButton(onClick = { front = !front }, Modifier.weight(1f)) { Text("Flip") }
                    }
                    Button(onClick = {
                        val frame = latestFrameJpeg
                        if (frame == null) {
                            visionNote = "Abhi koi frame nahi mila — camera on karke thoda ruk kar dabao."
                            return@Button
                        }
                        analyzing = true
                        visionNote = "Frame analyse ho raha hai…"
                        // Reuse the voice session's manual submit path for a spoken answer.
                        val started = session.submitManual("Kaya, tum mujhe dekho aur batao main kaisa lag raha hoon, saamne kya dikh raha hai?", "dekho")
                        if (!started) {
                            analyzing = false
                            visionNote = "Voice session start nahi hui — microphone permission aur voice engine check karo."
                        }
                    }, Modifier.fillMaxWidth(), enabled = !analyzing) {
                        Text(if (analyzing) "Analyzing…" else "Kaya Ko Dikhao (Frame Bhejo)")
                    }
                    OutlinedButton(onClick = {
                        session.stop()
                        micOn = false
                        analyzing = false
                        onClose()
                    }, Modifier.fillMaxWidth()) { Text("Session Band Karo") }
                }
            }
        }
    }
}
