package com.kayai.assistant

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.voice.KayaVoiceState
import com.kayai.orb.KayaOrbView

/**
 * VoisLabs-style character picker: round circular portraits in a horizontal strip,
 * name + gender below, selected character with a glowing accent ring and check badge.
 * Characters are Kaya's own original procedural avatars (no copied portraits).
 */
@Composable
internal fun KayaCharacterPicker() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var selected by remember { mutableStateOf(KayaAvatarCharacterPref.read(context)) }
    val orbPrefs = remember(context) {
        context.getSharedPreferences("kayai_voice_studio", android.content.Context.MODE_PRIVATE)
    }
    var orbShape by remember { mutableIntStateOf(orbPrefs.getInt("orb_shape", KayaOrbView.ORB)) }
    var orbLogo by remember { mutableIntStateOf(orbPrefs.getInt("orb_logo", KayaOrbView.WAVE_K)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("AI Character", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Apna assistant character chuno — gol portrait par tap karo. Apex holographic particle avatar hai; Kaya (Female), Kabir (Male) aur Kaya Orb bhi ready hain.",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            KayaAvatarCharacter.entries.forEach { character ->
                val isSelected = selected == character
                val motionEnabled = LocalKayaMotionEnabled.current
                val scale by animateFloatAsState(
                    targetValue = if (isSelected && motionEnabled) 1.06f else 1f,
                    label = "character-scale",
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                        .clickable {
                            selected = character
                            KayaAvatarCharacterPref.write(context, character)
                        }
                        .padding(6.dp),
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Box(
                            Modifier
                                .size(76.dp)
                                .scale(scale)
                                .clip(CircleShape)
                                .background(Color(0xFF0B1D3F))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) colors.primary else colors.outline.copy(alpha = 0.5f),
                                    shape = CircleShape,
                                ),
                        ) {
                            if (character == KayaAvatarCharacter.APEX) {
                                KayaApexAvatar(
                                    state = KayaVoiceState.IDLE,
                                    level = 0.15f,
                                    modifier = Modifier.fillMaxSize(),
                                    interactive = false,
                                    showHud = false,
                                    showCaption = false,
                                )
                            } else if (character == KayaAvatarCharacter.ORB) {
                                KayaOrbAvatar(
                                    shape = orbShape,
                                    logo = orbLogo,
                                    modifier = Modifier.fillMaxSize(),
                                    interactive = false,
                                )
                            } else {
                                KayaHologramAvatar(
                                    state = KayaVoiceState.IDLE,
                                    level = 0.15f,
                                    accent = Color(0xFF6FE7FF),
                                    modifier = Modifier.fillMaxSize(),
                                    male = character == KayaAvatarCharacter.MALE,
                                )
                            }
                        }
                        if (isSelected) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(colors.primary)
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            ) {
                                Text("✓", color = colors.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(
                        character.label,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                    )
                    Text(
                        character.gender,
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
            }
        }
        if (selected == KayaAvatarCharacter.ORB) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Orb shape", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        label = "Orb", accent = Color(0xFF35C8FF), active = orbShape == KayaOrbView.ORB,
                        onClick = {
                            orbShape = KayaOrbView.ORB
                            orbPrefs.edit().putInt("orb_shape", KayaOrbView.ORB).apply()
                        }
                    )
                    GlassPill(
                        label = "Squircle", accent = Color(0xFF9B7BFF), active = orbShape == KayaOrbView.SQUIRCLE,
                        onClick = {
                            orbShape = KayaOrbView.SQUIRCLE
                            orbPrefs.edit().putInt("orb_shape", KayaOrbView.SQUIRCLE).apply()
                        }
                    )
                    GlassPill(
                        label = "Drop", accent = Color(0xFF4CE3B2), active = orbShape == KayaOrbView.DROP,
                        onClick = {
                            orbShape = KayaOrbView.DROP
                            orbPrefs.edit().putInt("orb_shape", KayaOrbView.DROP).apply()
                        }
                    )
                }
                Text(
                    "Idle me yahi logo rahega. Live voice par mood ke hisaab se logo badlega: sunne par Voice, sochne par Orbit, bolkar batane par Wave K.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Orb logo", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        label = "Wave K", accent = Color(0xFF35C8FF), active = orbLogo == KayaOrbView.WAVE_K,
                        onClick = {
                            orbLogo = KayaOrbView.WAVE_K
                            orbPrefs.edit().putInt("orb_logo", KayaOrbView.WAVE_K).apply()
                        }
                    )
                    GlassPill(
                        label = "Voice", accent = Color(0xFFFFB347), active = orbLogo == KayaOrbView.VOICE,
                        onClick = {
                            orbLogo = KayaOrbView.VOICE
                            orbPrefs.edit().putInt("orb_logo", KayaOrbView.VOICE).apply()
                        }
                    )
                    GlassPill(
                        label = "Orbit", accent = Color(0xFF9B7BFF), active = orbLogo == KayaOrbView.ORBIT,
                        onClick = {
                            orbLogo = KayaOrbView.ORBIT
                            orbPrefs.edit().putInt("orb_logo", KayaOrbView.ORBIT).apply()
                        }
                    )
                }
            }
        }
        Text(
            "Selected: ${selected.label} (${selected.gender}) — ${selected.tagline}. Home aur voice screen par yahi character dikhega.",
            color = colors.primary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
