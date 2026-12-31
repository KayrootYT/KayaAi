package com.kayai.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.ui.iosPressFeedback

/** Small gradient "Pro" pill used beside the KayaAI wordmark. */
@Composable
internal fun KayaProPill(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(KayaRadii.pill)
    Box(
        modifier
            .shadow(6.dp, shape, clip = false, ambientColor = Color(0xFF8C7BFF).copy(alpha = 0.45f), spotColor = Color(0xFF8C7BFF).copy(alpha = 0.45f))
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(Color(0xFF58DCFF), Color(0xFF8C7BFF), Color(0xFFD46BFF))))
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent, Color.Black.copy(alpha = 0.08f))))
            .border(1.dp, Color.White.copy(alpha = 0.50f), shape)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("Pro", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** Brand row: lotus mark + gradient KayaAI wordmark + Pro pill. */
@Composable
internal fun KayaBrandMark(
    modifier: Modifier = Modifier,
    logoSize: Int = 34,
    fontSize: Int = 24,
    showPro: Boolean = true
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        KayaLotus(Modifier.size(logoSize.dp))
        Spacer(Modifier.width(8.dp))
        KayaWordmark(fontSize = fontSize)
        if (showPro) {
            Spacer(Modifier.width(8.dp))
            KayaProPill()
        }
    }
}

@Composable
internal fun KayaSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** Compact glass stat tile with a glowing icon badge. */
@Composable
internal fun KayaStatTile(
    title: String,
    value: String,
    caption: String,
    accent: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier, corner = KayaRadii.tile) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)) {
            KayaIconBadge(
                icon = icon,
                colors = listOf(accent.copy(alpha = 0.95f), accent.copy(alpha = 0.58f)),
                size = 34.dp,
                iconSize = 17.dp
            )
            Spacer(Modifier.height(8.dp))
            Text(
                value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1
            )
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Full-width Liquid Glass settings row with gradient icon badge and optional chevron. */
@Composable
internal fun KayaSettingRow(
    icon: ImageVector,
    iconColors: List<Color>,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    badge: String? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = rememberGlassPalette()
    val shape = RoundedCornerShape(KayaRadii.row)
    val fillTop = if (palette.isDark) Color.White.copy(alpha = 0.085f) else Color.White.copy(alpha = 0.62f)
    val fillBottom = if (palette.isDark) Color.White.copy(alpha = 0.035f) else Color.White.copy(alpha = 0.42f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(fillTop, fillBottom)))
            .background(palette.topSheen)
            .border(BorderStroke(1.dp, palette.glassBorder), shape)
            .iosPressFeedback(enabled = onClick != null)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        KayaIconBadge(icon = icon, colors = iconColors, size = 38.dp, iconSize = 18.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                trailingText,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(KayaRadii.pill))
                    .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f))
                    .border(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f), RoundedCornerShape(KayaRadii.pill))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(badge, color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (onClick != null) {
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Frosted Liquid Glass capsule chip used for filters, tabs and presets. */
@Composable
internal fun KayaChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(KayaRadii.pill)
    val palette = rememberGlassPalette()
    val selectedBg = Brush.verticalGradient(
        listOf(
            colors.primary.copy(alpha = if (palette.isDark) 0.38f else 0.24f),
            colors.secondary.copy(alpha = if (palette.isDark) 0.24f else 0.15f)
        )
    )
    val idleBg = Brush.verticalGradient(
        listOf(palette.clearSurface, palette.surface.copy(alpha = 0.55f))
    )
    Row(
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(if (selected) selectedBg else idleBg)
            .background(palette.topSheen)
            .border(
                BorderStroke(
                    1.dp,
                    if (selected) palette.specularRim else palette.glassBorder
                ),
                shape
            )
            .iosPressFeedback()
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (selected) colors.primary else colors.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
        Text(
            label,
            color = if (selected) colors.primary else colors.onSurface,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** Glass-styled text field matching the Liquid Glass material. */
@Composable
internal fun KayaTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 4,
    leadingIcon: ImageVector? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    enabled: Boolean = true,
    supportingText: String? = null
) {
    val colors = MaterialTheme.colorScheme
    val palette = rememberGlassPalette()
    val shape = RoundedCornerShape(KayaRadii.control)
    val focusedFill = if (palette.isDark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.74f)
    val unfocusedFill = if (palette.isDark) Color.White.copy(alpha = 0.065f) else Color.White.copy(alpha = 0.58f)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        maxLines = maxLines,
        label = { Text(label, fontSize = 13.sp) },
        leadingIcon = if (leadingIcon != null) {
            { Icon(leadingIcon, contentDescription = null, tint = colors.primary.copy(alpha = 0.9f)) }
        } else null,
        supportingText = if (!supportingText.isNullOrBlank()) {
            { Text(supportingText, fontSize = 10.sp, lineHeight = 13.sp) }
        } else null,
        visualTransformation = visualTransformation,
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.primary.copy(alpha = 0.92f),
            unfocusedBorderColor = colors.outline.copy(alpha = 0.55f),
            disabledBorderColor = colors.outlineVariant,
            focusedContainerColor = focusedFill,
            unfocusedContainerColor = unfocusedFill,
            disabledContainerColor = unfocusedFill.copy(alpha = unfocusedFill.alpha * 0.6f),
            cursorColor = colors.primary,
            focusedTextColor = colors.onSurface,
            unfocusedTextColor = colors.onSurface,
            focusedLabelColor = colors.primary,
            unfocusedLabelColor = colors.onSurfaceVariant,
            focusedSupportingTextColor = colors.onSurfaceVariant,
            unfocusedSupportingTextColor = colors.onSurfaceVariant
        )
    )
}

/** Soft rounded tag used for previews and badges. */
@Composable
internal fun KayaTag(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(KayaRadii.pill)
    Box(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0.12f))))
            .border(1.dp, color.copy(alpha = 0.40f), shape)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Tiny colored dot + label, used for status lines. */
@Composable
internal fun KayaStatusDot(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
        )
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Frosted Liquid Glass feature tile used on the home grid. */
@Composable
internal fun KayaFeatureTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    colors: List<Color>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tileShape = RoundedCornerShape(KayaRadii.tile)
    GlassCard(
        modifier = modifier.clip(tileShape).iosPressFeedback(scale = 0.96f).clickable(onClick = onClick),
        corner = KayaRadii.tile
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            KayaIconBadge(icon = icon, colors = colors, size = 42.dp, iconSize = 20.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.1).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
