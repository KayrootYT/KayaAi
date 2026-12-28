package com.kayai.assistant

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.kayai.assistant.notifications.NotificationEventStore
import com.kayai.assistant.security.SecureSecretStore
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val Gold = Color(0xFFFFC46B)
private val Ice = Color(0xFF6FE7FF)
private val Ink = Color(0xFFEAF2FF)
private val Mist = Color(0xFF93A0BD)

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

@Composable
internal fun KayAiFirstRunTutorial(onFinished: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    val stars = remember { List(90) { Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 2f + 0.6f) } }
    fun finish() {
        context.getSharedPreferences("kayai_onboarding", Context.MODE_PRIVATE).edit().putBoolean("complete", true).putInt("version", 3).apply()
        onFinished()
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF05102A).copy(alpha = 0.74f), Color(0xFF0B2452).copy(alpha = 0.58f), Color(0xFF040C1E).copy(alpha = 0.82f))))) {
        Canvas(Modifier.fillMaxSize()) {
            stars.forEach { (x, y, r) -> drawCircle(Color.White.copy(alpha = 0.15f + r / 4f), r, Offset(x * size.width, y * size.height)) }
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 16.dp)) {
            if (page < 3) TextButton(onClick = { finish() }) { Text("Chhodo", color = Mist) } else Spacer(Modifier.height(48.dp))
            Box(Modifier.weight(1f)) {
                when (page) {
                    0 -> IntroPage()
                    1 -> KeyPage(onDone = { page = 2 })
                    2 -> PermissionPage(onDone = { page = 3 })
                    else -> SpecialAccessPage()
                }
            }
            if (page == 0 || page == 3) {
                KayaGradientButton(
                    text = if (page == 0) "Shuru karein" else "Ho gaya",
                    onClick = { if (page == 0) page = 1 else finish() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.Center) {
                repeat(4) { Box(Modifier.padding(4.dp).size(if (it == page) 10.dp else 7.dp).background(if (it == page) Gold else Mist.copy(alpha = 0.5f), CircleShape)) }
            }
        }
    }
}

@Composable
private fun IntroPage() {
    val abilities = listOf("Call" to Icons.Outlined.Call, "WhatsApp" to Icons.AutoMirrored.Outlined.Chat, "YouTube" to Icons.Outlined.PlayCircle,
        "Alarm" to Icons.Outlined.Alarm, "Phone chalana" to Icons.Outlined.TouchApp, "Gaane" to Icons.Outlined.MusicNote, "Yaad dilana" to Icons.Outlined.Notifications)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val radius = maxWidth * 0.36f
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Brush.radialGradient(listOf(Ice.copy(alpha = 0.55f), Color.Transparent)), size.minDimension * 0.28f)
                drawCircle(Color.White, size.minDimension * 0.035f)
            }
            abilities.forEachIndexed { i, (label, icon) ->
                val a = Math.toRadians(i * 360.0 / abilities.size - 90)
                Column(
                    Modifier.align(Alignment.Center).offset(radius * cos(a).toFloat(), radius * sin(a).toFloat()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(46.dp).background(Color.White.copy(alpha = 0.06f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = Ice.copy(alpha = 0.8f))
                    }
                    Text(label, color = Mist, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Bas ek baat, aur kaam ho jaye.", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Text("KayAI tumhare phone par call, message, alarm aur gaane sambhalti hai.", color = Mist, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun KeyPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val secrets = remember { SecureSecretStore(context) }
    var key by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ab mera dimaag jodte hain: Google Gemini. Uski ek muft chaabi chahiye.", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        listOf("Neeche \"Free key lo\" dabao. Google AI Studio khulega.", "Apne Google account se sign in karo.",
            "\"Create API key\" dabao, koi bhi project chuno, phir \"Copy\" dabao.", "KayAI me wapas aao aur \"Paste karo\" dabao.")
            .forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(30.dp).background(Gold.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) { Text("${i + 1}", color = Gold) }
                    Text(step, color = Mist, fontSize = 15.sp)
                }
            }
        OutlinedButton(
            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) },
            Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        ) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null); Spacer(Modifier.width(8.dp)); Text("Free key lo") }
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), placeholder = { Text("Apni key yahan daalo") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        OutlinedButton(onClick = {
            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            key = clip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) { Icon(Icons.Outlined.VpnKey, null); Spacer(Modifier.width(8.dp)); Text("Paste karo") }
        Text("Key free hai. Ye encrypted rehti hai aur sirf tumhare phone me use hoti hai.", color = Mist, fontSize = 13.sp)
        saveError?.let { Text(it, color = Color(0xFFFF8E9B), fontSize = 13.sp) }
        Button(onClick = {
            val cleanKey = key.trim()
            runCatching { secrets.put("gemini.api_key", cleanKey) }
                .onSuccess { saveError = null; onDone() }
                .onFailure { saveError = "Key save nahi hui: ${it.message ?: "storage error"}. Dobara try karo." }
        }, Modifier.fillMaxWidth().height(52.dp),
            enabled = key.trim().length > 20, shape = RoundedCornerShape(26.dp)) { Text("Save karke aage badho") }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            TextButton(onClick = onDone) { Text("Maine key pehle hi daal di hai", color = Mist, fontSize = 13.sp) }
            TextButton(onClick = onDone) { Text("Abhi skip karo", color = Mist, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun PermissionPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val perms = remember { runtimePerms() }
    var tick by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Shukriya. Ab main tumhe sun sakti hoon.", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("Ye sab main sirf tumhari madad ke liye maang rahi hoon: tumhare call, message, alarm aur gaane sambhalne ke liye. " +
            "Ek tap — Android ek ek karke sab poochega. Sirf microphone zaroori hai, baaki se wo kaam ki banti hai.", color = Mist, fontSize = 14.sp)
        key(tick) { perms.forEach { PermRow(it.title, it.why, it.icon, it.names.isEmpty() || granted(context, it)) {} } }
        Button(onClick = {
            val missing = perms.filter { !granted(context, it) }.flatMap { it.names }.distinct()
            if (missing.isEmpty()) onDone() else launcher.launch(missing.toTypedArray())
        }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(27.dp)) {
            Text(if (perms.all { it.names.isEmpty() || granted(context, it) }) "Aage badho" else "Sab allow karo")
        }
        TextButton(onClick = onDone, Modifier.align(Alignment.CenterHorizontally)) { Text("Aage badho", color = Mist) }
    }
}

@Composable
private fun SpecialAccessPage() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var help by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val battery = pm.isIgnoringBatteryOptimizations(context.packageName)
    val overlay = Settings.canDrawOverlays(context)
    val listener = NotificationEventStore.isAccessEnabled(context)
    val accessibility = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?.contains(context.packageName + "/", ignoreCase = true) == true
    fun open(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun openBatterySettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(direct) }.isSuccess
        if (!ok) open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
    val pkg = Uri.parse("package:${context.packageName}")
    key(tick) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Aakhri kadam. Ye switch on karoge, to main tumhare phone pe khud kaam kar paungi.", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text("Battery optimisation band rakhna zaroori hai — isi se screen off hone par KayAI chup nahi hoti. Baaki optional hain par unse wo kahin zyada kaam ki ho jaati hai.", color = Mist, fontSize = 14.sp)
            PermRow("Battery — optimisation band", "Zaroori hai. Tap karo; Allow dialog na aaye to list mein KayAI dhundo aur 'Unrestricted' chuno.",
                Icons.Outlined.BatteryChargingFull, battery) { openBatterySettings() }
            PermRow("Dusre apps ke upar dikhna", "Taaki uska orb tum jo bhi kar rahe ho uske upar tair sake.", Icons.Outlined.Layers, overlay) {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
            }
            PermRow("Notification access", "WhatsApp messages padhne aur kaun call kar raha hai ye jaanne ke liye. List me \"KayAI\" on karo.",
                Icons.Outlined.NotificationsActive, listener) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            PermRow("Accessibility service", "Taaki wo apps khol sake, tap kar sake aur tumhare liye screen padh sake. List me \"KayAI\" on karo.",
                Icons.Outlined.Accessibility, accessibility) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            Surface(Modifier.fillMaxWidth().clickable { help = !help }, shape = RoundedCornerShape(22.dp), color = Color.White.copy(alpha = 0.05f),
                border = BorderStroke(1.dp, Gold.copy(alpha = 0.4f))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lightbulb, null, tint = Gold); Spacer(Modifier.width(12.dp))
                        Text("Switch grey dikh raha hai?", color = Ink, fontWeight = FontWeight.SemiBold)
                    }
                    Text("App info → ⋮ (upar right) → Allow restricted settings, phir dobara try karo.", color = Mist, fontSize = 13.sp)
                    if (help) {
                        Text("Android 13+ me APK se install kiye app ke liye Accessibility aur Notification access pehle band rehte hain.", color = Mist, fontSize = 13.sp)
                        OutlinedButton(onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }) { Text("App info kholo") }
                    } else Text("Kaise theek karein ▾", color = Ice, fontSize = 13.sp)
                }
            }
            Text("\"Baaki hai\" wali row par tap karo, uski system screen khulegi — kaam hone par yahan wapas aao. Inme se koi bhi baad me Settings me badal sakte ho.", color = Mist, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PermRow(title: String, why: String, icon: ImageVector, done: Boolean, onClick: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().clickable(enabled = !done, onClick = onClick), shape = RoundedCornerShape(22.dp),
        color = Color.White.copy(alpha = 0.05f), border = BorderStroke(1.dp, (if (done) Gold else Mist).copy(alpha = 0.35f)),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(Gold.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Gold) }
            Column(Modifier.weight(1f)) {
                Text(title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(why, color = Mist, fontSize = 13.sp)
            }
            if (done) Icon(Icons.Outlined.Check, "Ho gaya", tint = Gold)
            else Text("Baaki hai", color = Gold, fontSize = 12.sp, modifier = Modifier.background(Gold.copy(alpha = 0.12f), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
