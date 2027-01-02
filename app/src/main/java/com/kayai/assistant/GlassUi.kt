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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
import com.kayai.assistant.ui.iosPressFeedback

/**
 * iOS 18 style Liquid Glass material tokens.
 *
 * Apple's Liquid Glass is a translucent, dynamic material: clear enough to let the
 * backdrop show through, with a bright specular rim, a top sheen and a subtle
 * refraction layer that gives each card real optical depth. All screens share these
 * tokens so light, dark and AMOLED stay optically consistent.
 */
data class GlassPalette(
    val isDark: Boolean,
    val surface: Color,
    val surfaceStrong: Color,
    /** Ultra-clear thin material for floating pills and inputs. */
    val clearSurface: Color,
    val border: Color,
    val glassBorder: Brush,
    /** Bright rim light that runs around the top-left edge of a glass surface. */
    val specularRim: Brush,
    /** Soft gloss falling from the top of the glass. */
    val topSheen: Brush,
    /** Off-axis light streak that hints at refraction inside the material. */
    val refraction: Brush,
    val innerBorder: Color,
    val innerGlow: Color,
    val highlight: Brush,
    val backdrop: Brush,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowTertiary: Color,
    val shadow: Color
)

/** Concentric corner radii so nested glass shapes feel cut from one sheet. */
internal object KayaRadii {
    val pill = 999.dp
    val control = 18.dp
    val row = 22.dp
    val tile = 26.dp
    val card = 30.dp
    val dock = 36.dp
}

@Composable
internal fun rememberGlassPalette(): GlassPalette {
    val colors = MaterialTheme.colorScheme
    val mode = LocalKayaThemeMode.current
    return remember(mode, colors) {
        when (mode) {
            "light" -> GlassPalette(
                isDark = false,
                surface = Color(0xFFF6FAFF).copy(alpha = 0.46f),
                surfaceStrong = Color.White.copy(alpha = 0.68f),
                clearSurface = Color.White.copy(alpha = 0.32f),
                border = Color.White.copy(alpha = 0.82f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.42f), colors.primary.copy(alpha = 0.20f))
                ),
                specularRim = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 1.0f),
                        Color.White.copy(alpha = 0.45f),
                        Color.White.copy(alpha = 0.14f),
                        colors.primary.copy(alpha = 0.28f)
                    )
                ),
                topSheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.52f),
                    0.32f to Color.White.copy(alpha = 0.12f),
                    1f to Color.Transparent
                ),
                refraction = Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent)
                ),
                innerBorder = Color(0xFF16294A).copy(alpha = 0.10f),
                innerGlow = Color.White.copy(alpha = 0.60f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.08f), colors.primary.copy(alpha = 0.04f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFFEAF4FF), Color(0xFFD6E9FF), Color(0xFFF4F9FF))),
                glowPrimary = colors.primary.copy(alpha = 0.18f),
                glowSecondary = colors.secondary.copy(alpha = 0.15f),
                glowTertiary = colors.tertiary.copy(alpha = 0.12f),
                shadow = Color(0xFF1B355F).copy(alpha = 0.20f)
            )
            "amoled" -> GlassPalette(
                isDark = true,
                surface = Color(0xFF100E0A).copy(alpha = 0.54f),
                surfaceStrong = Color(0xFF19160F).copy(alpha = 0.70f),
                clearSurface = Color.White.copy(alpha = 0.07f),
                border = Color.White.copy(alpha = 0.16f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f), colors.primary.copy(alpha = 0.32f))
                ),
                specularRim = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.62f),
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.05f),
                        colors.primary.copy(alpha = 0.34f)
                    )
                ),
                topSheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.13f),
                    0.30f to Color.White.copy(alpha = 0.03f),
                    1f to Color.Transparent
                ),
                refraction = Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.05f), Color.Transparent)
                ),
                innerBorder = Color.Black.copy(alpha = 0.34f),
                innerGlow = Color.White.copy(alpha = 0.18f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.06f), Color.Transparent, colors.primary.copy(alpha = 0.03f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF000000), Color(0xFF0B0906), Color(0xFF000000))),
                glowPrimary = colors.primary.copy(alpha = 0.10f),
                glowSecondary = colors.secondary.copy(alpha = 0.08f),
                glowTertiary = colors.tertiary.copy(alpha = 0.05f),
                shadow = Color.Black
            )
            "dark" -> GlassPalette(
                isDark = true,
                surface = Color(0xFF15131A).copy(alpha = 0.44f),
                surfaceStrong = Color(0xFF1F1C25).copy(alpha = 0.60f),
                clearSurface = Color.White.copy(alpha = 0.09f),
                border = Color.White.copy(alpha = 0.22f),
                glassBorder = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.50f),
                        Color.White.copy(alpha = 0.10f),
                        colors.primary.copy(alpha = 0.36f),
                        colors.secondary.copy(alpha = 0.24f)
                    )
                ),
                specularRim = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.78f),
                        Color.White.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.08f),
                        colors.primary.copy(alpha = 0.40f)
                    )
                ),
                topSheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.20f),
                    0.30f to Color.White.copy(alpha = 0.045f),
                    1f to Color.Transparent
                ),
                refraction = Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.065f), Color.Transparent)
                ),
                innerBorder = Color.Black.copy(alpha = 0.26f),
                innerGlow = Color.White.copy(alpha = 0.22f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.02f), colors.primary.copy(alpha = 0.05f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF0C0B10), Color(0xFF17131C), Color(0xFF0A090D))),
                glowPrimary = colors.primary.copy(alpha = 0.18f),
                glowSecondary = colors.secondary.copy(alpha = 0.14f),
                glowTertiary = colors.tertiary.copy(alpha = 0.10f),
                shadow = Color.Black.copy(alpha = 0.46f)
            )
            else -> GlassPalette(
                isDark = true,
                surface = Color(0xFF16386E).copy(alpha = 0.30f),
                surfaceStrong = Color(0xFF1E4A8C).copy(alpha = 0.44f),
                clearSurface = Color.White.copy(alpha = 0.12f),
                border = Color.White.copy(alpha = 0.28f),
                glassBorder = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.56f), Color.White.copy(alpha = 0.12f), KayaCyan.copy(alpha = 0.42f), KayaViolet.copy(alpha = 0.32f))
                ),
                specularRim = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.82f), Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.08f), KayaCyan.copy(alpha = 0.45f))
                ),
                topSheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.24f),
                    0.30f to Color.White.copy(alpha = 0.05f),
                    1f to Color.Transparent
                ),
                refraction = Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.08f), Color.Transparent)
                ),
                innerBorder = Color(0xFF031533).copy(alpha = 0.28f),
                innerGlow = Color.White.copy(alpha = 0.24f),
                highlight = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f), KayaCyan.copy(alpha = 0.05f))
                ),
                backdrop = Brush.verticalGradient(listOf(Color(0xFF0A2B69), Color(0xFF164B9E), Color(0xFF071B46))),
                glowPrimary = KayaCyan.copy(alpha = 0.18f),
                glowSecondary = KayaViolet.copy(alpha = 0.16f),
                glowTertiary = Color(0xFF45E6C2).copy(alpha = 0.10f),
                shadow = Color(0xFF021331).copy(alpha = 0.42f)
            )
        }
    }
}

/** Full-screen scenic backdrop (landscape + theme scrim + liquid colour blooms). */
@Composable
internal fun GlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    KayaScenicBackdrop(modifier = modifier, content = content)
}

/** Translucent Liquid Glass card with a multi-layer specular rim and top sheen. */
@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(KayaRadii.card),
    corner: Dp = KayaRadii.card,
    strong: Boolean = false,
    borderBrush: Brush? = null,
    content: @Composable () -> Unit
) {
    val palette = rememberGlassPalette()
    val blurOn = LocalKayaBlurEnabled.current
    val effectiveShape = if (corner != KayaRadii.card) RoundedCornerShape(corner) else shape
    val fill = if (strong) palette.surfaceStrong else palette.surface
    // When the optional glow boost is off, nudge the material a little more opaque for contrast.
    val alphaBoost = if (blurOn) 1f else 1.28f
    val topAlpha = (fill.alpha * 1.12f * alphaBoost).coerceAtMost(0.94f)
    val bottomAlpha = (fill.alpha * 0.82f * alphaBoost).coerceAtLeast(0.16f).coerceAtMost(0.90f)
    val fillBrush = Brush.verticalGradient(
        listOf(
            fill.copy(alpha = topAlpha),
            fill.copy(alpha = (topAlpha + bottomAlpha) * 0.5f),
            fill.copy(alpha = bottomAlpha)
        )
    )
    Box(
        modifier = modifier
            .shadow(
                elevation = if (strong) 18.dp else 12.dp,
                shape = effectiveShape,
                clip = false,
                ambientColor = palette.shadow,
                spotColor = palette.shadow
            )
            .clip(effectiveShape)
            .background(fillBrush)
            .background(palette.highlight)
            .background(palette.topSheen)
            .background(palette.refraction)
            .border(BorderStroke(1.1.dp, borderBrush ?: palette.specularRim), effectiveShape)
    ) {
        // Inner hairlines sell the thickness of the glass: bright top edge, soft dark bottom.
        Box(
            Modifier
                .matchParentSize()
                .border(BorderStroke(0.6.dp, palette.innerBorder), effectiveShape)
                .border(
                    BorderStroke(
                        0.6.dp,
                        Brush.verticalGradient(
                            listOf(palette.innerGlow, Color.Transparent, palette.innerBorder.copy(alpha = 0.4f))
                        )
                    ),
                    effectiveShape
                )
        )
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
    val shape = RoundedCornerShape(KayaRadii.pill)
    val bg: Brush = if (active) {
        Brush.verticalGradient(
            listOf(
                accent.copy(alpha = if (palette.isDark) 0.42f else 0.28f),
                accent.copy(alpha = if (palette.isDark) 0.22f else 0.14f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                palette.clearSurface,
                palette.surface.copy(alpha = (palette.surface.alpha * 0.55f).coerceAtLeast(0.10f))
            )
        )
    }
    val rim: Brush = if (active) {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.70f), accent.copy(alpha = 0.55f), Color.White.copy(alpha = 0.16f))
        )
    } else {
        palette.glassBorder
    }
    Box(
        modifier = modifier
            .shadow(
                elevation = if (active) 8.dp else 2.dp,
                shape = shape,
                clip = false,
                ambientColor = if (active) accent.copy(alpha = 0.35f) else palette.shadow,
                spotColor = if (active) accent.copy(alpha = 0.35f) else palette.shadow
            )
            .clip(shape)
            .background(bg)
            .background(palette.topSheen)
            .border(BorderStroke(1.dp, rim), shape)
            .iosPressFeedback(enabled = onClick != null)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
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
