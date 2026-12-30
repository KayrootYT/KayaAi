package com.kayai.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.kayai.assistant.*

@Composable
internal fun AppearanceModeScreen(
    themeMode: String,
    pendingBlur: Boolean,
    pendingMotion: Boolean,
    onApply: (mode: String, blur: Boolean, motion: Boolean) -> Unit,
    onBack: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var selectedMode by remember { mutableStateOf(normalizeThemeMode(themeMode)) }
    var blur by remember { mutableStateOf(pendingBlur) }
    var motion by remember { mutableStateOf(pendingMotion) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        KayaTopBar(title = "Appearance Mode", subtitle = "Apna favourite look choose karo", onBack = onBack)
        Text(
            "Light din, Dark sunset, AMOLED moonlit raat — teeno mein Himalayan background dikhega, bas roshni badlegi.",
            color = colors.onSurfaceVariant,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple("light", "Light", "Bright clean look"),
                Triple("dark", "Dark", "Sunset twilight look"),
                Triple("amoled", "AMOLED", "Moonlit raat, OLED friendly")
            ).forEach { (mode, label, desc) ->
                val selected = selectedMode == mode
                val shape = RoundedCornerShape(22.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(
                            if (selected) colors.primary.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f)
                        )
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) colors.primary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f),
                            shape
                        )
                        .clickable { selectedMode = mode }
                        .padding(7.dp)
                ) {
                    ThemePreview(mode = mode, modifier = Modifier.fillMaxWidth().height(116.dp))
                    Spacer(Modifier.height(7.dp))
                    Text(
                        label,
                        color = if (selected) colors.primary else colors.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(desc, color = colors.onSurfaceVariant, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2)
                    Spacer(Modifier.height(4.dp))
                    KayaTag(if (selected) "Selected" else "Tap", if (selected) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.Layers, listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Glass Glow Boost", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Glass cards zyada bright aur translucent dikhenge", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = blur,
                        onCheckedChange = { blur = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(horizontal = 10.dp))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF4CE3B2), Color(0xFF5FD7FF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Smooth Animations", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Orb, halo aur waveform ki halki animations", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = motion,
                        onCheckedChange = { motion = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
            }
        }
        KayaGradientButton(
            text = "Apply Theme",
            icon = Icons.Outlined.AutoAwesome,
            modifier = Modifier.fillMaxWidth(),
            onClick = { onApply(selectedMode, blur, motion) }
        )
        Text(
            "Theme turant apply ho jayega aur agle launch par bhi yaad rahega.",
            color = colors.onSurfaceVariant,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
    }
}
