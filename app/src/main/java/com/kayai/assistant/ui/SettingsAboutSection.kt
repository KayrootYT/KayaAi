package com.kayai.assistant.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.guardian.VoiceGuardianSettings
import com.kayai.assistant.*

@Composable
internal fun SettingsAboutSection(bodyStatus: com.kayai.assistant.ai.KayaBodyStatus?) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
        // ---- Device Health entry ----
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KayaIconBadge(Icons.Outlined.Tune, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Device Health & Apps", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("CPU, RAM, battery, storage, network, installed apps aur diagnostics", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                }
                Button(onClick = {
                    context.startActivity(android.content.Intent(context, com.kayai.assistant.device.KayaDeviceDashboardActivity::class.java))
                }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Device Dashboard Kholo") }
            }
        }

        // ---- Kaya Body System (brain connected senses dashboard) ----
        KayaSectionHeader("Kaya Body System", "Brain se saare hisse connected — kaan, zubaan, yaad, aankh, internet")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val status = bodyStatus
                if (status == null) {
                    Text("Body status load ho raha hai…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                } else {
                    val rows = listOf(
                        "Sunaai (kaan)" to status.hearing,
                        "Awaaz (zubaan)" to status.voice,
                        "Yaad (dimaag)" to status.memory,
                        "Hunar (skills)" to status.skills,
                        "Aankhein (screen)" to status.vision,
                        "Internet" to status.web,
                        "Floating orb" to status.orb,
                    )
                    rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(label, Modifier.weight(0.32f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
                            Text(value, Modifier.weight(0.68f), style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                        }
                    }
                }
            }
        }

        // ---- Voice Guardian ----
        KayaSectionHeader("Voice Guardian", "Sirf aapki awaaz pehchaanne wala on-device lock")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                VoiceGuardianSettings()
            }
        }

        // ---- Privacy & About ----
        KayaSectionHeader("Privacy & About", "KayaAI kaise kaam karta hai")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Lock, listOf(Color(0xFF7F8CFF), Color(0xFF4C6BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Privacy", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Aapka data aapke phone par", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
                Text(
                    "Chat history and manually added memory notes are stored locally. API keys use Android Keystore encryption. Wake-word listening is opt-in, uses a visible microphone foreground-service notification, and can be stopped at any time. Live speech uses Kaya's own on-device VAD and trained CTC model by default. After a wake phrase, recognized commands are handled locally when supported or sent to your selected AI provider for a reply. Web search (DuckDuckGo) is used only when you ask for latest/research info, and its sources are shown in chat.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 17.sp
                )
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Info, listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("About KayaAI", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Version 1.0 • Himalayan glass edition", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaLotus(Modifier.size(28.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
}
