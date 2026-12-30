package com.kayai.assistant.voicestudio

import androidx.compose.ui.graphics.Brush

import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.voice.KayaModelStore
import com.kayai.assistant.voice.LocalVoiceLearningStore
import com.kayai.assistant.*

@Composable
internal fun VoiceDashboardTab(
    samples: List<LocalVoiceLearningStore.Sample>,
    models: List<KayaModelStore.ModelInfo>,
    onNavigate: (StudioTab) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val labeled = samples.count { it.transcript.isNotBlank() }
    val trainedModels = models.count { it.isTrained }
    val activeModel = models.firstOrNull { it.isActive }
    val totalSizeMb = samples.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
    val totalSamples = samples.size.coerceAtLeast(1)
    val readyFraction = ((labeled.toFloat() / totalSamples) * 0.6f + (if (trainedModels > 0) 0.4f else 0f)).coerceIn(0f, 1f)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---- Engine Status hero card ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Engine Status", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Engine: Kaya Offline (VAD + STT + TTS)",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    KayaStatusDot(
                        text = if (trainedModels > 0) "Offline Ready" else "Offline Model Not Trained",
                        color = if (trainedModels > 0) colors.tertiary else colors.primary
                    )
                }
                // Engine waveform visual
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(Color(0xFF1D6BFF).copy(alpha = 0.36f), Color(0xFF7C4DFF).copy(alpha = 0.30f))
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaVoiceOrb(size = 62.dp, iconSize = 20.dp, active = true)
                        Spacer(Modifier.size(12.dp))
                        Column(Modifier.weight(1f)) {
                            KayaWaveform(
                                modifier = Modifier.fillMaxWidth().height(30.dp),
                                barCount = 20
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (trainedModels > 0) "Kaya ka apna model active hai — Live Voice mein test karo."
                                else "Offline model training optional hai. Abhi Google Cloud STT chala sakte ho.",
                                color = colors.onSurface,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KayaTag("Hindi", colors.primary)
                    KayaTag("Hinglish", colors.secondary)
                    KayaTag("English", colors.tertiary)
                }
                if (trainedModels == 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            com.kayai.assistant.voice.KayaSttBackend.write(context, com.kayai.assistant.voice.KayaSttBackend.CLOUD)
                            onNavigate(StudioTab.ONLINE_MODELS)
                        }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Use Cloud Now") }
                        OutlinedButton(onClick = { onNavigate(StudioTab.TRAIN) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Train Offline") }
                    }
                }
            }
        }

        // ---- Quick Actions ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Quick Actions", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickStudioAction(
                        "Add Audio / Video", Icons.Outlined.AudioFile,
                        listOf(Color(0xFF4FD8FF), Color(0xFF4C8DFF)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAINING_DATA) }
                    QuickStudioAction(
                        "Record Sample", Icons.Outlined.Mic,
                        listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAINING_DATA) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickStudioAction(
                        "Manage Dataset", Icons.Outlined.Layers,
                        listOf(Color(0xFF8F7BFF), Color(0xFFC36BFF)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.DATASET) }
                    QuickStudioAction(
                        "Start Training", Icons.Outlined.ModelTraining,
                        listOf(Color(0xFFFFB35C), Color(0xFFF0709B)),
                        Modifier.weight(1f)
                    ) { onNavigate(StudioTab.TRAIN) }
                }
            }
        }

        // ---- Your Progress ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your Progress", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "$labeled labeled • $trainedModels trained • ${"%.1f".format(Locale.US, totalSizeMb)} MB",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        "${(readyFraction * 100).toInt()}%",
                        color = colors.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                }
                LinearProgressIndicator(
                    progress = { readyFraction },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                    color = colors.primary,
                    trackColor = colors.onSurface.copy(alpha = 0.10f)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricBox("Labeled", "$labeled / ${samples.size}", colors.primary, Modifier.weight(1f))
                    MetricBox("Trained", "$trainedModels", colors.secondary, Modifier.weight(1f))
                    MetricBox("Active", activeModel?.id?.take(8) ?: "None", colors.tertiary, Modifier.weight(1f))
                }
                Text(
                    "Kaya bina kisi third-party pretrained model ke tumhare local recordings & audio/video corpus se apna CTC acoustic model train karta hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}


@Composable
internal fun QuickStudioAction(
    label: String,
    icon: ImageVector,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KayaIconBadge(icon = icon, colors = colors, size = 36.dp, iconSize = 17.dp)
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}
