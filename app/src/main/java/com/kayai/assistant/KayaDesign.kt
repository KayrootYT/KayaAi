package com.kayai.assistant

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.ui.animatedKayaColorScheme
import com.kayai.assistant.ui.iosPressFeedback
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

// ---------------------------------------------------------------------------
// KayaAI visual language — Himalayan lake + frosted blue glass.
// ---------------------------------------------------------------------------

internal val KayaCyan = Color(0xFF58DCFF)
internal val KayaBlue = Color(0xFF4C8DFF)
internal val KayaViolet = Color(0xFF9B7BFF)
internal val KayaMagenta = Color(0xFFC66BFF)
internal val KayaGold = Color(0xFFFFD26E)
internal val KayaMint = Color(0xFF5CE6B5)
internal val KayaRose = Color(0xFFFF7EB2)
internal val KayaOrange = Color(0xFFFFB05C)

internal val KayaPrimaryGradient = listOf(Color(0xFF38B8FF), Color(0xFF5E7BFF), Color(0xFFA55CFF))
internal val KayaOrbGradient = listOf(Color(0xFF79ECFF), Color(0xFF4B8BFF), Color(0xFF8A5CFF), Color(0xFFC05BFF))
internal val KayaLotusGradient = listOf(Color(0xFF7FF0FF), Color(0xFF8FA8FF), Color(0xFFC17BFF), Color(0xFFE08CFF))
internal val KayaSuccess = Color(0xFF4BE3A4)

internal val LocalKayaThemeMode = staticCompositionLocalOf { "dark" }
internal val LocalKayaBlurEnabled = staticCompositionLocalOf { true }
internal val LocalKayaMotionEnabled = staticCompositionLocalOf { true }

internal fun normalizeThemeMode(raw: String?): String = when (raw?.lowercase()) {
    "light" -> "light"
    "amoled" -> "amoled"
    "dark" -> "dark"
    else -> "dark"
}

internal val KayaFontFamily: FontFamily = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.Medium),
    Font(R.font.poppins_semibold, FontWeight.SemiBold),
    Font(R.font.poppins_bold, FontWeight.Bold)
)

private val KayaTypography = androidx.compose.material3.Typography(
    displayLarge = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = (-0.8).sp),
    displayMedium = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp),
    displaySmall = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 29.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-0.35).sp),
    titleLarge = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 25.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp),
    bodyLarge = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = KayaFontFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
)

private fun colorSchemeFor(mode: String) = when (mode) {
    "light" -> androidx.compose.material3.lightColorScheme(
        primary = Color(0xFF0A74F5),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD6E8FF),
        onPrimaryContainer = Color(0xFF082A5E),
        secondary = Color(0xFF6547FF),
        onSecondary = Color.White,
        tertiary = Color(0xFF0C9E80),
        onTertiary = Color.White,
        background = Color(0xFFEDF4FF),
        onBackground = Color(0xFF0A1426),
        surface = Color(0xFFF8FBFF),
        onSurface = Color(0xFF0A1426),
        surfaceVariant = Color(0xFFDCE8FA),
        onSurfaceVariant = Color(0xFF3E4C66),
        outline = Color(0x4D24395E),
        outlineVariant = Color(0x2424395E),
        error = Color(0xFFC42B42),
        onError = Color.White
    )
    "amoled" -> androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF7CEBFF), onPrimary = Color(0xFF00151D),
        primaryContainer = Color(0xFF12313C), onPrimaryContainer = Color(0xFFDDF9FF),
        secondary = Color(0xFFC4A6FF), onSecondary = Color(0xFF1A0C35),
        tertiary = Color(0xFF70F2CF), onTertiary = Color(0xFF002018),
        background = Color(0xFF010409), onBackground = Color(0xFFF7FAFF),
        surface = Color(0xFF081120), onSurface = Color(0xFFF7FAFF),
        surfaceVariant = Color(0xFF0D1B2E), onSurfaceVariant = Color(0xFFB8C0CC),
        outline = Color(0x557CEBFF), outlineVariant = Color(0x263C5960),
        error = Color(0xFFFF8FA3), onError = Color(0xFF3E0A18)
    )
    "dark" -> androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF7CE0FF),
        onPrimary = Color(0xFF042033),
        primaryContainer = Color(0xFF12407A),
        onPrimaryContainer = Color(0xFFD9F5FF),
        secondary = Color(0xFFBEA8FF),
        onSecondary = Color(0xFF1F1245),
        tertiary = Color(0xFF6DF1C7),
        onTertiary = Color(0xFF052A20),
        background = Color(0xFF081733),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF0D1D3A),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF132B50),
        onSurfaceVariant = Color(0xFFC4D4F0),
        outline = Color(0x66D4E4FF),
        outlineVariant = Color(0x2ED4E4FF),
        error = Color(0xFFFF8FA1),
        onError = Color(0xFF3C0914)
    )
    else -> androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF74E5FF),
        onPrimary = Color(0xFF032338),
        primaryContainer = Color(0xFF174E9C),
        onPrimaryContainer = Color(0xFFE2F6FF),
        secondary = Color(0xFFC4A6FF),
        onSecondary = Color(0xFF24114F),
        tertiary = Color(0xFF70F2CF),
        onTertiary = Color(0xFF042C24),
        background = Color(0xFF071B3F),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF0D2A5B),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF143A76),
        onSurfaceVariant = Color(0xFFD2E2FF),
        outline = Color(0x66FFFFFF),
        outlineVariant = Color(0x2EFFFFFF),
        error = Color(0xFFFF8FA3),
        onError = Color(0xFF3E0A18)
    )
}

@Composable
internal fun KayaTheme(
    mode: String,
    blurEnabled: Boolean = true,
    motionEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val normalized = normalizeThemeMode(mode)
    val scheme = remember(normalized) { colorSchemeFor(normalized) }
    val shapes = remember {
        androidx.compose.material3.Shapes(
            extraSmall = RoundedCornerShape(14.dp),
            small = RoundedCornerShape(20.dp),
            medium = RoundedCornerShape(26.dp),
            large = RoundedCornerShape(32.dp),
            extraLarge = RoundedCornerShape(40.dp)
        )
    }
    CompositionLocalProvider(
        LocalKayaThemeMode provides normalized,
        LocalKayaBlurEnabled provides blurEnabled,
        LocalKayaMotionEnabled provides motionEnabled
    ) {
        MaterialTheme(colorScheme = animatedKayaColorScheme(scheme), typography = KayaTypography, shapes = shapes, content = content)
    }
}

/**
 * Full-screen scenic backdrop for the whole app: snow peaks, Himalayan temple on
 * a forested hill, turquoise lake and pine foreground, painted procedurally so it
 * stays crisp on every DPI without shipping a large bitmap.
 */
@Composable
internal fun KayaScenicBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    val mode = LocalKayaThemeMode.current
    Box(modifier.background(Color(0xFF061630))) {
        Crossfade(targetState = mode, animationSpec = tween(420), label = "kayaThemeBackdrop") { sceneMode ->
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val w = size.width
                    val h = size.height
                    val scrim: Brush
                    val halo: Brush
                    when (sceneMode) {
                        "light" -> {
                            scrim = Brush.verticalGradient(
                                0f to Color(0xFFEDF6FF).copy(alpha = 0.70f),
                                0.30f to Color(0xFFD9EBFF).copy(alpha = 0.34f),
                                0.62f to Color(0xFFE9F3FF).copy(alpha = 0.44f),
                                1f to Color(0xFFF6FAFF).copy(alpha = 0.80f)
                            )
                            halo = Brush.radialGradient(
                                listOf(Color.White.copy(alpha = 0.60f), Color.Transparent),
                                center = Offset(w * 0.5f, h * 0.40f),
                                radius = w * 0.95f
                            )
                        }
                        "amoled" -> {
                            // Night scene stays visible (faint moonlit Himalaya), still OLED-friendly dark.
                            scrim = Brush.verticalGradient(
                                0f to Color(0xFF010409).copy(alpha = 0.42f),
                                0.42f to Color(0xFF020610).copy(alpha = 0.20f),
                                1f to Color(0xFF010409).copy(alpha = 0.48f)
                            )
                            halo = Brush.radialGradient(
                                listOf(Color(0xFF274B73).copy(alpha = 0.16f), Color.Transparent),
                                center = Offset(w * 0.5f, h * 0.40f),
                                radius = w * 0.82f
                            )
                        }
                        "dark" -> {
                            // Twilight tint only: the sunset Himalaya scene remains clearly visible.
                            scrim = Brush.verticalGradient(
                                0f to Color(0xFF0A1836).copy(alpha = 0.46f),
                                0.42f to Color(0xFF10245A).copy(alpha = 0.20f),
                                1f to Color(0xFF050F26).copy(alpha = 0.54f)
                            )
                            halo = Brush.radialGradient(
                                listOf(Color(0xFF3D74D6).copy(alpha = 0.26f), Color.Transparent),
                                center = Offset(w * 0.5f, h * 0.40f),
                                radius = w * 0.82f
                            )
                        }
                        else -> {
                            scrim = Brush.verticalGradient(
                                0f to Color(0xFF0C2F74).copy(alpha = 0.66f),
                                0.28f to Color(0xFF1C54BC).copy(alpha = 0.22f),
                                0.55f to Color(0xFF1550A8).copy(alpha = 0.22f),
                                1f to Color(0xFF061B4B).copy(alpha = 0.82f)
                            )
                            halo = Brush.radialGradient(
                                listOf(Color(0xFF5FB8FF).copy(alpha = 0.10f), Color.Transparent),
                                center = Offset(w * 0.5f, h * 0.42f),
                                radius = w * 0.9f
                            )
                        }
                    }
                    onDrawBehind {
                        drawKayaScene(sceneMode)
                        drawRect(brush = scrim)
                        drawRect(brush = halo)
                        // Liquid Glass colour blooms: give the material vivid light to refract.
                        val bloom = when (sceneMode) {
                            "light" -> 0.26f
                            "amoled" -> 0.10f
                            else -> 0.18f
                        }
                        drawRect(
                            Brush.radialGradient(
                                listOf(KayaCyan.copy(alpha = bloom), Color.Transparent),
                                center = Offset(w * 0.10f, h * 0.16f),
                                radius = w * 0.78f
                            )
                        )
                        drawRect(
                            Brush.radialGradient(
                                listOf(KayaViolet.copy(alpha = bloom), Color.Transparent),
                                center = Offset(w * 0.92f, h * 0.34f),
                                radius = w * 0.82f
                            )
                        )
                        drawRect(
                            Brush.radialGradient(
                                listOf(KayaMagenta.copy(alpha = bloom * 0.62f), Color.Transparent),
                                center = Offset(w * 0.48f, h * 0.86f),
                                radius = w * 0.88f
                            )
                        )
                        drawRect(
                            Brush.radialGradient(
                                listOf(KayaMint.copy(alpha = bloom * 0.42f), Color.Transparent),
                                center = Offset(w * 0.82f, h * 0.10f),
                                radius = w * 0.62f
                            )
                        )
                    }
                }
            )
        }
        content()
    }
}

private fun DrawScope.drawKayaScene(mode: String) {
    val isLight = mode == "light"
    val isAmoled = mode == "amoled"
    // Mode palettes: Light = bright day, Dark = sunset twilight, AMOLED = moonlit night.
    val skyTop = when { isLight -> Color(0xFF1E63C9); isAmoled -> Color(0xFF010409); else -> Color(0xFF1B2A6B) }
    val skyMid1 = when { isLight -> Color(0xFF4C97EA); isAmoled -> Color(0xFF050E1E); else -> Color(0xFF3D4E9E) }
    val skyMid2 = when { isLight -> Color(0xFF9FD4FF); isAmoled -> Color(0xFF0A1830); else -> Color(0xFFB65C7A) }
    val skyLow = when { isLight -> Color(0xFFD7F0FF); isAmoled -> Color(0xFF12233D); else -> Color(0xFFE88A5A) }
    val ridgeTop = when { isLight -> Color(0xFF9EC4F2); isAmoled -> Color(0xFF0D1B30); else -> Color(0xFF2A3F7E) }
    val ridgeMid = when { isLight -> Color(0xFF5A8FD4); isAmoled -> Color(0xFF081426); else -> Color(0xFF1F3268) }
    val ridgeLow = when { isLight -> Color(0xFF2F5FA6); isAmoled -> Color(0xFF050C18); else -> Color(0xFF16255C) }
    val peakTop = when { isLight -> Color(0xFFF8FCFF); isAmoled -> Color(0xFFA8BCDD); else -> Color(0xFFE9EFFF) }
    val peakMid1 = when { isLight -> Color(0xFFD7EAFF); isAmoled -> Color(0xFF5E769F); else -> Color(0xFF93A9D4) }
    val peakMid2 = when { isLight -> Color(0xFF7BA9E0); isAmoled -> Color(0xFF2A3E63); else -> Color(0xFF4A639C) }
    val peakLow = when { isLight -> Color(0xFF3F6FB5); isAmoled -> Color(0xFF14233F); else -> Color(0xFF2C4478) }
    val facetLit = when { isAmoled -> Color(0xFFC9D9F2); isLight -> Color.White; else -> Color(0xFFFFE9D9) }
    val facetShadow = when { isLight -> Color(0xFF6C9BD6); isAmoled -> Color(0xFF16263F); else -> Color(0xFF2A4478) }
    val litFactor = when { isLight -> 1f; isAmoled -> 0.30f; else -> 0.58f }
    val hillTop = when { isLight -> Color(0xFF2A7A6B); isAmoled -> Color(0xFF0A2A30); else -> Color(0xFF184E54) }
    val hillMid = when { isLight -> Color(0xFF13525B); isAmoled -> Color(0xFF061A22); else -> Color(0xFF0E3542) }
    val hillLow = when { isLight -> Color(0xFF0A3348); isAmoled -> Color(0xFF030E14); else -> Color(0xFF081F30) }
    val templeHillTop = when { isLight -> Color(0xFF2E8368); isAmoled -> Color(0xFF0B2E28); else -> Color(0xFF1D5A4C) }
    val templeHillMid = when { isLight -> Color(0xFF155A55); isAmoled -> Color(0xFF061F1C); else -> Color(0xFF103C34) }
    val templeHillLow = when { isLight -> Color(0xFF0A364A); isAmoled -> Color(0xFF03141C); else -> Color(0xFF0B2C3A) }
    val lakeTopC = when { isLight -> Color(0xFF6BB9EA); isAmoled -> Color(0xFF0A2A4A); else -> Color(0xFF3A6FB4) }
    val lakeMid1 = when { isLight -> Color(0xFF2E86C4); isAmoled -> Color(0xFF061B33); else -> Color(0xFF1E4E8E) }
    val lakeMid2 = when { isLight -> Color(0xFF155F9A); isAmoled -> Color(0xFF04101F); else -> Color(0xFF123463) }
    val lakeLow = when { isLight -> Color(0xFF0A3C70); isAmoled -> Color(0xFF020A18); else -> Color(0xFF0A2249) }
    val lakeBottom = when { isLight -> Color(0xFF051F4A); isAmoled -> Color(0xFF01060F); else -> Color(0xFF050F28) }
    val reflectionAlpha = when { isLight -> 0.34f; isAmoled -> 0.20f; else -> 0.26f }
    val cloudFactor = when { isLight -> 1f; isAmoled -> 0.18f; else -> 0.42f }
    val mistFactor = when { isLight -> 1f; isAmoled -> 0.35f; else -> 0.60f }
    val streakFactor = when { isLight -> 1f; isAmoled -> 0.55f; else -> 0.80f }
    val w = size.width
    val h = size.height
    val u = w / 390f // design unit for a 390dp-wide artboard

    // 1. Sky
    drawRect(
        brush = Brush.verticalGradient(
            0f to skyTop,
            0.24f to skyMid1,
            0.42f to skyMid2,
            0.58f to skyLow,
            startY = 0f,
            endY = h * 0.62f
        ),
        size = Size(w, h * 0.62f)
    )

    // 2. Celestial glow: day sun / sunset sun / night moon + stars.
    if (!isLight) {
        // Deterministic star field in the upper sky.
        for (i in 0 until 70) {
            val sxSeed = sin(i * 12.9898f) * 43758.5453f
            val sx = (sxSeed - kotlin.math.floor(sxSeed)) * w
            val sySeed = sin(i * 78.233f) * 12543.21f
            val sy = ((sySeed - kotlin.math.floor(sySeed)) * h * 0.30f)
            val sr = (1.1f + 1.3f * ((i * 7) % 5) / 4f) * u
            val sa = (if (isAmoled) 0.85f else 0.55f) * (0.55f + 0.45f * ((i * 13) % 7) / 6f)
            drawCircle(Color.White.copy(alpha = sa), sr, Offset(sx, sy))
        }
    }
    if (isAmoled) {
        // No circular moon / crescent disc in the background — clean starry sky only.
    } else {
        val sunCY = if (isLight) h * 0.31f else h * 0.44f
        val sunCore = if (isLight) Color(0xFFFFF6DC) else Color(0xFFFFE3B0)
        val sunMid = if (isLight) Color(0xFFFFE2A8) else Color(0xFFFF9E64)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(sunCore.copy(alpha = 0.95f), sunMid.copy(alpha = 0.40f), Color.Transparent),
                center = Offset(w * 0.30f, sunCY),
                radius = w * 0.40f
            ),
            radius = w * 0.40f,
            center = Offset(w * 0.30f, sunCY)
        )
    }

    // 3. Soft clouds
    fun cloud(cx: Float, cy: Float, scale: Float, alpha: Float) {
        val c = Color.White.copy(alpha = alpha * cloudFactor)
        drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx, cy), radius = 80f * u * scale), 80f * u * scale, Offset(cx, cy))
        drawOval(
            Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx + 55f * u * scale, cy + 14f * u * scale), radius = 90f * u * scale),
            topLeft = Offset(cx - 20f * u * scale, cy - 6f * u * scale),
            size = Size(170f * u * scale, 50f * u * scale)
        )
        drawOval(
            Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx - 58f * u * scale, cy + 16f * u * scale), radius = 72f * u * scale),
            topLeft = Offset(cx - 120f * u * scale, cy + 2f * u * scale),
            size = Size(130f * u * scale, 38f * u * scale)
        )
    }
    cloud(w * 0.16f, h * 0.12f, 1.20f, 0.52f)
    cloud(w * 0.76f, h * 0.10f, 1.05f, 0.42f)
    cloud(w * 0.58f, h * 0.22f, 0.80f, 0.34f)

    // 4. Distant blue ridge
    fun mountainPath(vararg pts: Pair<Float, Float>, closeY: Float): Path {
        val p = Path()
        p.moveTo(w * pts[0].first, h * pts[0].second)
        for (i in 1 until pts.size) p.lineTo(w * pts[i].first, h * pts[i].second)
        p.lineTo(w, h * closeY)
        p.lineTo(0f, h * closeY)
        p.close()
        return p
    }
    drawPath(
        mountainPath(
            0f to 0.44f, 0.08f to 0.375f, 0.17f to 0.405f, 0.27f to 0.35f, 0.36f to 0.385f,
            0.47f to 0.36f, 0.57f to 0.398f, 0.68f to 0.37f, 0.8f to 0.40f, 0.9f to 0.365f,
            1f to 0.395f, closeY = 0.63f
        ),
        brush = Brush.verticalGradient(
            listOf(ridgeTop, ridgeMid, ridgeLow),
            startY = h * 0.34f,
            endY = h * 0.62f
        )
    )

    // 5. Main snow-capped Himalayan range
    val mainPeak = mountainPath(
        0f to 0.475f, 0.055f to 0.435f, 0.115f to 0.45f, 0.185f to 0.36f, 0.25f to 0.30f,
        0.295f to 0.235f, 0.33f to 0.275f, 0.385f to 0.305f, 0.43f to 0.30f, 0.475f to 0.365f,
        0.52f to 0.425f, 0.60f to 0.445f, 0.69f to 0.42f, 0.8f to 0.45f, 0.9f to 0.405f,
        1f to 0.44f, closeY = 0.63f
    )
    drawPath(
        mainPeak,
        brush = Brush.verticalGradient(
            0f to peakTop,
            0.36f to peakMid1,
            0.70f to peakMid2,
            1f to peakLow,
            startY = h * 0.23f,
            endY = h * 0.62f
        )
    )
    // Snow face highlights (lit left faces) and blue rock shadows (right faces)
    fun facet(vararg pts: Pair<Float, Float>, color: Color) {
        val p = Path()
        p.moveTo(w * pts[0].first, h * pts[0].second)
        for (i in 1 until pts.size) p.lineTo(w * pts[i].first, h * pts[i].second)
        p.close()
        drawPath(p, color = color)
    }
    facet(0.295f to 0.235f, 0.25f to 0.30f, 0.272f to 0.345f, 0.29f to 0.305f, 0.335f to 0.33f, 0.33f to 0.275f, color = facetLit.copy(alpha = 0.92f * litFactor))
    facet(0.295f to 0.235f, 0.33f to 0.275f, 0.385f to 0.305f, 0.355f to 0.365f, 0.335f to 0.33f, color = facetShadow.copy(alpha = 0.62f))
    facet(0.185f to 0.36f, 0.25f to 0.30f, 0.272f to 0.345f, 0.232f to 0.39f, 0.205f to 0.42f, color = facetLit.copy(alpha = 0.78f * litFactor))
    facet(0.43f to 0.30f, 0.475f to 0.365f, 0.52f to 0.425f, 0.47f to 0.44f, 0.445f to 0.375f, color = facetShadow.copy(alpha = 0.55f))
    facet(0.43f to 0.30f, 0.385f to 0.305f, 0.41f to 0.35f, 0.435f to 0.335f, color = facetLit.copy(alpha = 0.72f * litFactor))
    facet(0.9f to 0.405f, 1f to 0.44f, 1f to 0.49f, 0.925f to 0.46f, color = facetShadow.copy(alpha = 0.48f))
    facet(0.9f to 0.405f, 0.855f to 0.43f, 0.88f to 0.465f, color = facetLit.copy(alpha = 0.65f * litFactor))

    // 6. Green midground hills + forest ridge
    val hills = mountainPath(
        0f to 0.50f, 0.12f to 0.475f, 0.24f to 0.50f, 0.36f to 0.515f, 0.48f to 0.495f,
        0.6f to 0.52f, 0.7f to 0.505f, 0.79f to 0.48f, 0.89f to 0.468f, 1f to 0.49f, closeY = 0.62f
    )
    drawPath(
        hills,
        brush = Brush.verticalGradient(
            listOf(hillTop, hillMid, hillLow),
            startY = h * 0.46f,
            endY = h * 0.62f
        )
    )

    // Pine forest dots on the midground ridge
    for (i in 0 until 46) {
        val fx = i / 45f
        if (fx in 0.68f..0.88f) continue // leave room for the temple hill
        val base = h * (0.515f + 0.014f * sin(i * 1.7f))
        val px = w * fx + u * 3f * sin(i * 2.3f)
        val th = h * (0.022f + 0.012f * ((i * 7) % 5) / 4f)
        drawPine(
            baseX = px,
            baseY = base,
            height = th,
            halfWidth = th * 0.30f,
            color = if (i % 3 == 0) Color(0xFF15594F) else Color(0xFF0D3F4B)
        )
    }

    // 7. Temple hillside on the right
    val templeHill = Path().apply {
        moveTo(w * 0.60f, h * 0.585f)
        cubicTo(w * 0.68f, h * 0.54f, w * 0.75f, h * 0.505f, w * 0.83f, h * 0.494f)
        cubicTo(w * 0.90f, h * 0.484f, w * 0.96f, h * 0.484f, w * 1.02f, h * 0.474f)
        lineTo(w * 1.02f, h * 0.63f)
        lineTo(w * 0.58f, h * 0.63f)
        close()
    }
    drawPath(
        templeHill,
        brush = Brush.verticalGradient(
            listOf(templeHillTop, templeHillMid, templeHillLow),
            startY = h * 0.47f,
            endY = h * 0.62f
        )
    )
    drawTemple(tx = w * 0.81f, ty = h * 0.492f, u = u * 1.15f)
    // Trees hugging the temple hill
    for (i in 0 until 9) {
        val fx = 0.66f + i * 0.04f
        val base = h * (0.55f - 0.006f * i) + u * 2f * sin(i * 2.1f)
        val th = h * 0.032f
        drawPine(baseX = w * fx, baseY = base, height = th, halfWidth = th * 0.30f, color = Color(0xFF0F4C4C))
    }
    for (i in 0 until 4) {
        val fx = 0.89f + i * 0.032f
        val base = h * (0.494f + i * 0.006f)
        val th = h * 0.030f
        drawPine(baseX = w * fx, baseY = base, height = th, halfWidth = th * 0.30f, color = Color(0xFF124A47))
    }

    // 8. Lake with reflected light
    val lakeTop = h * 0.575f
    drawRect(
        brush = Brush.verticalGradient(
            0f to lakeTopC,
            0.16f to lakeMid1,
            0.46f to lakeMid2,
            0.78f to lakeLow,
            1f to lakeBottom,
            startY = lakeTop,
            endY = h
        ),
        topLeft = Offset(0f, lakeTop),
        size = Size(w, h - lakeTop)
    )
    // Reflection of bright sky / snow in the middle of the lake
    val reflection = Path().apply {
        moveTo(w * 0.20f, lakeTop)
        lineTo(w * 0.62f, lakeTop)
        lineTo(w * 0.79f, h)
        lineTo(w * 0.06f, h)
        close()
    }
    drawPath(
        reflection,
        brush = Brush.verticalGradient(
            listOf(Color(0xFFDFF4FF).copy(alpha = reflectionAlpha), Color(0xFF8DD6FF).copy(alpha = reflectionAlpha * 0.35f), Color.Transparent),
            startY = lakeTop,
            endY = h * 0.93f
        )
    )
    // Mirror peak silhouette in the lake
    val mirror = Path().apply {
        moveTo(w * 0.22f, lakeTop)
        lineTo(w * 0.30f, h * 0.635f)
        lineTo(w * 0.36f, h * 0.60f)
        lineTo(w * 0.43f, h * 0.66f)
        lineTo(w * 0.55f, lakeTop)
        close()
    }
    drawPath(mirror, color = Color(0xFFB9E2FF).copy(alpha = 0.16f * (if (isAmoled) 0.6f else 1f)))
    // Sunset/moon glitter column on the water (dark + night modes).
    if (!isLight) {
        val colX = if (isAmoled) w * 0.78f else w * 0.30f
        val colColor = if (isAmoled) Color(0xFFDCEBFF) else Color(0xFFFF9E64)
        val column = Path().apply {
            moveTo(colX - w * 0.035f, lakeTop)
            lineTo(colX + w * 0.035f, lakeTop)
            lineTo(colX + w * 0.10f, h)
            lineTo(colX - w * 0.10f, h)
            close()
        }
        drawPath(
            column,
            brush = Brush.verticalGradient(
                listOf(colColor.copy(alpha = 0.38f), colColor.copy(alpha = 0.10f), Color.Transparent),
                startY = lakeTop,
                endY = h * 0.98f
            )
        )
    }

    // Warm reflection below the temple hill
    drawPath(
        Path().apply {
            moveTo(w * 0.72f, lakeTop)
            lineTo(w * 0.92f, lakeTop)
            lineTo(w * 1.02f, h * 0.96f)
            lineTo(w * 0.64f, h * 0.96f)
            close()
        },
        brush = Brush.verticalGradient(
            listOf(Color(0xFF173F57).copy(alpha = 0.42f), Color.Transparent),
            startY = lakeTop,
            endY = h * 0.95f
        )
    )

    // 9. Pine silhouettes on the near shoreline
    for (i in 0 until 11) {
        val fx = i * 0.022f - 0.015f
        val th = h * (0.075f + 0.032f * ((i * 5) % 4) / 3f)
        drawPine(baseX = w * fx, baseY = h * (1.06f - i * 0.002f), height = th, halfWidth = th * 0.30f, color = Color(0xFF062A3E), layered = false)
    }
    for (i in 0 until 8) {
        val fx = 1.02f - i * 0.026f
        val th = h * (0.060f + 0.026f * ((i * 3) % 4) / 3f)
        drawPine(baseX = w * fx, baseY = h * (1.035f - i * 0.001f), height = th, halfWidth = th * 0.30f, color = Color(0xFF072B40), layered = false)
    }

    // 10. Mist and shimmering water streaks
    drawRect(
        brush = Brush.horizontalGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.22f * mistFactor), Color.Transparent),
            startX = 0f,
            endX = w
        ),
        topLeft = Offset(0f, h * 0.552f),
        size = Size(w, h * 0.032f)
    )
    for (i in 0 until 44) {
        val t = i / 43f
        val ry = lakeTop + (h - lakeTop) * (0.05f + 0.90f * t.pow(1.35f))
        val rseed = sin(i * 12.9898f) * 43758.5453f
        val r = rseed - kotlin.math.floor(rseed)
        val rw = w * (0.035f + 0.22f * r)
        val rx = w * (0.06f + 0.88f * ((sin(i * 4.77f) * 0.5f + 0.5f)))
        val alpha = ((0.20f - 0.12f * t) * (0.55f + 0.45f * r) * streakFactor)
        drawRoundRect(
            color = if (i % 3 == 0) Color(0xFFB8ECFF).copy(alpha = alpha) else Color.White.copy(alpha = alpha),
            topLeft = Offset((rx - rw / 2f).coerceIn(0f, w), ry),
            size = Size(rw.coerceAtMost(w * 0.3f), (1.4f + 1.2f * r) * u),
            cornerRadius = CornerRadius(4f * u, 4f * u)
        )
    }
}

private fun DrawScope.drawPine(baseX: Float, baseY: Float, height: Float, halfWidth: Float, color: Color, layered: Boolean = true) {
    // Trunk
    drawRoundRect(
        color = Color(0xFF051C2B).copy(alpha = 0.9f),
        topLeft = Offset(baseX - halfWidth * 0.12f, baseY - height * 0.18f),
        size = Size(halfWidth * 0.24f, height * 0.22f),
        cornerRadius = CornerRadius(halfWidth * 0.10f, halfWidth * 0.10f)
    )
    val tiers = 4
    for (tier in 0 until tiers) {
        val topY = baseY - height + height * 0.17f * tier
        val bottomY = baseY - height * 0.10f - height * 0.12f * (tiers - 1 - tier)
        val tierHalf = halfWidth * (0.54f + 0.15f * tier)
        val p = Path().apply {
            moveTo(baseX, topY)
            lineTo(baseX + tierHalf, bottomY)
            lineTo(baseX - tierHalf, bottomY)
            close()
        }
        drawPath(p, color = color)
        if (!layered) continue
        val highlight = Path().apply {
            moveTo(baseX, topY)
            lineTo(baseX + tierHalf, bottomY)
            lineTo(baseX, bottomY)
            close()
        }
        drawPath(highlight, color = Color.White.copy(alpha = 0.035f))
    }
}

private fun DrawScope.drawTemple(tx: Float, ty: Float, u: Float) {
    // Warm halo behind the shrine
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFFFD892).copy(alpha = 0.30f), Color(0xFFFFB35C).copy(alpha = 0.10f), Color.Transparent),
            center = Offset(tx, ty - u * 24f),
            radius = u * 55f
        ),
        radius = u * 55f,
        center = Offset(tx, ty - u * 24f)
    )
    fun rect(cx: Float, top: Float, w: Float, h: Float, color: Color, radius: Float = 0f) {
        drawRoundRect(
            color = color,
            topLeft = Offset(cx - w / 2f, top),
            size = Size(w, h),
            cornerRadius = CornerRadius(radius, radius)
        )
    }
    fun roof(cx: Float, top: Float, bottom: Float, halfW: Float, color: Color) {
        val p = Path().apply {
            moveTo(cx - halfW * 1.18f, bottom - u * 1.6f)
            quadraticTo(cx - halfW * 0.80f, bottom - u * 0.2f, cx - halfW * 0.55f, bottom)
            lineTo(cx + halfW * 0.55f, bottom)
            quadraticTo(cx + halfW * 0.80f, bottom - u * 0.2f, cx + halfW * 1.18f, bottom - u * 1.6f)
            lineTo(cx + halfW * 0.72f, top)
            lineTo(cx - halfW * 0.72f, top)
            close()
        }
        drawPath(p, color = color)
        drawLine(
            color = Color(0xFFFFD37E).copy(alpha = 0.92f),
            start = Offset(cx - halfW * 0.70f, top + u * 0.4f),
            end = Offset(cx + halfW * 0.70f, top + u * 0.4f),
            strokeWidth = u * 1.6f,
            cap = StrokeCap.Round
        )
    }
    // Stone base / plinth
    rect(tx, ty - u * 5f, u * 58f, u * 7f, Color(0xFFD9C8A8))
    rect(tx, ty - u * 5f, u * 58f, u * 2.2f, Color(0xFFF0E2C4))
    // Lower sanctum
    rect(tx, ty - u * 23f, u * 34f, u * 19f, Color(0xFFF7EAD0), radius = u * 1.5f)
    rect(tx + u * 8.5f, ty - u * 23f, u * 17f, u * 19f, Color(0xFFD8BE97).copy(alpha = 0.75f), radius = u * 1.5f)
    // Door with warm light
    rect(tx, ty - u * 16f, u * 9f, u * 12f, Color(0xFF4A2318), radius = u * 4.4f)
    rect(tx, ty - u * 14.5f, u * 5.4f, u * 9.5f, Color(0xFFFFC768), radius = u * 2.6f)
    // Side windows
    rect(tx - u * 11.5f, ty - u * 16.5f, u * 4.6f, u * 6.6f, Color(0xFF4A2318), radius = u * 2.2f)
    rect(tx + u * 11.5f, ty - u * 16.5f, u * 4.6f, u * 6.6f, Color(0xFF4A2318), radius = u * 2.2f)
    rect(tx - u * 11.5f, ty - u * 15.8f, u * 3.0f, u * 5.0f, Color(0xFFFFCF7D), radius = u * 1.5f)
    rect(tx + u * 11.5f, ty - u * 15.8f, u * 3.0f, u * 5.0f, Color(0xFFFFCF7D), radius = u * 1.5f)
    // First roof tier
    roof(tx, ty - u * 30f, ty - u * 23f, u * 27f, Color(0xFFB9472F))
    // Second storey + roof
    rect(tx, ty - u * 38f, u * 23f, u * 9f, Color(0xFFF5E6CB), radius = u * 1.4f)
    rect(tx, ty - u * 35.5f, u * 7f, u * 5f, Color(0xFF4A2318), radius = u * 2.4f)
    rect(tx, ty - u * 34.8f, u * 4.2f, u * 3.6f, Color(0xFFFFC768), radius = u * 1.8f)
    roof(tx, ty - u * 44f, ty - u * 38f, u * 20f, Color(0xFFA63E29))
    // Third storey + roof
    rect(tx, ty - u * 50f, u * 13f, u * 7f, Color(0xFFF8ECD6), radius = u * 1.2f)
    roof(tx, ty - u * 55f, ty - u * 50f, u * 13f, Color(0xFF963322))
    // Golden spire + finial
    drawLine(Color(0xFFFFD37E), Offset(tx, ty - u * 55f), Offset(tx, ty - u * 65f), strokeWidth = u * 2.2f, cap = StrokeCap.Round)
    drawCircle(Color(0xFFFFE09B), radius = u * 2.4f, center = Offset(tx, ty - u * 65f))
    drawCircle(Color(0xFFFFF3CE), radius = u * 1.1f, center = Offset(tx, ty - u * 67.5f))
}

// ---------------------------------------------------------------------------
// Shared KayaUI building blocks
// ---------------------------------------------------------------------------

/** Lotus mark drawn as glowing gradient petals. */
@Composable
internal fun KayaLotus(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cx = size.width / 2f
        val base = size.height * 0.86f
        val petalColors = KayaLotusGradient
        fun petal(angle: Float, length: Float, halfWidth: Float, alpha: Float = 1f) {
            rotate(degrees = angle, pivot = Offset(cx, base)) {
                val p = Path().apply {
                    moveTo(cx, base)
                    cubicTo(cx + halfWidth, base - length * 0.30f, cx + halfWidth * 0.72f, base - length * 0.80f, cx, base - length)
                    cubicTo(cx - halfWidth * 0.72f, base - length * 0.80f, cx - halfWidth, base - length * 0.30f, cx, base)
                    close()
                }
                drawPath(
                    p,
                    brush = Brush.verticalGradient(
                        petalColors.map { it.copy(alpha = alpha) },
                        startY = base - length,
                        endY = base
                    )
                )
                drawPath(
                    p,
                    color = Color.White.copy(alpha = 0.34f * alpha),
                    style = Stroke(width = size.minDimension * 0.012f)
                )
            }
        }
        // Soft base glow
        drawOval(
            brush = Brush.radialGradient(
                listOf(KayaCyan.copy(alpha = 0.35f), Color.Transparent),
                center = Offset(cx, base),
                radius = size.minDimension * 0.6f
            ),
            topLeft = Offset(cx - size.width * 0.46f, base - size.height * 0.10f),
            size = Size(size.width * 0.92f, size.height * 0.22f)
        )
        petal(-64f, size.height * 0.50f, size.width * 0.15f, 0.88f)
        petal(64f, size.height * 0.50f, size.width * 0.15f, 0.88f)
        petal(-34f, size.height * 0.72f, size.width * 0.17f, 0.95f)
        petal(34f, size.height * 0.72f, size.width * 0.17f, 0.95f)
        petal(0f, size.height * 0.88f, size.width * 0.19f, 1f)
        // Inner bright highlight on center petal
        drawOval(
            color = Color.White.copy(alpha = 0.26f),
            topLeft = Offset(cx - size.width * 0.035f, base - size.height * 0.58f),
            size = Size(size.width * 0.07f, size.height * 0.34f)
        )
    }
}

/** Gradient "KayaAI" wordmark. */
@Composable
internal fun KayaWordmark(
    modifier: Modifier = Modifier,
    fontSize: Int = 28,
    fontWeight: FontWeight = FontWeight.Bold
) {
    Text(
        text = "KayaAI",
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF8CEBFF), Color(0xFF9FB7FF), Color(0xFFD49BFF), Color(0xFFE7AAFF))
                    ),
                    blendMode = BlendMode.SrcIn
                )
            },
        maxLines = 1,
        style = TextStyle(
            fontFamily = KayaFontFamily,
            fontSize = fontSize.sp,
            fontWeight = fontWeight,
            letterSpacing = (-0.4).sp
        )
    )
}

/** Circular gradient icon badge used on tiles, settings rows and headers. */
@Composable
internal fun KayaIconBadge(
    icon: ImageVector,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 21.dp,
    contentDescription: String? = null
) {
    Box(
        modifier = modifier
            .size(size)
            .shadow(10.dp, CircleShape, clip = false, ambientColor = colors.last().copy(alpha = 0.38f), spotColor = colors.last().copy(alpha = 0.38f))
            .clip(CircleShape)
            .background(Brush.linearGradient(colors))
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.46f), Color.White.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.14f))
                )
            )
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.16f))), CircleShape)
            .border(0.6.dp, Color.Black.copy(alpha = 0.16f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

/** Pill call-to-action with the signature cyan → violet gradient. */
@Composable
internal fun KayaGradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    colors: List<Color> = KayaPrimaryGradient
) {
    val shape = RoundedCornerShape(KayaRadii.pill)
    val alpha = if (enabled) 1f else 0.45f
    Box(
        modifier = modifier
            .shadow(if (enabled) 16.dp else 0.dp, shape, clip = false, ambientColor = colors.last().copy(alpha = 0.46f), spotColor = colors.last().copy(alpha = 0.46f))
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(colors[0].copy(alpha = alpha), colors[1 % colors.size].copy(alpha = alpha), colors.last().copy(alpha = alpha))
                )
            )
            .background(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.38f * alpha),
                    0.45f to Color.White.copy(alpha = 0.06f * alpha),
                    1f to Color.Black.copy(alpha = 0.14f * alpha)
                )
            )
            .border(
                1.1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.72f * alpha), Color.White.copy(alpha = 0.20f * alpha), Color.White.copy(alpha = 0.40f * alpha))
                ),
                shape
            )
            .iosPressFeedback(enabled = enabled, scale = 0.97f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * Animated equalizer bars with the signature cyan/violet gradient.
 * When [liveLevel] is supplied (mic RMS 0..1), the bars bounce faster and taller
 * as the user speaks louder; quiet/idle keeps them as calm dots.
 */
@Composable
internal fun KayaWaveform(
    modifier: Modifier = Modifier,
    barCount: Int = 22,
    colors: List<Color> = listOf(KayaCyan, KayaBlue, KayaViolet, KayaMagenta),
    level: Float = 0f,
    active: Boolean = true,
    liveLevel: (() -> Float)? = null
) {
    val transition = rememberInfiniteTransition(label = "waveform")
    val motion = LocalKayaMotionEnabled.current
    // Integer revolution count makes the wrap seamless; phaseState adds smooth
    // voice-driven acceleration without recomposing the whole screen per frame.
    val tick = transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(60_000, easing = LinearEasing)), label = "waveTick"
    )
    val phaseState = remember { DoubleArray(2) } // [extra phase, last time nanos]
    Canvas(modifier) {
        val live = liveLevel?.invoke()?.coerceIn(0f, 1f)
        val voice = (live ?: level).coerceIn(0f, 1f)
        val speaking = live != null && (live > 0.012f || active)
        val now = System.nanoTime()
        val dt = if (phaseState[1] == 0.0) 0.0 else ((now - phaseState[1]) / 1_000_000_000.0)
        phaseState[1] = now.toDouble()
        if (motion && dt > 0.0) {
            phaseState[0] = (phaseState[0] + dt.coerceAtMost(0.1) * (0.8 + voice * 12.0)) % (2 * PI)
        }
        val phase = if (motion) tick.value * (2 * PI).toFloat() * 32f + phaseState[0].toFloat() else 1.1f
        val n = barCount.coerceAtLeast(3)
        val gap = size.width / n
        val barW = gap * 0.48f
        val mid = size.height / 2f
        val brush = Brush.horizontalGradient(colors, startX = 0f, endX = size.width)
        for (i in 0 until n) {
            val wave = (sin(phase + i * 0.72f) * 0.5f + 0.5f)
            val wave2 = (cos(phase * 0.7f + i * 1.31f) * 0.5f + 0.5f)
            val amp = if (active || speaking) (0.20f + 0.48f * wave * (0.45f + 0.55f * wave2)) else 0.18f
            val height = size.height * (amp + voice * 0.58f * (0.35f + 0.65f * wave))
            val jitter = if (speaking) sin(phase * 1.4f + i * 0.9f) * voice * size.height * 0.20f else 0f
            val left = i * gap + (gap - barW) / 2f
            drawRoundRect(
                brush = brush,
                topLeft = Offset(left, mid - height / 2f + jitter),
                size = Size(barW, height.coerceAtLeast(size.height * 0.10f)),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

/** Large glowing voice orb with animated halo rings. */
@Composable
internal fun KayaVoiceOrb(
    modifier: Modifier = Modifier,
    size: Dp = 190.dp,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    iconSize: Dp = 46.dp
) {
    val motion = LocalKayaMotionEnabled.current
    val transition = rememberInfiniteTransition(label = "orbPulse")
    val pulse = transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "orbPulse"
    )
    val spin = transition.animateFloat(
        0f, 360f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "orbSpin"
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClickLabel = "Tap to talk", onClick = onClick) else it },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            // Outer glow
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(KayaBlue.copy(alpha = 0.46f), KayaViolet.copy(alpha = 0.22f), Color.Transparent),
                    center = c,
                    radius = r
                ),
                radius = r,
                center = c
            )
            // Pulsing halo rings
            val pulseNow = if (motion) pulse.value else 0.5f
            for (i in 0..1) {
                val ringR = r * (0.80f + 0.10f * pulseNow + i * 0.08f)
                drawCircle(
                    color = (if (i == 0) Color.White else KayaCyan).copy(alpha = 0.26f - i * 0.08f),
                    radius = ringR,
                    center = c,
                    style = Stroke(width = (1.6f - i * 0.4f).dp.toPx())
                )
            }
            rotate(if (motion) spin.value else 0f, pivot = c) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(KayaCyan, KayaViolet, KayaMagenta, KayaCyan), center = c),
                    startAngle = 0f, sweepAngle = 110f, useCenter = false,
                    topLeft = Offset(c.x - r * 0.88f, c.y - r * 0.88f),
                    size = Size(r * 1.76f, r * 1.76f),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.55f),
                    startAngle = 180f, sweepAngle = 45f, useCenter = false,
                    topLeft = Offset(c.x - r * 0.75f, c.y - r * 0.75f),
                    size = Size(r * 1.50f, r * 1.50f),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            // Sphere with glass depth
            val sphereR = r * (if (active) 0.60f + 0.03f * pulseNow else 0.58f)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFBFF6FF),
                        0.22f to Color(0xFF57CCFF),
                        0.52f to Color(0xFF546EFF),
                        0.80f to Color(0xFF8A51F5),
                        1.0f to Color(0xFF5B33B8)
                    ),
                    center = Offset(c.x - sphereR * 0.24f, c.y - sphereR * 0.28f),
                    radius = sphereR * 1.55f
                ),
                radius = sphereR,
                center = c
            )
            // Rim highlight
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.Transparent, Color.White.copy(alpha = 0.38f), Color.Transparent, Color.White.copy(alpha = 0.55f)),
                    center = c
                ),
                radius = sphereR,
                center = c,
                style = Stroke(width = 1.8.dp.toPx())
            )
            // Specular crescent
            drawArc(
                color = Color.White.copy(alpha = 0.44f),
                startAngle = 200f, sweepAngle = 70f, useCenter = false,
                topLeft = Offset(c.x - sphereR * 0.88f, c.y - sphereR * 0.88f),
                size = Size(sphereR * 1.76f, sphereR * 1.76f),
                style = Stroke(width = sphereR * 0.085f, cap = StrokeCap.Round)
            )
            // Inner core glow behind mic
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                    center = c,
                    radius = sphereR * 0.82f
                ),
                radius = sphereR * 0.82f,
                center = c
            )
        }
        Icon(
            Icons.Outlined.Mic,
            contentDescription = "Voice orb",
            tint = Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Compact top bar for primary tabs. */
@Composable
internal fun KayaTopBar(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = rememberGlassPalette()
    Row(
        modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                Modifier.size(42.dp)
                    .shadow(8.dp, CircleShape, clip = false, ambientColor = palette.shadow, spotColor = palette.shadow)
                    .clip(CircleShape)
                    .background(palette.surfaceStrong)
                    .background(palette.topSheen)
                    .border(BorderStroke(1.dp, palette.specularRim), CircleShape)
                    .iosPressFeedback()
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailing != null) trailing()
    }
}
