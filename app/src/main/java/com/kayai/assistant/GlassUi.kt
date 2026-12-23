package com.kayai.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Theme-aware iOS Liquid Glass palette shared across all screens.
 */
data class GlassPalette(
    val isDark: Boolean,
    val surface: Color,
    val surfaceStrong: Color,
    val border: Color,
    val innerBorder: Color,
    val highlight: Brush,
    val backdrop: Brush,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowTertiary: Color,
    val shadow: Color
)

@Composable
internal fun rememberGlassPalette(): GlassPalette {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val glassMode = colors.background == Color(0xFF0A1424)
    return remember(colors, dark, glassMode) {
        if (glassMode) {
            GlassPalette(
                isDark = true,
                surface = colors.surface.copy(alpha = 0.25f),
                surfaceStrong = colors.surface.copy(alpha = 0.40f),
                border = Color(0xFFBCEBFF).copy(alpha = 0.24f),
                innerBorder = Color.Black.copy(alpha = 0.18f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.015f), colors.primary.copy(alpha = 0.08f))
                ),
                backdrop = Brush.verticalGradient(
                    listOf(Color(0xFF07111F), Color(0xFF102A43), Color(0xFF10172B))
                ),
                glowPrimary = colors.primary.copy(alpha = 0.13f),
                glowSecondary = colors.secondary.copy(alpha = 0.10f),
                glowTertiary = colors.tertiary.copy(alpha = 0.07f),
                shadow = Color.Black.copy(alpha = 0.20f)
            )
        } else if (dark) {
            GlassPalette(
                isDark = true,
                surface = colors.surface.copy(alpha = 0.42f),
                surfaceStrong = colors.surface.copy(alpha = 0.64f),
                border = Color.White.copy(alpha = 0.18f),
                innerBorder = Color.Black.copy(alpha = 0.24f),
                highlight = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.03f),
                        colors.primary.copy(alpha = 0.07f)
                    )
                ),
                backdrop = Brush.verticalGradient(
                    listOf(colors.background, colors.surfaceVariant.copy(alpha = 0.60f), colors.background)
                ),
                glowPrimary = colors.primary.copy(alpha = 0.18f),
                glowSecondary = colors.secondary.copy(alpha = 0.14f),
                glowTertiary = colors.tertiary.copy(alpha = 0.10f),
                shadow = Color.Black.copy(alpha = 0.32f)
            )
        } else {
            GlassPalette(
                isDark = false,
                surface = Color.White.copy(alpha = 0.54f),
                surfaceStrong = Color.White.copy(alpha = 0.76f),
                border = Color.White.copy(alpha = 0.90f),
                innerBorder = Color(0xFF213154).copy(alpha = 0.08f),
                highlight = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.78f),
                        Color.White.copy(alpha = 0.16f),
                        colors.primary.copy(alpha = 0.06f)
                    )
                ),
                backdrop = Brush.verticalGradient(
                    listOf(Color(0xFFEEF4FF), Color(0xFFE4EDFF), Color(0xFFF5F1FF))
                ),
                glowPrimary = colors.primary.copy(alpha = 0.18f),
                glowSecondary = colors.secondary.copy(alpha = 0.15f),
                glowTertiary = colors.tertiary.copy(alpha = 0.12f),
                shadow = Color(0xFF314268).copy(alpha = 0.08f)
            )
        }
    }
}

/**
 * Full-screen liquid-glass ambient backdrop using drawWithCache so gradients are
 * allocated only on size/theme change (zero per-frame allocations, 60fps smooth).
 */
@Composable
internal fun GlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val palette = rememberGlassPalette()
    Box(
        modifier
            .background(palette.backdrop)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val c1 = Offset(w * 0.12f, h * 0.16f)
                val r1 = w * 0.85f
                val b1 = Brush.radialGradient(listOf(palette.glowPrimary, Color.Transparent), center = c1, radius = r1)

                val c2 = Offset(w * 0.90f, h * 0.38f)
                val r2 = w * 0.75f
                val b2 = Brush.radialGradient(listOf(palette.glowSecondary, Color.Transparent), center = c2, radius = r2)

                val c3 = Offset(w * 0.48f, h * 0.90f)
                val r3 = w * 0.90f
                val b3 = Brush.radialGradient(listOf(palette.glowTertiary, Color.Transparent), center = c3, radius = r3)

                onDrawBehind {
                    drawCircle(brush = b1, radius = r1, center = c1)
                    drawCircle(brush = b2, radius = r2, center = c2)
                    drawCircle(brush = b3, radius = r3, center = c3)
                }
            }
    ) {
        content()
    }
}

/** Translucent frosted liquid-glass card with specular highlight rim. */
@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    corner: Dp = 24.dp,
    strong: Boolean = false,
    borderBrush: Brush? = null,
    content: @Composable () -> Unit
) {
    val palette = rememberGlassPalette()
    val effectiveShape = if (corner != 24.dp) RoundedCornerShape(corner) else shape
    Surface(
        modifier = modifier,
        shape = effectiveShape,
        color = if (strong) palette.surfaceStrong else palette.surface,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
        border = if (borderBrush != null) BorderStroke(1.dp, borderBrush) else BorderStroke(1.dp, palette.border)
    ) {
        Box(Modifier.background(palette.highlight)) { content() }
    }
}

@Composable
internal fun GlassPill(
    label: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.onSurface,
    active: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val palette = rememberGlassPalette()
    val shape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = shape,
        color = if (active) accent.copy(alpha = if (palette.isDark) 0.20f else 0.14f) else palette.surface,
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.45f) else palette.border)
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            color = accent,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
