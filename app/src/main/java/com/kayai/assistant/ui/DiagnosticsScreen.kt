package com.kayai.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaSectionHeader
import com.kayai.assistant.KayaTopBar
import com.kayai.assistant.ai.KayaScreenTaskState
import com.kayai.assistant.core.KayaCapabilityRegistry

/** Phase 11 Diagnostics & Action History: live capability state + redacted task audit. */
@Composable
internal fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val capabilities = KayaCapabilityRegistry.snapshot(context)
    val task by KayaScreenTaskState.state.collectAsState()

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        KayaTopBar(title = "Diagnostics", subtitle = "Capabilities & redacted action history", onBack = onBack)

        val offline = com.kayai.assistant.core.KayaOfflineStatus.snapshot(context)
        val provider = com.kayai.assistant.ai.AiProvider.fromId(
            context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                .getString("provider_id", "gemini")
        )
        val keyName = if (provider == com.kayai.assistant.ai.AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
        val configured = runCatching {
            com.kayai.assistant.security.SecureSecretStore(context).contains(keyName)
        }.getOrDefault(false)
        KayaSectionHeader("Provider & Network", "Capability-aware cloud routing")
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Network: ${if (offline.online) "Online" else "Offline"}", color = if (offline.online) Color(0xFF4BE3A4) else Color(0xFFFFB35C), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text("Selected: ${provider.title} (${provider.costTier}) • Key: ${if (configured) "saved" else "not saved"}",
                    color = colors.onSurface, fontSize = 12.sp)
                Text("Vision: ${if (provider.supportsVision) "yes" else "no"} • Tools: ${if (provider.supportsTools) "yes" else "no"} • Streaming: ${if (provider.supportsStreaming) "yes" else "no"}",
                    color = colors.onSurfaceVariant, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                Text("Offline: ${offline.offlineAvailable.take(3).joinToString(" • ")}", color = colors.onSurfaceVariant, fontSize = 11.sp)
                Text("Needs network: ${offline.needsNetwork.take(3).joinToString(" • ")}", color = colors.onSurfaceVariant, fontSize = 11.sp)
            }
        }

        KayaSectionHeader("Device Capabilities", "Live status of KayaAi's execution layer")
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                capabilities.forEach { cap ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(10.dp).clip(CircleShape)
                                .background(if (cap.available) Color(0xFF4BE3A4) else Color(0xFFFF8A8A))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cap.capability.name.replace('_', ' '), color = colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(cap.detail, color = colors.onSurfaceVariant, fontSize = 11.sp)
                        }
                        Icon(
                            if (cap.available) Icons.Outlined.CheckCircle else Icons.Outlined.Close,
                            null,
                            tint = if (cap.available) Color(0xFF4BE3A4) else Color(0xFFFF8A8A),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        KayaSectionHeader("Task State", "Authoritative control plane")
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text("Status: ${task.status}", color = if (task.isActive) colors.primary else colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (task.task.isNotBlank()) {
                    Text("Task: ${task.task.take(140)}", color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
                if (task.taskId.isNotBlank()) {
                    Text("ID: ${task.taskId}", color = colors.onSurfaceVariant, fontSize = 10.5.sp)
                }
                Text("Step: ${task.stepIndex}/${task.stepCount} • ${task.step.take(100)}", color = colors.onSurfaceVariant, fontSize = 11.sp)
                if (task.isActive) {
                    TextButton(onClick = {
                        KayaScreenTaskState.cancel()
                        KayaScreenTaskState.persist(context)
                    }) { Text("Stop active task", color = colors.error) }
                }
            }
        }

        val todos = com.kayai.assistant.ai.KayaTaskTodoState.snapshot()
        if (todos.isNotEmpty()) {
            val plan = com.kayai.assistant.core.KayaPlanGuard.planFromTodo(task.task, todos)
            val validation = com.kayai.assistant.core.KayaPlanGuard.validate(plan, capabilities)
            KayaSectionHeader("Structured Plan", "${plan.steps.size} steps • risk: ${if (plan.needsConfirmation) "confirmation required" else "bounded"}")
            GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    if (!validation.ok) {
                        Text(
                            "Precondition issues: ${validation.reasons.joinToString("; ").take(200)}",
                            color = colors.error, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    plan.steps.forEach { s ->
                        Text(
                            "${s.index}. ${s.target.take(90)}  [${s.risk.name}]",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                        Spacer(Modifier.height(3.dp))
                    }
                }
            }
        }

        KayaSectionHeader("Action History", "Redacted, last ${task.audit.size} entries")
        GlassCard(Modifier.fillMaxWidth(), corner = 24.dp) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                if (task.audit.isEmpty()) {
                    Text("Abhi koi task audit entry nahi hai.", color = colors.onSurfaceVariant, fontSize = 12.sp)
                } else {
                    task.audit.asReversed().forEach { line ->
                        Text("• ${line.take(180)}", color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
                        Spacer(Modifier.height(3.dp))
                    }
                    TextButton(onClick = {
                        KayaScreenTaskState.clear()
                        KayaScreenTaskState.persist(context)
                    }) { Text("Clear history") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
