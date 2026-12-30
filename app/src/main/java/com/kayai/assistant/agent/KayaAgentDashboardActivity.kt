package com.kayai.assistant.agent

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaScenicBackdrop
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.KayaTopBar
import com.kayai.assistant.KayAiAccessibilityService
import com.kayai.assistant.ai.KayaScreenTaskState
import com.kayai.assistant.ai.KayaTaskTodoState
import com.kayai.assistant.device.KayaScreenAgentPolicy
import com.kayai.assistant.device.KayaScreenCapture
import com.kayai.assistant.device.KayaScreenCaptureService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live control surface for user-approved Screen Agent sessions. */
class KayaAgentDashboardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KayaTheme(mode = "dark", blurEnabled = true) {
                KayaScenicBackdrop(Modifier.fillMaxSize()) {
                    AgentDashboardScreen(onBack = { finish() })
                }
            }
        }
    }
}

@Composable
private fun AgentDashboardScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var previewBlocked by remember { mutableStateOf(false) }
    var previewMessage by remember { mutableStateOf("Screen sharing start karne par live preview yahan dikhega.") }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(context, KayaScreenCaptureService::class.java).apply {
                action = KayaScreenCaptureService.ACTION_START
                putExtra(KayaScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(KayaScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            previewMessage = "Screen sharing active — frame load ho raha hai."
        } else {
            previewMessage = "Screen sharing permission cancel hui. Preview band hai."
        }
    }

    LaunchedEffect(Unit) {
        KayaScreenTaskState.restore(context)
        KayaTaskTodoState.restore(context)
        while (true) {
            refresh++
            val packageName = KayAiAccessibilityService.instance?.currentPackageName.orEmpty()
            val isSensitive = packageName.isNotBlank() &&
                KayaScreenAgentPolicy.isSensitiveApp(packageName)
            previewBlocked = isSensitive
            if (isSensitive) {
                preview = null
                previewMessage = "Privacy shield active — sensitive app ka preview hide hai."
            } else {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { KayaScreenCapture.captureFrame(context) }.getOrNull()
                }
                val decoded = bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                if (decoded != null) {
                    preview = decoded
                    previewMessage = "Live screen preview • user-approved screen sharing"
                } else if (preview == null) {
                    previewMessage = "Preview unavailable. Neeche Start screen sharing dabakar Android permission do."
                }
            }
            delay(1_000L)
        }
    }

    DisposableEffect(preview) {
        onDispose { preview?.let { if (!it.isRecycled) it.recycle() } }
    }

    val task = remember(refresh) { KayaScreenTaskState.snapshot() }
    val todos = remember(refresh) { KayaTaskTodoState.snapshot() }
    val history = remember(refresh) { KayaScreenAgentPolicy.history(context).take(16) }
    val taskHistory = remember(refresh) { KayaTaskHistory.list(context).take(10) }
    val activePackage = KayAiAccessibilityService.instance?.currentPackageName.orEmpty()
    val accessibilityActive = KayAiAccessibilityService.instance != null
    val progress = if (task.stepCount > 0) {
        (task.stepIndex.toFloat() / task.stepCount.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val pulse = rememberInfiniteTransition(label = "touch-indicator")
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "touch-pulse"
    )

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        KayaTopBar(
            title = "Agent Dashboard",
            subtitle = "Live preview • task control • activity timeline",
            onBack = onBack,
            trailing = { Text("KAYA • AGENT", color = Color(0xFF9FDFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        )
        OutlinedButton(
            onClick = { context.startActivity(Intent(context, KayaBrowserAgentActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp)
        ) {
            Text("Open Browser Agent")
        }
        OutlinedButton(
            onClick = { context.startActivity(Intent(context, KayaPhoneAgentActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp)
        ) {
            Text("Open Android Phone Agent")
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Live screen", color = Color.White, fontWeight = FontWeight.Bold)
                    Surface(color = if (preview != null) Color(0xFF164B45) else Color(0xFF343D51), shape = CircleShape) {
                        Text(if (preview != null) "LIVE" else "OFFLINE", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (preview != null && !previewBlocked) {
                    Image(
                        bitmap = preview!!.asImageBitmap(),
                        contentDescription = "Live shared phone screen preview",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp).clip(RoundedCornerShape(14.dp)),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Box(
                        Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0A1223)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (previewBlocked) "🔒 Sensitive app hidden" else "Screen preview waiting for permission", color = Color(0xFFAAB6D0), fontSize = 13.sp)
                    }
                }
                Text(previewMessage, color = Color(0xFFAAB6D0), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { projectionLauncher.launch(KayaScreenCapture.requestIntent(context)) }, modifier = Modifier.weight(1f)) {
                        Text("Start sharing")
                    }
                    OutlinedButton(onClick = {
                        context.startService(Intent(context, KayaScreenCaptureService::class.java).setAction(KayaScreenCaptureService.ACTION_STOP))
                        preview = null
                        previewMessage = "Screen sharing stopped."
                    }, modifier = Modifier.weight(1f)) { Text("Stop sharing") }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Current task", color = Color.White, fontWeight = FontWeight.Bold)
                    Text(task.status.uppercase(), color = when (task.status) {
                        "Running" -> Color(0xFF75E6C1)
                        "Paused" -> Color(0xFFFFD17A)
                        "Needs attention" -> Color(0xFFFF8E9B)
                        else -> Color(0xFF9FDFFF)
                    }, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text(task.task.ifBlank { "Abhi koi active screen task nahi hai." }, color = Color.White, fontSize = 14.sp)
                if (task.stepCount > 0) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF83D9FF))
                    Text("Step ${task.stepIndex} / ${task.stepCount}  •  ${(progress * 100).toInt()}%", color = Color(0xFFAAB6D0), fontSize = 11.sp)
                }
                if (task.step.isNotBlank()) Text("Now: ${task.step}", color = Color(0xFFAAB6D0), fontSize = 12.sp)
                if (task.verification.isNotBlank()) {
                    Text(task.verification, color = if (task.status == "Needs attention") Color(0xFFFFA1A8) else Color(0xFF9FDFFF), fontSize = 12.sp)
                }
                if (task.needsConfirmation) {
                    Text("Action confirmation required — approval ke bina protected action execute nahi hoga.", color = Color(0xFFFFD17A), fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.paused || task.status == "Paused") {
                        Button(onClick = { KayaScreenTaskState.resume(); KayaScreenTaskState.persist(context); refresh++ }, modifier = Modifier.weight(1f)) { Text("Resume") }
                    } else {
                        OutlinedButton(
                            onClick = { KayaScreenTaskState.pause(); KayaScreenTaskState.persist(context); refresh++ },
                            enabled = task.status == "Running",
                            modifier = Modifier.weight(1f)
                        ) { Text("Pause") }
                    }
                    OutlinedButton(
                        onClick = { KayaScreenTaskState.cancel(); KayaScreenTaskState.persist(context); refresh++ },
                        enabled = task.status == "Running" || task.status == "Paused" || task.status == "Confirmation required",
                        modifier = Modifier.weight(1f)
                    ) { Text("Stop task") }
                }
                if (task.needsConfirmation) {
                    Button(onClick = { KayaScreenTaskState.approveConfirmation(); KayaScreenTaskState.persist(context); refresh++ }, modifier = Modifier.fillMaxWidth()) {
                        Text("Approve requested step")
                    }
                }
            }
        }

        if (todos.isNotEmpty()) {
            GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Task plan", color = Color.White, fontWeight = FontWeight.Bold)
                    todos.forEach { item ->
                        val (mark, color) = when (item.status) {
                            KayaTaskTodoState.COMPLETED -> "✓" to Color(0xFF75E6C1)
                            KayaTaskTodoState.IN_PROGRESS -> "▶" to Color(0xFFFFD17A)
                            else -> "○" to Color(0xFFAAB6D0)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Text(mark, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(item.content, color = if (item.status == KayaTaskTodoState.COMPLETED) Color(0xFFAAB6D0) else Color.White, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Device & touch status", color = Color.White, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(Modifier.size(11.dp).clip(CircleShape).background(Color(0xFF69E5C0).copy(alpha = if (accessibilityActive) pulseAlpha else 0.25f)))
                    Column(Modifier.weight(1f)) {
                        Text(if (accessibilityActive) "Touch feedback service active" else "Accessibility service disconnected", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Successful taps show Kaya's cursor marker on the phone screen.", color = Color(0xFFAAB6D0), fontSize = 10.sp)
                    }
                }
                Text("Foreground app: ${activePackage.ifBlank { "Not detected" }}", color = Color(0xFFAAB6D0), fontSize = 11.sp)
                Text("Sensitive app detection hides the preview; banking/UPI apps, optional blocked apps and the safety policy still guard every action.", color = Color(0xFFAAB6D0), fontSize = 10.sp)
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Activity timeline & logs", color = Color.White, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { KayaScreenAgentPolicy.clearHistory(context); refresh++ }) { Text("Clear", color = Color(0xFF9FDFFF)) }
                }
                if (history.isEmpty()) {
                    Text("Abhi tak koi Screen Agent activity record nahi hui.", color = Color(0xFFAAB6D0), fontSize = 12.sp)
                } else {
                    history.forEach { item ->
                        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(item.optLong("at")))
                        val status = item.optString("status", "Event")
                        val detail = item.optString("step", "").ifBlank { item.optString("task", "") }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(time, color = Color(0xFF8092B2), fontSize = 10.sp)
                            Column(Modifier.weight(1f)) {
                                Text(status, color = if (status.contains("attention", true) || status.contains("fail", true)) Color(0xFFFFA1A8) else Color(0xFF83D9FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(detail, color = Color(0xFFD7E0F3), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Autonomous task history", color = Color.White, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { KayaTaskHistory.clear(context); refresh++ }) {
                        Text("Clear history", color = Color(0xFF9FDFFF))
                    }
                }
                if (taskHistory.isEmpty()) {
                    Text("Abhi tak koi autonomous task report save nahi hui.", color = Color(0xFFAAB6D0), fontSize = 12.sp)
                } else {
                    taskHistory.forEach { item ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Text(SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(item.createdAtMillis)), color = Color(0xFF8092B2), fontSize = 10.sp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(item.taskTitle, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("${item.completedSteps}/${item.totalSteps} steps • ${if (item.successful) "Complete" else "Needs attention"}",
                                    color = if (item.successful) Color(0xFF75E6C1) else Color(0xFFFFD17A), fontSize = 10.sp)
                                Text(item.summary, color = Color(0xFFAAB6D0), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
