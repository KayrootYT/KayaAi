package com.kayai.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Theme-aware blue frosted-glass palette shared across all screens.
 */
data class GlassPalette(
    val isDark: Boolean,
    val surface: Color,
    val surfaceStrong: Color,
    val border: Color,
    val glassBorder: Brush,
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
    val mode = LocalKayaThemeMode.current
    return remember(mode, colors) {
        when (mode) {
            "light" -> GlassPalette(
                isDark = false,
                surface = Color.White.copy(alpha = 0.56f),
                surfaceStrong = Color.White.copy(alpha = 0.76f),
                border = Color.White.copy(alpha = 0.86f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.45f), colors.primary.copy(alpha = 0.22f))
                ),
                innerBorder = Color(0xFF213154).copy(alpha = 0.08f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.10f), colors.primary.copy(alpha = 0.04f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFFEAF4FF), Color(0xFFD6E9FF), Color(0xFFF4F9FF))),
                glowPrimary = colors.primary.copy(alpha = 0.18f),
                glowSecondary = colors.secondary.copy(alpha = 0.15f),
                glowTertiary = colors.tertiary.copy(alpha = 0.12f),
                shadow = Color(0xFF23417A).copy(alpha = 0.16f)
            )
            "amoled" -> GlassPalette(
                isDark = true,
                surface = Color(0xFF0A1626).copy(alpha = 0.80f),
                surfaceStrong = Color(0xFF0E1E33).copy(alpha = 0.90f),
                border = Color.White.copy(alpha = 0.14f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.22f), Color(0xFF16283F), colors.primary.copy(alpha = 0.30f))
                ),
                innerBorder = Color(0xFF02060D),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.045f), Color.Transparent, colors.primary.copy(alpha = 0.025f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF01040A), Color(0xFF050E1C), Color(0xFF010409))),
                glowPrimary = colors.primary.copy(alpha = 0.10f),
                glowSecondary = colors.secondary.copy(alpha = 0.08f),
                glowTertiary = colors.tertiary.copy(alpha = 0.05f),
                shadow = Color.Black
            )
            "dark" -> GlassPalette(
                isDark = true,
                surface = Color(0xFF0D2145).copy(alpha = 0.66f),
                surfaceStrong = Color(0xFF112B57).copy(alpha = 0.80f),
                border = Color.White.copy(alpha = 0.16f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.06f), colors.primary.copy(alpha = 0.28f))
                ),
                innerBorder = Color.Black.copy(alpha = 0.28f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.11f), Color.White.copy(alpha = 0.02f), colors.primary.copy(alpha = 0.05f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF0A1E42), Color(0xFF16407E), Color(0xFF081733))),
                glowPrimary = colors.primary.copy(alpha = 0.16f),
                glowSecondary = colors.secondary.copy(alpha = 0.12f),
                glowTertiary = colors.tertiary.copy(alpha = 0.08f),
                shadow = Color.Black.copy(alpha = 0.42f)
            )
            else -> GlassPalette(
                isDark = true,
                surface = Color(0xFF1B4C9C).copy(alpha = 0.36f),
                surfaceStrong = Color(0xFF225AB6).copy(alpha = 0.52f),
                border = Color.White.copy(alpha = 0.26f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.12f), KayaCyan.copy(alpha = 0.40f), KayaViolet.copy(alpha = 0.30f))
                ),
                innerBorder = Color(0xFF031533).copy(alpha = 0.30f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.17f), Color.White.copy(alpha = 0.03f), KayaCyan.copy(alpha = 0.05f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF0A2B69), Color(0xFF164B9E), Color(0xFF071B46))),
                glowPrimary = KayaCyan.copy(alpha = 0.18f),
                glowSecondary = KayaViolet.copy(alpha = 0.16f),
                glowTertiary = Color(0xFF45E6C2).copy(alpha = 0.10f),
                shadow = Color(0xFF021331).copy(alpha = 0.40f)
            )
        }
    }
}

/** Full-screen scenic backdrop (landscape + theme scrim). */
@Composable
internal fun GlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    KayaScenicBackdrop(modifier = modifier, content = content)
}

/** Translucent frosted glass card with a gradient specular rim. */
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
    val blurOn = LocalKayaBlurEnabled.current
    val effectiveShape = if (corner != 24.dp) RoundedCornerShape(corner) else shape
    val fill = if (strong) palette.surfaceStrong else palette.surface
    // When the optional blur effect is off, cards become slightly more opaque so text keeps contrast.
    val alphaBoost = if (blurOn) 1f else 1.5f
    val fillBrush = Brush.verticalGradient(
        listOf(
            fill.copy(alpha = (fill.alpha * 1.08f * alphaBoost).coerceAtMost(0.95f)),
            fill.copy(alpha = (fill.alpha * 0.86f * alphaBoost).coerceAtMost(0.90f).coerceAtLeast(0.22f))
        )
    )
    Box(
        modifier = modifier
            .shadow(
                elevation = if (strong) 14.dp else 10.dp,
                shape = effectiveShape,
                clip = false,
                ambientColor = palette.shadow,
                spotColor = palette.shadow
            )
            .clip(effectiveShape)
            .background(fillBrush)
            .background(palette.highlight)
            .border(BorderStroke(1.dp, borderBrush ?: palette.glassBorder), effectiveShape)
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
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
    val bg: Brush = if (active) {
        Brush.verticalGradient(
            listOf(accent.copy(alpha = if (palette.isDark) 0.34f else 0.20f), accent.copy(alpha = if (palette.isDark) 0.18f else 0.10f))
        )
    } else {
        Brush.verticalGradient(listOf(palette.surface, palette.surface.copy(alpha = 0.28f)))
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (active) accent.copy(alpha = 0.62f) else palette.border, shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        Text(
            label,
            color = if (active) accent else MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
