package com.kayai.assistant.ui

import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color

/**
 * Smoothly interpolates every Material colour when the user switches between
 * Light / Dark / AMOLED, so theme changes cross-fade instead of snapping.
 */
@Composable
internal fun animatedKayaColorScheme(target: ColorScheme): ColorScheme {
    val primary by animateColor(target.primary)
    val onPrimary by animateColor(target.onPrimary)
    val primaryContainer by animateColor(target.primaryContainer)
    val onPrimaryContainer by animateColor(target.onPrimaryContainer)
    val secondary by animateColor(target.secondary)
    val onSecondary by animateColor(target.onSecondary)
    val secondaryContainer by animateColor(target.secondaryContainer)
    val onSecondaryContainer by animateColor(target.onSecondaryContainer)
    val tertiary by animateColor(target.tertiary)
    val onTertiary by animateColor(target.onTertiary)
    val tertiaryContainer by animateColor(target.tertiaryContainer)
    val onTertiaryContainer by animateColor(target.onTertiaryContainer)
    val background by animateColor(target.background)
    val onBackground by animateColor(target.onBackground)
    val surface by animateColor(target.surface)
    val onSurface by animateColor(target.onSurface)
    val surfaceVariant by animateColor(target.surfaceVariant)
    val onSurfaceVariant by animateColor(target.onSurfaceVariant)
    val surfaceTint by animateColor(target.surfaceTint)
    val inverseSurface by animateColor(target.inverseSurface)
    val inverseOnSurface by animateColor(target.inverseOnSurface)
    val inversePrimary by animateColor(target.inversePrimary)
    val outline by animateColor(target.outline)
    val outlineVariant by animateColor(target.outlineVariant)
    val error by animateColor(target.error)
    val onError by animateColor(target.onError)
    val errorContainer by animateColor(target.errorContainer)
    val onErrorContainer by animateColor(target.onErrorContainer)
    val scrim by animateColor(target.scrim)
    return target.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        inversePrimary = inversePrimary,
        outline = outline,
        outlineVariant = outlineVariant,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        scrim = scrim,
    )
}

@Composable
private fun animateColor(target: Color) =
    animateColorAsState(targetValue = target, animationSpec = tween(420), label = "kayaThemeColor")
