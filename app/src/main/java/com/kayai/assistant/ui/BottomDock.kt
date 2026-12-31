package com.kayai.assistant.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.*

/** iOS-style floating glass dock with a sliding active pill and spring press feedback. */
@Composable
internal fun KayaBottomDock(selected: Destination, onSelect: (Destination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    val slide by animateFloatAsState(selected.ordinal.toFloat(), IosSpring, label = "dockSlide")
    val tabShape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = KayaRadii.dock, strong = true) {
            Box(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 6.dp, vertical = 5.dp)) {
                // Sliding iOS-like selection pill glides from tab to tab.
                Box(
                    Modifier
                        .fillMaxWidth(1f / Destination.entries.size)
                        .fillMaxHeight()
                        .graphicsLayer { translationX = size.width * slide }
                        .clip(tabShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.primary.copy(alpha = if (palette.isDark) 0.34f else 0.22f),
                                    colors.primary.copy(alpha = if (palette.isDark) 0.14f else 0.08f)
                                )
                            )
                        )
                        .background(palette.topSheen)
                        .border(BorderStroke(1.dp, palette.specularRim), tabShape)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Destination.entries.forEach { item ->
                        val isSelected = selected == item
                        val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .iosPressFeedback(scale = 0.93f)
                                .clickable { onSelect(item) }
                                .padding(horizontal = 3.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(item.icon, item.label, modifier = Modifier.size(22.dp), tint = tint)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                item.label,
                                color = tint,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
