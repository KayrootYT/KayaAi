package com.kayai.assistant

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kayai.assistant.notifications.NotificationEventStore
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val Gold = Color(0xFFFFC46B)
private val Ice = Color(0xFF6FE7FF)
private val Ink = Color(0xFFF2F4FA)
private val Mist = Color(0xFF9AA3B8)

private class Perm(val title: String, val why: String, val icon: ImageVector, val names: List<String>)

private fun runtimePerms(): List<Perm> = listOf(
    Perm("Microphone", "Taaki tum KayAI se baat kar sako. Zaroori hai.", Icons.Outlined.Mic, listOf(Manifest.permission.RECORD_AUDIO)),
    Perm("Notifications", "KayAI ki apni notification, jo use background me chalu rakhti hai.", Icons.Outlined.Notifications,
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()),
    Perm("Camera", "Camera kholne aur photo lene ke liye.", Icons.Outlined.CameraAlt, listOf(Manifest.permission.CAMERA)),
    Perm("Phone calls", "Taaki wo tumhare liye call laga sake.", Icons.Outlined.Call, listOf(Manifest.permission.CALL_PHONE)),
    Perm("Contacts", "Taaki sirf naam kaafi ho, number wo khud dhoondh legi.", Icons.Outlined.Contacts, listOf(Manifest.permission.READ_CONTACTS)),
    Perm("SMS", "Taaki wo text message bhej sake.", Icons.Outlined.Sms, listOf(Manifest.permission.SEND_SMS)),
    Perm("Location", "Mausam, temperature aur Maps results ko tumhari jagah ke hisaab se dikhane ke liye.", Icons.Outlined.LocationOn,
        listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)),
    Perm("Call uthana aur sambhalna", "Taaki wo call utha ya kaat sake.", Icons.Outlined.Headset,
        listOf(Manifest.permission.ANSWER_PHONE_CALLS)),
)

private fun granted(context: Context, p: Perm) =
    p.names.all { ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

/**
 * Joyride-inspired first-run flow: cinematic dark intro with a glowing Kaya orb and
 * orbiting capabilities, followed by the AI key, runtime permissions and access setup.
 */
@Composable
internal fun KayAiFirstRunTutorial(onFinished: () -> Unit) {
    val context = LocalContext.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    val pageCount = 4
    fun finish() {
        KayaOnboarding.markComplete(context)
        onFinished()
    }
    BackHandler(enabled = page > 0) { page-- }
    Box(Modifier.fillMaxSize().background(Color(0xFF04060D))) {
        OnboardingBackdrop()
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (page > 0) {
                    IconButton(onClick = { page-- }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Ink)
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(pageCount) { index ->
                        Box(
                            Modifier.padding(horizontal = 3.dp).size(if (index == page) 8.dp else 5.dp)
                                .background(
                                    if (index == page) Ice else Mist.copy(alpha = 0.35f),
                                    CircleShape
                                )
                        )
                    }
                }
                TextButton(onClick = { finish() }) {
                    Text("Skip", color = Mist, fontSize = 13.sp)
                }
            }
            AnimatedContent(
                targetState = page,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState > initialState
                    (slideInHorizontally(tween(300)) { width -> if (forward) width / 4 else -width / 4 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(240)) { width -> if (forward) -width / 4 else width / 4 } + fadeOut(tween(200)))
                },
                label = "onboardingPage"
            ) { current ->
                when (current) {
                    0 -> WelcomePage(onNext = { page = 1 })
                    1 -> KeyPage(onDone = { page = 2 })
                    2 -> PermissionPage(onDone = { page = 3 })
                    else -> SpecialAccessPage(onDone = { finish() })
                }
            }
        }
    }
}

@Composable
private fun OnboardingBackdrop() {
    val stars = remember {
        List(64) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 1.6f + 0.45f) }
    }
    val transition = rememberInfiniteTransition(label = "backdrop")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift"
    )
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF050A18), Color(0xFF04060D), Color(0xFF020308))
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF2255FF).copy(alpha = 0.22f), Color.Transparent),
                center = Offset(size.width * (0.25f + drift * 0.12f), size.height * 0.20f),
                radius = size.width * 0.75f
            ),
            radius = size.width * 0.75f,
            center = Offset(size.width * (0.25f + drift * 0.12f), size.height * 0.20f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF8A4DFF).copy(alpha = 0.16f), Color.Transparent),
                center = Offset(size.width * (0.78f - drift * 0.10f), size.height * 0.78f),
                radius = size.width * 0.70f
            ),
            radius = size.width * 0.70f,
            center = Offset(size.width * (0.78f - drift * 0.10f), size.height * 0.78f)
        )
        stars.forEach { (x, y, r) ->
            drawCircle(
                Color.White.copy(alpha = 0.10f + (r / 2.05f) * 0.45f),
                r,
                Offset(x * size.width, y * size.height)
            )
        }
    }
}

@Composable
private fun KayaOnboardingPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
) {
    val background = if (primary) Color.White else Color(0xFF1A1D26)
    val foreground = if (primary) Color(0xFF06080E) else Ink
    Box(
        modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(100))
            .background(if (enabled) background else background.copy(alpha = 0.38f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = foreground.copy(alpha = if (enabled) 1f else 0.45f),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun WelcomePage(onNext: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var opened by rememberSaveable { mutableStateOf(false) }
    val openProgress = remember { Animatable(0f) }
    val transition = rememberInfiniteTransition(label = "orb")
    val orbit by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(26_000, easing = LinearEasing)),
        label = "orbit"
    )
    val breathe by transition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe"
    )
    LaunchedEffect(opened) {
        if (opened) {
            runCatching { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
            openProgress.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
        }
    }
    fun open() {
        if (!opened) opened = true
    }
    val abilities = listOf(
        "Call" to Icons.Outlined.Call,
        "WhatsApp" to Icons.AutoMirrored.Outlined.Chat,
        "YouTube" to Icons.Outlined.PlayCircle,
        "Alarm" to Icons.Outlined.Alarm,
        "Phone" to Icons.Outlined.TouchApp,
        "Music" to Icons.Outlined.MusicNote,
        "Remind" to Icons.Outlined.NotificationsActive,
        "Web" to Icons.Outlined.Language,
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp)) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().aspectRatio(1f).clickable(enabled = !opened) { open() },
                contentAlignment = Alignment.Center
            ) {
                val radius = minOf(maxWidth, maxHeight) * 0.385f
                val radiusPx = with(LocalDensity.current) { radius.toPx() }
                Canvas(Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val glowRadius = minOf(size.width, size.height) * (0.46f + openProgress.value * 0.12f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF6FE7FF).copy(alpha = 0.24f * breathe),
                                Color(0xFF7C6BFF).copy(alpha = 0.14f * breathe),
                                Color.Transparent
                            ),
                            center = center,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = center
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.10f),
                        radius = radius.toPx(),
                        center = center,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = radius.toPx() * 0.72f,
                        center = center,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                    )
                }
                abilities.forEachIndexed { index, (label, icon) ->
                    val angle = Math.toRadians((index * 360.0 / abilities.size + orbit).toDouble())
                    val distance = radiusPx * (1f - openProgress.value * 0.28f)
                    Box(
                        Modifier.align(Alignment.Center).graphicsLayer {
                            translationX = cos(angle).toFloat() * distance
                            translationY = sin(angle).toFloat() * distance
                            alpha = (1f - openProgress.value * 0.55f) * if (opened) 0.62f else 0.92f
                            scaleX = 1f - openProgress.value * 0.15f
                            scaleY = 1f - openProgress.value * 0.15f
                        }
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.055f))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = label, tint = Ice.copy(alpha = 0.88f), modifier = Modifier.size(18.dp))
                    }
                }
                Box(
                    Modifier
                        .size(126.dp)
                        .graphicsLayer {
                            val scale = 1f + openProgress.value * 0.22f
                            scaleX = scale * breathe
                            scaleY = scale * breathe
                        }
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(Color.White, Color(0xFFBFE9FF), Color(0xFF6B8CFF), Color(0xFF281A68))
                            )
                        )
                        .border(1.5.dp, Color.White.copy(alpha = 0.72f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(106.dp).clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = 0.30f), Color.Transparent, Color.Black.copy(alpha = 0.20f))
                                )
                            )
                    )
                    KayaLotus(Modifier.size(58.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            if (!opened) {
                Text(
                    "Kaya ko kholne ke liye tap karo",
                    color = Mist,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            } else {
                AnimatedVisibility(visible = opened, enter = fadeIn(tween(450)) + slideInHorizontally(tween(450)) { -18 }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Hi, main Kaya hoon.",
                            color = Ink,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Tumhare phone par jo bolo, main kar sakti hoon — call, message, apps aur bahut kuch, bahut fast.",
                            color = Mist,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().height(76.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AnimatedVisibility(visible = opened, enter = fadeIn(tween(400)) + slideInHorizontally(tween(400)) { 22 }) {
                KayaOnboardingPill("Aage badho", onClick = onNext)
            }
        }
    }
}

@Composable
private fun KeyPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val secrets = remember { SecureSecretStore(context) }
    var key by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Apni AI chaabi jodo", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Kaya ka dimaag Google Gemini se chalta hai. Uski ek muft API key chahiye — 2 minute ka kaam.",
            color = Mist, fontSize = 15.sp, lineHeight = 21.sp
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                "\"Free key lo\" dabao — Google AI Studio khulega.",
                "Apne Google account se sign in karo.",
                "\"Create API key\" dabao, koi bhi project chuno, phir \"Copy\" dabao.",
                "KayAI me wapas aao aur \"Paste karo\" dabao."
            ).forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(28.dp).background(Gold.copy(alpha = 0.15f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Text("${i + 1}", color = Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    Text(step, color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
        OutlinedButton(
            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink)
        ) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("Free key lo")
        }
        KayaTextField(
            value = key,
            onValueChange = { key = it },
            label = "Apni key yahan daalo",
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        OutlinedButton(
            onClick = {
                val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                key = clip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink)
        ) {
            Icon(Icons.Outlined.VpnKey, null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("Paste karo")
        }
        Text("Key free hai. Ye Android Keystore se encrypted hokar sirf tumhare phone me rehti hai.", color = Mist, fontSize = 12.sp)
        saveError?.let { Text(it, color = Color(0xFFFF8E9B), fontSize = 13.sp) }
        KayaOnboardingPill(
            text = "Save karke aage badho",
            enabled = key.trim().length > 20,
            onClick = {
                runCatching { secrets.put("gemini.api_key", key.trim()) }
                    .onSuccess { saveError = null; onDone() }
                    .onFailure { saveError = "Key save nahi hui: ${it.message ?: "storage error"}. Dobara try karo." }
            }
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            TextButton(onClick = onDone) { Text("Maine key pehle hi daal di hai", color = Mist, fontSize = 13.sp) }
            TextButton(onClick = onDone) { Text("Abhi skip karo", color = Mist, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val perms = remember { runtimePerms() }
    var tick by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Ab main tumhe sun sakti hoon", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Ye permissions main sirf tumhari madad ke liye maang rahi hoon — call, message, alarm aur gaane sambhalne ke liye. " +
                "Ek tap me Android sab pooch lega; microphone sabse zaroori hai.",
            color = Mist, fontSize = 14.sp, lineHeight = 20.sp
        )
        key(tick) {
            perms.forEach { perm ->
                PermRow(perm.title, perm.why, perm.icon, perm.names.isEmpty() || granted(context, perm)) {}
            }
        }
        val allGranted = perms.all { it.names.isEmpty() || granted(context, it) }
        KayaOnboardingPill(
            text = if (allGranted) "Aage badho" else "Permissions allow karo",
            onClick = {
                val missing = perms.filter { !granted(context, it) }.flatMap { it.names }.distinct()
                if (missing.isEmpty()) onDone() else launcher.launch(missing.toTypedArray())
            }
        )
        TextButton(onClick = onDone, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Abhi skip karo", color = Mist, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SpecialAccessPage(onDone: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var help by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val guide = remember { KayaAccessGuide.current() }
    val controlsWait = remember { KayaControlsWait() }
    var waitingForAccess by remember { mutableStateOf(false) }
    var pendingAccessReturn by remember { mutableStateOf(false) }
    var accessWaitNote by remember { mutableStateOf<String?>(null) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                tick++
                if (pendingAccessReturn) {
                    pendingAccessReturn = false
                    controlsWait.begin(KayaAccessState.uptime())
                    accessWaitNote = "Kaya access jud raha hai…"
                    waitingForAccess = true
                }
            }
        }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(waitingForAccess) {
        if (!waitingForAccess) return@LaunchedEffect
        while (waitingForAccess) {
            val now = KayaAccessState.uptime()
            val connected = KayaAccessState.isAccessibilityConnected()
            val enabled = KayaAccessState.isAccessibilityEnabled(context)
            when (controlsWait.advance(now, connected = connected || enabled, enabled = true)) {
                KayaControlsWait.Result.READY -> {
                    accessWaitNote = "Kaya access ready hai ✓"
                    waitingForAccess = false
                }
                KayaControlsWait.Result.TIMEOUT -> {
                    accessWaitNote = "Access connect nahi hua. Settings se KayaAi on karo, phir wapas aao."
                    waitingForAccess = false
                }
                KayaControlsWait.Result.ENABLE, KayaControlsWait.Result.IDLE -> waitingForAccess = false
                KayaControlsWait.Result.WAIT -> delay(200)
            }
        }
    }
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val battery = pm.isIgnoringBatteryOptimizations(context.packageName)
    val overlay = Settings.canDrawOverlays(context)
    val listener = NotificationEventStore.isAccessEnabled(context)
    val accessibility = KayaAccessState.isAccessibilityEnabled(context)
    fun open(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(direct) }.isSuccess
        if (!ok) open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
    fun startAccessibilityWait() {
        pendingAccessReturn = true
        accessWaitNote = "Settings me KayaAi ka switch on karke wapas aao."
    }
    val pkg = Uri.parse("package:${context.packageName}")
    key(tick) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Aakhri kadam: Kaya ko phone chalane do", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Battery optimisation band rakhna zaroori hai — isi se screen off hone par KayaAI chup nahi hoti. " +
                    "Baaki access optional hain, par inhi se wo tumhare liye apps khol sakti hai.",
                color = Mist, fontSize = 14.sp, lineHeight = 20.sp
            )
            PermRow(
                "Battery — optimisation band",
                "Zaroori hai. Tap karo; Allow dialog na aaye to list me KayaAI dhundo aur 'Unrestricted' chuno.",
                Icons.Outlined.BatteryChargingFull, battery
            ) { openBatterySettings() }
            PermRow(
                "Dusre apps ke upar dikhna",
                "Taaki uska orb tum jo bhi kar rahe ho uske upar tair sake.",
                Icons.Outlined.Layers, overlay
            ) { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
            PermRow(
                "Notification access",
                "Android Notification Access optional hai. Kaya ke Phone Agent me alag se Notification activity tracking ON karne par hi app name, category aur time save honge; ye OFF by default hai. Message text, OTP ya image read/store nahi hoti. Per-app aur category filters available hain.",
                Icons.Outlined.NotificationsActive, listener
            ) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            PermRow(
                "Accessibility service",
                guide.hint(),
                Icons.Outlined.Accessibility, accessibility
            ) {
                startAccessibilityWait()
                KayaAccessState.openAccessibilitySettings(context)
            }
            Surface(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.05f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Path: ${guide.pathLabel()}", color = Ice, fontSize = 12.sp)
                    accessWaitNote?.let { note ->
                        Text(note, color = Gold, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Surface(Modifier.fillMaxWidth().clickable { help = !help }, shape = RoundedCornerShape(20.dp), color = Color.White.copy(alpha = 0.05f),
                border = BorderStroke(1.dp, Gold.copy(alpha = 0.35f))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lightbulb, null, tint = Gold, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(10.dp))
                        Text("Switch grey dikh raha hai?", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    Text("App info → ⋮ (upar right) → Allow restricted settings, phir dobara try karo.", color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
                    if (help) {
                        Text("Android 13+ me APK se install kiye app ke liye Accessibility aur Notification access pehle band rehte hain.", color = Mist, fontSize = 13.sp, lineHeight = 18.sp)
                        OutlinedButton(
                            onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) },
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink)
                        ) { Text("App info kholo") }
                    } else {
                        Text("Kaise theek karein ▾", color = Ice, fontSize = 13.sp)
                    }
                }
            }
            Text(
                "\"Baaki hai\" wali row par tap karo, uski system screen khulegi — kaam hone par yahan wapas aao. Inme se koi bhi baad me Settings me badal sakte ho.",
                color = Mist, fontSize = 12.sp, lineHeight = 17.sp
            )
            KayaOnboardingPill("Ho gaya", onClick = onDone)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PermRow(title: String, why: String, icon: ImageVector, done: Boolean, onClick: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(enabled = !done, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = Color.White.copy(alpha = 0.05f),
        border = BorderStroke(1.dp, (if (done) Gold else Mist).copy(alpha = 0.32f)),
    ) {
        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(Gold.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Gold, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(why, color = Mist, fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (done) {
                Icon(Icons.Outlined.Check, "Ho gaya", tint = Gold, modifier = Modifier.size(21.dp))
            } else {
                Text(
                    "Baaki hai",
                    color = Gold,
                    fontSize = 11.sp,
                    modifier = Modifier.background(Gold.copy(alpha = 0.12f), RoundedCornerShape(14.dp)).padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
    }
}
