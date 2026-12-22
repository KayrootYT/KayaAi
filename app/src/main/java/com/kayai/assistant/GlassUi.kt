package com.kayai.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Theme-aware liquid-glass palette shared by every screen so the translucent UI stays readable
 * and consistent across Light, Dark and AMOLED themes.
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
    return remember(colors, dark) {
        if (dark) {
            GlassPalette(
                isDark = true,
                surface = colors.surface.copy(alpha = 0.36f),
                surfaceStrong = colors.surface.copy(alpha = 0.54f),
                border = Color.White.copy(alpha = 0.17f),
                innerBorder = Color.Black.copy(alpha = 0.22f),
                highlight = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.15f),
                        Color.White.copy(alpha = 0.035f),
                        colors.primary.copy(alpha = 0.08f)
                    )
                ),
                backdrop = Brush.verticalGradient(
                    listOf(colors.background, colors.surfaceVariant.copy(alpha = 0.55f), colors.background)
                ),
                glowPrimary = colors.primary.copy(alpha = 0.22f),
                glowSecondary = colors.secondary.copy(alpha = 0.17f),
                glowTertiary = colors.tertiary.copy(alpha = 0.13f),
                shadow = Color.Black.copy(alpha = 0.35f)
            )
        } else {
            GlassPalette(
                isDark = false,
                surface = Color.White.copy(alpha = 0.44f),
                surfaceStrong = Color.White.copy(alpha = 0.62f),
                border = Color.White.copy(alpha = 0.88f),
                innerBorder = Color(0xFF213154).copy(alpha = 0.08f),
                highlight = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.12f),
                        colors.primary.copy(alpha = 0.05f)
                    )
                ),
                backdrop = Brush.verticalGradient(
                    listOf(Color(0xFFEDF3FF), Color(0xFFE3ECFF), Color(0xFFF6F2FF))
                ),
                glowPrimary = colors.primary.copy(alpha = 0.24f),
                glowSecondary = colors.secondary.copy(alpha = 0.20f),
                glowTertiary = colors.tertiary.copy(alpha = 0.16f),
                shadow = Color(0xFF314268).copy(alpha = 0.10f)
            )
        }
    }
}

/** Full-screen soft gradient + ambient colour blobs behind translucent glass surfaces. */
@Composable
internal fun GlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val palette = rememberGlassPalette()
    Box(modifier.background(palette.backdrop)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val r1 = w * 0.95f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.glowPrimary, Color.Transparent),
                    center = Offset(w * 0.10f, h * 0.18f),
                    radius = r1
                ),
                radius = r1,
                center = Offset(w * 0.10f, h * 0.18f)
            )
            val r2 = w * 0.82f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.glowSecondary, Color.Transparent),
                    center = Offset(w * 0.94f, h * 0.36f),
                    radius = r2
                ),
                radius = r2,
                center = Offset(w * 0.94f, h * 0.36f)
            )
            val r3 = w
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(palette.glowTertiary, Color.Transparent),
                    center = Offset(w * 0.46f, h * 0.92f),
                    radius = r3
                ),
                radius = r3,
                center = Offset(w * 0.46f, h * 0.92f)
            )
        }
        content()
    }
}

/** Translucent frosted card used across Home, Settings, Chat, Memory, Voice and Voice Studio. */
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
