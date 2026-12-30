package com.kayai.assistant.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.*

/** Floating liquid-glass bottom dock with 5 tabs and a glowing active pill. */
@Composable
internal fun KayaBottomDock(selected: Destination, onSelect: (Destination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
        GlassCard(Modifier.fillMaxWidth(), corner = KayaRadii.dock, strong = true) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Destination.entries.forEach { item ->
                    val isSelected = selected == item
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) colors.primary.copy(alpha = 0.24f) else Color.Transparent,
                        label = "dockBg"
                    )
                    val itemShape = RoundedCornerShape(24.dp)
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(itemShape)
                            .background(bg)
                            .then(
                                if (isSelected) Modifier
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                colors.primary.copy(alpha = if (palette.isDark) 0.34f else 0.20f),
                                                colors.primary.copy(alpha = if (palette.isDark) 0.14f else 0.08f)
                                            )
                                        )
                                    )
                                    .background(palette.topSheen)
                                    .border(BorderStroke(1.dp, palette.specularRim), itemShape)
                                else Modifier
                            )
                            .clickable { onSelect(item) }
                            .padding(horizontal = 3.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            item.icon,
                            item.label,
                            modifier = Modifier.size(22.dp),
                            tint = if (isSelected) colors.primary else colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            item.label,
                            color = if (isSelected) colors.primary else colors.onSurfaceVariant,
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
