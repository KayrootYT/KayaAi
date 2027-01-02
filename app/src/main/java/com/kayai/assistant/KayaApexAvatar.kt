package com.kayai.assistant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Handle to drive the Apex avatar imperatively (for example replay the assembly intro).
 */
internal class KayaApexAvatarHandle {
    var replayToken by mutableIntStateOf(0)
        private set

    fun replayAssembly() {
        replayToken++
    }
}

private fun smoothEdge(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun frac(x: Float): Float = x - kotlin.math.floor(x)

private fun hash(i: Int, seed: Float): Float =
    frac(abs(sin(i * seed) * 43758.5453f))

/**
 * Per-particle randoms precomputed once. The draw loop used to call [hash]
 * (a sin) for every particle on every frame; tables make each frame cheap
 * and stable (same values, same look).
 */
private class ApexSeedTables {
    val starRx = FloatArray(70) { hash(it, 91.73f) }
    val starRy = FloatArray(70) { hash(it, 45.31f) }
    val ridgeS1 = FloatArray(2 * 4 * 38) { idx ->
        val j = idx % 38
        val layer = (idx / 38) % 4
        val side = idx / (38 * 4)
        hash(layer * 97 + j * 3 + side * 41, 12.9898f)
    }
    val ridgeS2 = FloatArray(2 * 4 * 38) { idx ->
        val j = idx % 38
        val layer = (idx / 38) % 4
        val side = idx / (38 * 4)
        hash(layer * 31 + j * 7 + side * 13, 78.233f)
    }
    val dustRx = FloatArray(90) { hash(it, 17.31f) }
    val dustRy = FloatArray(90) { hash(it, 63.97f) }
    val haloS1 = FloatArray(100) { hash(it, 12.9898f) }
    val haloS2 = FloatArray(100) { hash(it, 78.233f) }
    val haloS3 = FloatArray(100) { hash(it, 37.719f) }
    val farS1 = FloatArray(36) { hash(it + 500, 11.173f) }
    val farS2 = FloatArray(36) { hash(it + 500, 53.771f) }
    val orbS1 = FloatArray(34) { hash(it + 900, 21.37f) }
    val orbS2 = FloatArray(34) { hash(it + 900, 67.11f) }
    val orbS3 = FloatArray(34) { hash(it + 900, 39.53f) }
}

/**
 * Native Compose/Skia Apex energy avatar.
 *
 * Draws the holographic particle bust directly with Compose Canvas instead of a WebView/WebGL
 * surface, so it renders reliably on every Android device (including devices where WebGL inside
 * WebView shows a black canvas). Includes assembly intro, topographic cyan contours, amber face
 * heat-map, golden neck filaments, chest energy orb, particle halo, background waves, speaking
 * rings, status HUD and subtitles.
 */
@Composable
internal fun KayaApexAvatar(
    state: KayaVoiceState,
    level: Float,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    handle: KayaApexAvatarHandle? = null,
    interactive: Boolean = true,
    showHud: Boolean = true,
    showCaption: Boolean = true,
    onTap: (() -> Unit)? = null,
) {
    val resolvedHandle = handle ?: remember { KayaApexAvatarHandle() }

    val time = remember { mutableFloatStateOf(0f) }
    val assembly = remember { mutableFloatStateOf(0f) }
    val smoothLevel = remember { mutableFloatStateOf(0f) }
    val speakAmt = remember { mutableFloatStateOf(0f) }
    val listenAmt = remember { mutableFloatStateOf(0f) }
    val thinkAmt = remember { mutableFloatStateOf(0f) }
    val gazeX = remember { mutableFloatStateOf(0f) }
    val gazeY = remember { mutableFloatStateOf(0f) }
    val dragX = remember { mutableFloatStateOf(0f) }
    val dragY = remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val seeds = remember { ApexSeedTables() }
    val contourPaths = remember { List(160) { Path() } }

    LaunchedEffect(resolvedHandle) {
        var lastMs = 0L
        var lastToken = resolvedHandle.replayToken
        while (true) {
            val now = withFrameNanos { it }
            if (lastMs == 0L) lastMs = now
            val dt = ((now - lastMs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
            lastMs = now
            time.floatValue += dt

            val token = resolvedHandle.replayToken
            if (token != lastToken) {
                lastToken = token
                assembly.floatValue = 0f
            }
            if (assembly.floatValue < 1f) {
                assembly.floatValue = (assembly.floatValue + dt / 3.4f).coerceAtMost(1f)
            }
            val assembling = assembly.floatValue < 1f
            val targetLevel = if (assembling) 0.15f else level.coerceIn(0f, 1f)
            smoothLevel.floatValue += (targetLevel - smoothLevel.floatValue) * min(1f, dt * 11f)
            val st = if (assembling) KayaVoiceState.IDLE else state
            val speakTarget = if (st == KayaVoiceState.SPEAKING) 1f else 0f
            val listenTarget = if (st == KayaVoiceState.LISTENING || st == KayaVoiceState.THINKING) 1f else 0f
            speakAmt.floatValue += (speakTarget - speakAmt.floatValue) * min(1f, dt * 6f)
            listenAmt.floatValue += (listenTarget - listenAmt.floatValue) * min(1f, dt * 6f)
            val thinkTarget = if (st == KayaVoiceState.THINKING) 1f else 0f
            thinkAmt.floatValue += (thinkTarget - thinkAmt.floatValue) * min(1f, dt * 4f)

            // Gaze: eyes lead the head. Drag adds an offset that springs back on release.
            val tt = time.floatValue
            val gxTarget = when (st) {
                KayaVoiceState.THINKING -> 0.55f
                KayaVoiceState.SPEAKING -> sin(tt * 0.9f) * 0.25f
                KayaVoiceState.INTERRUPTED -> sin(tt * 28f) * 0.3f
                KayaVoiceState.LISTENING -> 0f
                else -> sin(tt * 0.31f) * 0.45f
            } + dragX.floatValue * 0.85f
            val gyTarget = when (st) {
                KayaVoiceState.THINKING -> -0.4f
                KayaVoiceState.SPEAKING -> sin(tt * 7f) * smoothLevel.floatValue * 0.35f
                KayaVoiceState.INTERRUPTED -> cos(tt * 26f) * 0.2f
                KayaVoiceState.LISTENING -> 0f
                else -> cos(tt * 0.23f) * 0.25f
            } + dragY.floatValue * 0.85f
            gazeX.floatValue += (gxTarget.coerceIn(-1f, 1f) - gazeX.floatValue) * min(1f, dt * 5f)
            gazeY.floatValue += (gyTarget.coerceIn(-1f, 1f) - gazeY.floatValue) * min(1f, dt * 5f)
            if (!dragging) {
                val decay = exp(-dt * 2.2f)
                dragX.floatValue *= decay
                dragY.floatValue *= decay
            }
        }
    }

    val currentState by rememberUpdatedState(state)
    val hudText by remember {
        derivedStateOf {
            val asm = assembly.floatValue
            if (asm < 0.999f) {
                "ASSEMBLING... ${(asm * 100f).toInt().coerceIn(0, 100)}%"
            } else {
                when (currentState) {
                    KayaVoiceState.SPEAKING -> {
                        val lvl = smoothLevel.floatValue
                        val intensity = when {
                            lvl > 0.42f -> "HIGH"
                            lvl > 0.18f -> "MEDIUM"
                            else -> "LOW"
                        }
                        "STATUS: SPEAKING  INTENSITY: $intensity"
                    }
                    KayaVoiceState.LISTENING, KayaVoiceState.INTERRUPTED -> "STATUS: LISTENING"
                    KayaVoiceState.THINKING -> "STATUS: THINKING"
                    else -> "STATUS: IDLE"
                }
            }
        }
    }

    val latestOnTap by rememberUpdatedState(onTap)
    val tapModifier = if (interactive) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false }
            ) { change, dragAmount ->
                change.consume()
                dragX.floatValue = (dragX.floatValue + dragAmount.x / size.width.coerceAtLeast(1).toFloat() * 2.4f).coerceIn(-1f, 1f)
                dragY.floatValue = (dragY.floatValue + dragAmount.y / size.height.coerceAtLeast(1).toFloat() * 2.4f).coerceIn(-1f, 1f)
            }
        }.then(
            Modifier.pointerInput(Unit) {
                detectTapGestures(onTap = { latestOnTap?.invoke() })
            }
        )
    } else {
        Modifier
    }

    Box(modifier.then(tapModifier)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val unit = min(w, h)
            val tall = h > w * 1.15f
            val cx = w / 2f
            val baseY = if (tall) h * 0.35f else h * 0.5f
            val t = time.floatValue
            val asm = assembly.floatValue.coerceIn(0f, 1f)
            val lvl = smoothLevel.floatValue.coerceIn(0f, 1f)
            val speak = speakAmt.floatValue.coerceIn(0f, 1f)
            val listen = listenAmt.floatValue.coerceIn(0f, 1f)
            val flicker = if (state == KayaVoiceState.INTERRUPTED) {
                0.72f + 0.28f * abs(sin(t * 9f))
            } else {
                1f
            }
            val energy = when (state) {
                KayaVoiceState.SPEAKING -> 0.55f + 0.45f * lvl
                KayaVoiceState.LISTENING -> 0.45f + 0.35f * lvl
                KayaVoiceState.THINKING -> 0.65f
                KayaVoiceState.INTERRUPTED -> 0.80f
                else -> 0.28f
            } * (if (asm < 1f) 0.55f else 1f)
            val reveal = smoothEdge(0.10f, 0.85f, asm)

            drawApexScene(
                w = w,
                h = h,
                unit = unit,
                tall = tall,
                cx = cx,
                baseY = baseY,
                t = t,
                asm = asm,
                lvl = lvl,
                speak = speak,
                listen = listen,
                think = thinkAmt.floatValue.coerceIn(0f, 1f),
                gazeX = gazeX.floatValue,
                gazeY = gazeY.floatValue,
                energy = energy,
                flicker = flicker,
                reveal = reveal,
                state = state,
                seeds = seeds,
                contourPaths = contourPaths,
            )
        }

        if (showHud) {
            Text(
                text = hudText,
                color = Color(0xFF35DCFF),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.3.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 16.dp),
                style = TextStyle(
                    shadow = Shadow(
                        color = Color(0xFF00C8FF).copy(alpha = 0.9f),
                        offset = Offset.Zero,
                        blurRadius = 9f,
                    )
                ),
            )
        }

        if (showCaption && !subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = Color.White,
                fontSize = 16.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
                style = TextStyle(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.95f),
                        offset = Offset(0f, 3f),
                        blurRadius = 8f,
                    )
                ),
            )
        }
    }
}

private fun bump(v: Float): Float {
    val a = 1f - v * v
    return if (a <= 0f) 0f else a * a
}

private fun DrawScope.drawApexScene(
    w: Float,
    h: Float,
    unit: Float,
    tall: Boolean,
    cx: Float,
    baseY: Float,
    t: Float,
    asm: Float,
    lvl: Float,
    speak: Float,
    listen: Float,
    energy: Float,
    flicker: Float,
    reveal: Float,
    state: KayaVoiceState,
    think: Float = 0f,
    gazeX: Float = 0f,
    gazeY: Float = 0f,
    seeds: ApexSeedTables,
    contourPaths: List<Path>,
) {
    val twoPi = (PI * 2.0).toFloat()
    fun sx(x: Float) = cx + x * unit
    fun sy(yUp: Float) = baseY - yUp * unit

    // Layered parallax from gaze/drag: face moves most, background least.
    val parX = gazeX * unit * 0.018f
    val parY = gazeY * unit * 0.014f
    val fbx = gazeX * 0.018f
    val fbyUp = -gazeY * 0.014f
    // Blink every ~3.7 s: smooth close-open over ~170 ms.
    val blinkCycle = frac(t / 3.7f)
    val blink = if (blinkCycle < 0.045f) {
        sin(blinkCycle / 0.045f * PI.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    // ------------------------------------------------------------------
    // 3D tilt: subtle rotation based on gaze drag for "depth" feel.
    // Map gaze (-1..1) to a tilt angle (-15..15 degrees) for per-axis rotation.
    val tiltX = gazeX * 15f
    val tiltY = -gazeY * 15f
    // Animated spin: slow continuous rotation for "alive" feel.
    val spinAngle = frac(t / 20f) * twoPi
    val cosT = cos(spinAngle)
    val sinT = sin(spinAngle)

    drawTransform {
        // Apply 3D spin rotation for "alive" feel.
        val spinDegrees = spinAngle * 180f / PI.toFloat()
        rotate(spinDegrees, cx, baseY)
        // Approximate 3D tilt: gazeX tilts vertically, gazeY tilts horizontally.
        val tiltScaleX = cos(tiltY).coerceIn(0.7f, 1.3f)
        val tiltScaleY = cos(tiltX).coerceIn(0.7f, 1.3f)
        scale(tiltScaleX, tiltScaleY)

        // ------------------------------------------------------------------
        // Transparent canvas: let the app's scenic background show through.
        // The avatar body below renders its own depth and glow.
        drawCircle(
        Brush.radialGradient(
            listOf(
                Color(0xFF0A6EE0).copy(alpha = (0.20f + 0.10f * energy).coerceIn(0f, 0.4f)),
                Color(0xFF0A4CA8).copy(alpha = 0.08f),
                Color.Transparent,
            ),
            center = Offset(cx, baseY - unit * 0.03f),
            radius = unit * 0.72f,
        ),
        radius = unit * 0.72f,
        center = Offset(cx, baseY - unit * 0.03f),
    )

    if (tall) {
        val waveGrow = smoothEdge(0.42f, 1f, asm)
        if (waveGrow > 0.01f) {
            // Sparse star dust across the sky.
            for (i in 0 until 70) {
                val rx = seeds.starRx[i]
                val ry = seeds.starRy[i]
                val px = rx * w
                val py = ry * h * 0.86f + sin(t * 0.25f + i) * unit * 0.004f
                val tw = 0.45f + 0.55f * sin(t * (0.8f + rx * 1.6f) + ry * 20f)
                val a = ((0.14f + 0.34f * ry) * tw * waveGrow).coerceIn(0f, 1f)
                if (a > 0.02f) {
                    drawCircle(
                        color = (if (i % 9 == 0) Color(0xFFFFB347) else Color(0xFF7FE4FF)).copy(alpha = a),
                        radius = unit * (0.0009f + 0.0016f * rx),
                        center = Offset(px, py),
                    )
                }
            }
            // Particle mountain waves behind the shoulders on both sides.
            for (side in 0..1) {
                val dir = if (side == 0) -1f else 1f
                for (layer in 0 until 4) {
                    val ridge = Path()
                    val dots = 38
                    val phase = layer * 1.4f + side * 2.1f
                    for (j in 0 until dots) {
                        val u = j / (dots - 1f)
                        val x = dir * (0.14f + u * 0.66f)
                        val ridgeY = -0.02f - layer * 0.064f - u * 0.16f +
                            sin(u * 7.4f + t * (0.38f + 0.07f * layer) + phase) * 0.055f +
                            sin(u * 15.2f - t * 0.34f + layer * 1.3f + side) * 0.019f
                        val px = sx(x) + parX * 0.3f
                        val py = sy(ridgeY)
                        if (j == 0) ridge.moveTo(px, py) else ridge.lineTo(px, py)
                        val s1 = seeds.ridgeS1[(side * 4 + layer) * 38 + j]
                        val s2 = seeds.ridgeS2[(side * 4 + layer) * 38 + j]
                        val jitterX = (s1 - 0.5f) * 0.022f * unit
                        val jitterY = (s2 - 0.5f) * 0.028f * unit
                        val tw = 0.45f + 0.55f * sin(t * (1.1f + 1.8f * s1) + j * 0.9f + layer)
                        val isGold = (layer == 1 || layer == 3) && s2 > 0.55f || s1 > 0.93f
                        val col = when {
                            isGold -> Color(0xFFFFA62B)
                            s1 > 0.72f -> Color(0xFFBFEFFF)
                            else -> Color(0xFF2EC8FF)
                        }
                        val alpha = ((0.28f + 0.42f * tw) * waveGrow * (0.72f + 0.28f * energy))
                            .coerceIn(0f, 1f)
                        drawCircle(
                            color = col.copy(alpha = (alpha * if (isGold) 0.95f else 0.8f).coerceIn(0f, 1f)),
                            radius = unit * (0.0014f + 0.0024f * s2),
                            center = Offset(px + jitterX, py + jitterY),
                        )
                        if (j % 3 == 0) {
                            drawCircle(
                                color = col.copy(alpha = (alpha * 0.55f).coerceIn(0f, 1f)),
                                radius = unit * (0.0028f + 0.0030f * s1),
                                center = Offset(px - jitterX * 0.7f, py - jitterY * 0.5f),
                            )
                        }
                    }
                    drawPath(
                        path = ridge,
                        color = if (layer == 1 || layer == 3) {
                            Color(0xFFFF9A1F).copy(alpha = 0.10f * waveGrow)
                        } else {
                            Color(0xFF2BB8FF).copy(alpha = 0.12f * waveGrow)
                        },
                        style = Stroke(width = unit * 0.0030f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Soft holographic halo behind the bust and sonar rings.
    // ------------------------------------------------------------------
    val haloAlpha = ((0.30f + 0.16f * energy) * flicker).coerceIn(0f, 0.5f)
    drawCircle(
        Brush.radialGradient(
            listOf(
                Color(0xFF0A7CFF).copy(alpha = haloAlpha),
                Color(0xFF35E6FF).copy(alpha = 0.10f),
                Color.Transparent,
            ),
            center = Offset(cx, baseY - unit * 0.05f),
            radius = unit * 0.62f,
        ),
        radius = unit * 0.62f,
        center = Offset(cx, baseY - unit * 0.05f),
    )

    val ringStrength = speak * 0.55f + listen * 0.22f
    if (ringStrength > 0.02f) {
        val ringCenter = Offset(cx, baseY - unit * 0.03f)
        for (i in 0 until 5) {
            val phase = frac(t * (0.22f + 0.20f * lvl) + i / 5f)
            val radius = unit * (0.24f + phase * 0.62f)
            val alpha = ((1f - phase) * ringStrength * 0.62f).coerceIn(0f, 1f)
            drawCircle(
                color = Color(0xFF35C8FF).copy(alpha = alpha * 0.45f),
                radius = radius,
                center = ringCenter,
                style = Stroke(width = unit * 0.011f),
            )
            drawCircle(
                color = Color(0xFF9FEFFF).copy(alpha = alpha),
                radius = radius,
                center = ringCenter,
                style = Stroke(width = unit * 0.0030f),
            )
        }
    }

    // ------------------------------------------------------------------
    // Bust silhouette: head, jaw, neck, broad shoulders and torso.
    // ------------------------------------------------------------------
    val body = Path().apply {
        moveTo(sx(0f), sy(0.345f))
        cubicTo(sx(0.060f), sy(0.345f), sx(0.102f), sy(0.315f), sx(0.120f), sy(0.262f))
        cubicTo(sx(0.134f), sy(0.222f), sx(0.136f), sy(0.166f), sx(0.128f), sy(0.118f))
        cubicTo(sx(0.123f), sy(0.084f), sx(0.106f), sy(0.054f), sx(0.086f), sy(0.030f))
        cubicTo(sx(0.072f), sy(0.014f), sx(0.064f), sy(-0.004f), sx(0.061f), sy(-0.034f))
        cubicTo(sx(0.059f), sy(-0.068f), sx(0.064f), sy(-0.104f), sx(0.080f), sy(-0.132f))
        cubicTo(sx(0.104f), sy(-0.164f), sx(0.176f), sy(-0.180f), sx(0.280f), sy(-0.208f))
        cubicTo(sx(0.392f), sy(-0.238f), sx(0.474f), sy(-0.318f), sx(0.492f), sy(-0.452f))
        cubicTo(sx(0.504f), sy(-0.560f), sx(0.510f), sy(-0.800f), sx(0.512f), sy(-1.700f))
        lineTo(sx(-0.512f), sy(-1.700f))
        cubicTo(sx(-0.510f), sy(-0.800f), sx(-0.504f), sy(-0.560f), sx(-0.492f), sy(-0.452f))
        cubicTo(sx(-0.474f), sy(-0.318f), sx(-0.392f), sy(-0.238f), sx(-0.280f), sy(-0.208f))
        cubicTo(sx(-0.176f), sy(-0.180f), sx(-0.104f), sy(-0.164f), sx(-0.080f), sy(-0.132f))
        cubicTo(sx(-0.064f), sy(-0.104f), sx(-0.059f), sy(-0.068f), sx(-0.061f), sy(-0.034f))
        cubicTo(sx(-0.064f), sy(-0.004f), sx(-0.072f), sy(0.014f), sx(-0.086f), sy(0.030f))
        cubicTo(sx(-0.106f), sy(0.054f), sx(-0.123f), sy(0.084f), sx(-0.128f), sy(0.118f))
        cubicTo(sx(-0.136f), sy(0.166f), sx(-0.134f), sy(0.222f), sx(-0.120f), sy(0.262f))
        cubicTo(sx(-0.102f), sy(0.315f), sx(-0.060f), sy(0.345f), sx(0f), sy(0.345f))
        close()
    }

    val edgeAlpha = smoothEdge(0.16f, 0.70f, asm)
    val interiorEndY = sy(if (tall) -1.02f else -0.78f)

    drawPath(
        path = body,
        brush = Brush.verticalGradient(
            0.0f to Color(0xFF0D4192).copy(alpha = (0.84f * edgeAlpha).coerceIn(0f, 1f)),
            0.42f to Color(0xFF0A2A66).copy(alpha = (0.78f * edgeAlpha).coerceIn(0f, 1f)),
            0.72f to Color(0xFF06183C).copy(alpha = (0.58f * edgeAlpha).coerceIn(0f, 1f)),
            1.0f to Color(0xFF041026).copy(alpha = 0f),
            startY = sy(0.36f),
            endY = interiorEndY,
        ),
        style = androidx.compose.ui.graphics.drawscope.Fill,
    )

    clipPath(body) {
        // soft inner blue depth glow
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color(0xFF1278FF).copy(alpha = (0.22f + 0.10f * energy) * edgeAlpha),
                    Color(0xFF0A3C96).copy(alpha = 0.08f * edgeAlpha),
                    Color.Transparent,
                ),
                center = Offset(cx, sy(0.10f)),
                radius = unit * 0.55f,
            ),
            radius = unit * 0.55f,
            center = Offset(cx, sy(0.10f)),
        )

        // --------------------------------------------------------------
        // Dense topographic cyan contour mesh across the whole bust.
        // --------------------------------------------------------------
        val contourAlpha = smoothEdge(0.32f, 0.90f, asm)
        if (contourAlpha > 0.01f) {
            val yTop = 0.344f
            val yBottom = if (tall) -1.12f else -0.72f
            val stepY = 0.0125f
            var yBase = yTop
            var idx = 0
            while (yBase >= yBottom) {
                val bottomFade = if (tall) smoothEdge(-1.10f, -0.74f, yBase) else 1f
                if (bottomFade > 0.01f) {
                    val path = contourPaths[idx]
                    path.reset()
                    var x = -0.53f
                    var first = true
                    val wavePhase1 = t * (0.65f + 0.35f * lvl + 0.85f * think) + idx * 0.24f
                    val wavePhase2 = t * 0.52f - idx * 0.17f
                    while (x <= 0.53f) {
                        var yy = yBase
                        if (yBase > -0.075f && yBase < 0.36f && abs(x - fbx) < 0.155f) {
                            val hx = ((x - fbx) / 0.138f).coerceIn(-1f, 1f)
                            val arch = kotlin.math.sqrt((1f - hx * hx).coerceAtLeast(0f))
                            val faceUp = ((yBase - (0.145f + fbyUp)) / 0.150f).coerceIn(-1f, 1f)
                            yy += 0.036f * arch * faceUp
                            yy += 0.021f * bump((x - fbx) / 0.036f) * bump((yBase - (0.128f + fbyUp)) / 0.085f)
                            yy -= 0.010f * bump((abs(x - fbx) - 0.052f) / 0.028f) * bump((yBase - (0.176f + fbyUp)) / 0.034f)
                            yy -= 0.007f * bump((x - fbx) / 0.040f) * bump((yBase - (0.046f + fbyUp)) / 0.030f)
                        }
                        yy += sin(x * 26f + wavePhase1 + yBase * 26f) * 0.0042f
                        yy += sin(x * 13f - wavePhase2 + yBase * 41f) * 0.0023f

                        val px = sx(x)
                        val py = sy(yy)
                        if (first) {
                            path.moveTo(px, py)
                            first = false
                        } else {
                            path.lineTo(px, py)
                        }
                        x += 0.033f
                    }
                    val baseAlpha = when {
                        idx % 5 == 0 -> 0.56f
                        idx % 3 == 0 -> 0.36f
                        else -> 0.22f
                    }
                    val headBoost = if (yBase > -0.04f) 1.22f else 1f
                    val a = (contourAlpha * bottomFade * baseAlpha * headBoost * (0.78f + 0.34f * energy) * flicker)
                        .coerceIn(0f, 1f)
                    if (a > 0.01f) {
                        if (idx % 5 == 0) {
                            drawPath(
                                path = path,
                                color = Color(0xFF1FA8FF).copy(alpha = a * 0.38f),
                                style = Stroke(width = unit * 0.0085f, cap = StrokeCap.Round),
                            )
                        }
                        drawPath(
                            path = path,
                            color = (if (idx % 7 == 0) Color(0xFF8CEBFF) else Color(0xFF35D6FF)).copy(alpha = a),
                            style = Stroke(
                                width = unit * if (idx % 5 == 0) 0.0029f else 0.0021f,
                                cap = StrokeCap.Round,
                            ),
                        )
                    }
                }
                yBase -= stepY
                idx++
            }
        }

        // --------------------------------------------------------------
        // Sparkling energy dust inside the body.
        // --------------------------------------------------------------
        if (contourAlpha > 0.01f) {
            for (i in 0 until 90) {
                val rx = seeds.dustRx[i]
                val ry = seeds.dustRy[i]
                val bx = (rx - 0.5f) * 0.92f
                val by = 0.32f - ry * 1.05f
                val insideFace = by > 0.005f && by < 0.285f &&
                    (bx * bx) / (0.092f * 0.092f) + ((by - 0.14f) * (by - 0.14f)) / (0.132f * 0.132f) < 1f
                if (!insideFace) {
                    val tw = 0.35f + 0.65f * abs(sin(t * (1.0f + 2.2f * rx) + i * 1.9f))
                    val driftX = sin(t * (0.5f + 0.6f * ry) + i) * 0.008f
                    val driftY = cos(t * (0.4f + 0.5f * rx) + i * 1.3f) * 0.007f
                    val col = when {
                        rx > 0.90f -> Color(0xFFFFB347)
                        ry > 0.72f -> Color(0xFFD6F8FF)
                        else -> Color(0xFF35D6FF)
                    }
                    val a = (contourAlpha * tw * (0.42f + 0.35f * energy)).coerceIn(0f, 1f)
                    if (a > 0.03f) {
                        drawCircle(
                            color = col.copy(alpha = a),
                            radius = unit * (0.0014f + 0.0024f * ry),
                            center = Offset(sx(bx + driftX), sy(by + driftY)),
                        )
                    }
                }
            }
        }

        // --------------------------------------------------------------
        // Amber / gold face heat-map with rippling scan lines.
        // --------------------------------------------------------------
        val faceCx = sx(0f) + parX
        val faceCy = sy(0.142f) + parY
        val faceRx = 0.096f * unit
        val faceRy = 0.132f * unit
        val faceRyAdj = faceRy * (1f - 0.5f * blink)
        val faceReveal = smoothEdge(0.45f, 0.96f, asm)
        val facePower = ((0.55f + 0.45f * faceReveal) * (0.80f + 0.38f * lvl + 0.10f * speak) * flicker)
            .coerceIn(0f, 1f)
        if (facePower > 0.01f) {
            drawOval(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFFFFF8C4).copy(alpha = (0.95f * facePower).coerceIn(0f, 1f)),
                        Color(0xFFFFCF3A).copy(alpha = (0.86f * facePower).coerceIn(0f, 1f)),
                        Color(0xFFFF9A1F).copy(alpha = (0.66f * facePower).coerceIn(0f, 1f)),
                        Color(0xFFFF5A0A).copy(alpha = (0.34f * facePower).coerceIn(0f, 1f)),
                        Color(0xFFFF4A00).copy(alpha = 0f),
                    ),
                    center = Offset(faceCx, faceCy - faceRy * 0.15f),
                    radius = faceRy * 1.28f,
                ),
                topLeft = Offset(faceCx - faceRx, faceCy - faceRyAdj),
                size = Size(faceRx * 2f, faceRyAdj * 2f),
            )
            val faceClip = Path().apply {
                addOval(Rect(faceCx - faceRx, faceCy - faceRyAdj, faceCx + faceRx, faceCy + faceRyAdj))
            }
            clipPath(faceClip) {
                val scanStep = 0.0092f * unit
                var fy = faceCy - faceRyAdj
                var fi = 0
                while (fy <= faceCy + faceRyAdj) {
                    val path = Path()
                    var fx = faceCx - faceRx
                    var first = true
                    while (fx <= faceCx + faceRx) {
                        val nx = (fx - faceCx) / faceRx
                        val arch = kotlin.math.sqrt((1f - nx * nx).coerceAtLeast(0f))
                        val fy2 = fy +
                            sin(fx * 0.058f + t * (1.4f + 1.1f * lvl) + fi * 0.75f) * (0.0042f * unit) +
                            arch * sin(t * 1.7f + fi * 0.55f) * (0.0028f * unit)
                        if (first) {
                            path.moveTo(fx, fy2)
                            first = false
                        } else {
                            path.lineTo(fx, fy2)
                        }
                        fx += faceRx * 0.14f
                    }
                    val a = (facePower * (if (fi % 2 == 0) 0.60f else 0.30f)).coerceIn(0f, 1f)
                    drawPath(
                        path = path,
                        color = Color(0xFFFFF3BC).copy(alpha = a),
                        style = Stroke(width = unit * 0.0020f, cap = StrokeCap.Round),
                    )
                    fy += scanStep
                    fi++
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color(0xFFFFF6A8).copy(alpha = (0.42f * facePower * (0.8f + 0.4f * lvl)).coerceIn(0f, 1f)),
                            Color.Transparent,
                        ),
                        center = Offset(faceCx, faceCy),
                        radius = faceRx * 0.85f,
                    ),
                    radius = faceRx * 0.85f,
                    center = Offset(faceCx, faceCy),
                )
            }
        }

        // Speaking mouth glow: opens with level, rides the gaze offset.
        if (speak > 0.02f) {
            val mouthOpen = speak * (0.35f + 0.65f * lvl) * (0.75f + 0.25f * sin(t * 11f))
            val mouthW = unit * 0.054f * (0.8f + 0.2f * speak)
            val mouthH = unit * (0.004f + 0.016f * mouthOpen)
            val mouthCenter = Offset(faceCx, sy(0.052f + fbyUp))
            drawOval(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFFFFF3BC).copy(alpha = (0.85f * speak * faceReveal).coerceIn(0f, 1f)),
                        Color(0xFFFF9A1F).copy(alpha = (0.50f * speak * faceReveal).coerceIn(0f, 1f)),
                        Color.Transparent,
                    ),
                    center = mouthCenter,
                    radius = mouthW,
                ),
                topLeft = Offset(mouthCenter.x - mouthW / 2f, mouthCenter.y - mouthH / 2f),
                size = Size(mouthW, mouthH),
            )
        }

        // --------------------------------------------------------------
        // Golden energy filaments branching down the neck to the chest.
        // --------------------------------------------------------------
        val neckAlpha = smoothEdge(0.28f, 0.84f, asm)
        if (neckAlpha > 0.01f) {
            val orbY = -0.302f
            for (side in 0..1) {
                val sgn = if (side == 0) -1f else 1f
                for (k in 0 until 3) {
                    val startX = sgn * (0.016f + k * 0.015f)
                    val startY = -0.012f - k * 0.030f
                    val path = Path()
                    val steps = 22
                    var first = true
                    for (st in 0..steps) {
                        val f = st / steps.toFloat()
                        val yUp = startY + (orbY - startY) * f
                        val converge = (1f - f) * (1f - f)
                        val wiggle = sin(yUp * 56f + t * 1.7f + k * 1.3f + side * 2.2f) * 0.011f * (1f - f * 0.65f) +
                            sin(yUp * 112f - t * 2.1f + k * 1.9f) * 0.0045f * (1f - f * 0.5f)
                        val x = startX * converge + wiggle + sgn * 0.004f * (1f - f) * f
                        val px = sx(x)
                        val py = sy(yUp)
                        if (first) {
                            path.moveTo(px, py)
                            first = false
                        } else {
                            path.lineTo(px, py)
                        }
                    }
                    val a = (neckAlpha * (0.78f + 0.22f * lvl)).coerceIn(0f, 1f)
                    drawPath(
                        path = path,
                        color = Color(0xFFFF8A1F).copy(alpha = 0.20f * a),
                        style = Stroke(width = unit * 0.017f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = path,
                        color = Color(0xFFF0A826).copy(alpha = 0.62f * a),
                        style = Stroke(width = unit * 0.0052f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = path,
                        color = Color(0xFFFFE6A0).copy(alpha = 0.92f * a),
                        style = Stroke(width = unit * 0.0019f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    val emberPhase = frac(t * 0.36f + k * 0.31f + side * 0.5f)
                    val ef = emberPhase
                    val eyUp = startY + (orbY - startY) * ef
                    val eX = startX * (1f - ef) * (1f - ef) + sgn * 0.004f * (1f - ef) * ef
                    val eA = a * (0.55f + 0.45f * sin(ef * PI.toFloat()))
                    drawCircle(
                        color = Color(0xFFFFF2C0).copy(alpha = (0.85f * eA).coerceIn(0f, 1f)),
                        radius = unit * 0.0048f,
                        center = Offset(sx(eX), sy(eyUp)),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Glowing cyan rim around head, neck and shoulders (fades down torso).
    // ------------------------------------------------------------------
    if (edgeAlpha > 0.01f) {
        val rimStart = sy(0.352f)
        val rimEnd = sy(if (tall) -0.92f else -0.66f)
        fun rimBrush(alpha: Float, color: Color) = Brush.verticalGradient(
            0.0f to color.copy(alpha = alpha.coerceIn(0f, 1f)),
            0.42f to color.copy(alpha = (alpha * 0.95f).coerceIn(0f, 1f)),
            0.72f to color.copy(alpha = (alpha * 0.45f).coerceIn(0f, 1f)),
            1.0f to color.copy(alpha = 0f),
            startY = rimStart,
            endY = rimEnd,
        )
        val cyan = Color(0xFF35E6FF)
        val core = Color(0xFFD4FAFF)
        drawPath(
            path = body,
            brush = rimBrush(0.10f * edgeAlpha * flicker, cyan),
            style = Stroke(width = unit * 0.042f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            brush = rimBrush(0.26f * edgeAlpha * flicker, cyan),
            style = Stroke(width = unit * 0.019f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            brush = rimBrush(0.62f * edgeAlpha * flicker, Color(0xFF7FEFFF)),
            style = Stroke(width = unit * 0.0085f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            brush = rimBrush(0.98f * edgeAlpha * flicker, core),
            style = Stroke(width = unit * 0.0036f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // ------------------------------------------------------------------
    // Particle fringe / halo around the head.
    // ------------------------------------------------------------------
    val particleReveal = smoothEdge(0.08f, 0.95f, asm)
    val headCy = sy(0.150f)
    for (i in 0 until 100) {
        val s1 = seeds.haloS1[i]
        val s2 = seeds.haloS2[i]
        val s3 = seeds.haloS3[i]
        val ang = s1 * twoPi + t * (0.03f + 0.06f * s2 + 0.5f * think + 0.3f * listen)
        val spread = s2 * s2 * 0.068f
        val tx = cx + cos(ang) * (0.130f + spread) * unit * 0.95f
        val ty = headCy + sin(ang) * (0.198f + spread * 1.08f) * unit
        val cloudAng = s2 * twoPi + t * (0.55f + 1.0f * s3) + (1f - asm) * 2.2f
        val cloudR = unit * (0.10f + 0.36f * s1) * (0.72f - 0.28f * asm)
        val cxp = cx + cos(cloudAng) * cloudR
        val cyp = baseY - unit * 0.06f + sin(cloudAng) * cloudR
        val e = smoothEdge(0.05f, 0.90f, asm)
        val x = cxp + (tx - cxp) * e
        val y = cyp + (ty - cyp) * e
        val twinkle = 0.55f + 0.45f * sin(t * (1.3f + 2.4f * s3) + s1 * 11f)
        val alpha = ((0.35f + 0.55f * particleReveal * (0.55f + 0.45f * energy)) * twinkle)
            .coerceIn(0f, 1f)
        val color = when {
            s2 > 0.90f -> Color(0xFFFFA62B)
            s3 > 0.80f -> Color(0xFFD8F6FF)
            else -> Color(0xFF35D6FF)
        }
        val radius = unit * (0.0013f + 0.0026f * s1) * (0.8f + 0.6f * twinkle)
        drawCircle(
            color = color.copy(alpha = (alpha * if (s2 > 0.90f) 0.95f else 0.82f).coerceIn(0f, 1f)),
            radius = radius,
            center = Offset(x, y),
        )
    }
    // Wider distant halo dust.
    for (i in 0 until 36) {
        val s1 = seeds.farS1[i]
        val s2 = seeds.farS2[i]
        val ang = s1 * twoPi + t * (0.06f + 0.10f * s2)
        val dist = unit * (0.24f + 0.28f * s1)
        val x = cx + cos(ang) * dist * 0.92f
        val y = headCy + sin(ang) * dist * 1.05f
        val tw = 0.4f + 0.6f * sin(t * (0.9f + 1.7f * s2) + i * 2.1f)
        val a = (particleReveal * (0.16f + 0.26f * s2) * tw).coerceIn(0f, 1f)
        if (a > 0.02f && y > 0f && y < h && x > 0f && x < w) {
            drawCircle(
                color = (if (s2 > 0.86f) Color(0xFFFFB347) else Color(0xFF59DBFF)).copy(alpha = a),
                radius = unit * (0.0011f + 0.0018f * s1),
                center = Offset(x, y),
            )
        }
    }

    // ------------------------------------------------------------------
    // 3D shadow beneath the avatar – gives a grounding sense of depth.
    // ------------------------------------------------------------------
    val shadowAlpha = (0.12f + 0.08f * energy).coerceIn(0f, 0.3f)
    if (shadowAlpha > 0.02f) {
        val shadowX = cx - unit * 0.15f
        val shadowW = unit * 1.3f
        val shadowH = unit * 0.25f
        val shadowPath = Path().apply {
            moveTo(shadowX, baseY)
            cubicTo(
                shadowX + shadowW * 0.25f, baseY + shadowH * 0.3f,
                shadowX + shadowW * 0.75f, baseY + shadowH * 0.3f,
                shadowX + shadowW, baseY + shadowH
            )
            lineTo(shadowX + shadowW, baseY + shadowH + unit * 0.05f)
            cubicTo(
                shadowX + shadowW * 0.75f, baseY + shadowH + unit * 0.1f,
                shadowX + shadowW * 0.25f, baseY + shadowH + unit * 0.1f,
                shadowX, baseY + shadowH + unit * 0.05f
            )
            close()
        }
        drawPath(
            path = shadowPath,
            brush = Brush.linearGradient(
                listOf(
                    Color(0x0A000000).copy(alpha = shadowAlpha),
                    Color(0x00000000).copy(alpha = 0f),
                ),
                start = Offset(0f, 0f),
                end = Offset(shadowW, shadowH),
            ),
        )
    }

    // ------------------------------------------------------------------
    // Chest energy orb: particle cluster + soft vertical beam.
    // ------------------------------------------------------------------
    val orbCenter = Offset(sx(0f), sy(-0.302f))
    val orbPulse = 1f + 0.10f * sin(t * 2.4f) + 0.32f * lvl + 0.18f * think * sin(t * 7f)
    val orbReveal = smoothEdge(0.30f, 0.90f, asm)
    if (orbReveal > 0.01f) {
        val beam = Path().apply {
            moveTo(orbCenter.x - unit * 0.020f, orbCenter.y)
            lineTo(orbCenter.x + unit * 0.020f, orbCenter.y)
            lineTo(orbCenter.x + unit * 0.004f, sy(0.02f))
            lineTo(orbCenter.x - unit * 0.004f, sy(0.02f))
            close()
        }
        drawPath(
            path = beam,
            brush = Brush.verticalGradient(
                listOf(
                    Color(0xFF7FE8FF).copy(alpha = (0.20f * orbPulse * orbReveal).coerceAtMost(0.42f)),
                    Color(0xFF35B8FF).copy(alpha = 0.05f * orbReveal),
                    Color.Transparent,
                ),
                startY = orbCenter.y,
                endY = sy(0.02f),
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color(0xFFE8FCFF).copy(alpha = 0.75f * orbReveal),
                    Color(0xFF7FE8FF).copy(alpha = 0.55f * orbReveal),
                    Color(0xFF0A7CFF).copy(alpha = 0.22f * orbReveal),
                    Color.Transparent,
                ),
                center = orbCenter,
                radius = unit * 0.16f * orbPulse,
            ),
            radius = unit * 0.16f * orbPulse,
            center = orbCenter,
        )
        for (i in 0 until 34) {
            val s1 = seeds.orbS1[i]
            val s2 = seeds.orbS2[i]
            val s3 = seeds.orbS3[i]
            val a = s2 * twoPi + t * (0.5f + 1.1f * s3)
            val rr = unit * (0.004f + 0.044f * s1 * s1) * orbPulse
            val tw = 0.5f + 0.5f * sin(t * (1.6f + 2.2f * s3) + i * 1.7f)
            val col = when {
                s3 > 0.85f -> Color(0xFFFFE39A)
                s3 > 0.55f -> Color(0xFFE8FCFF)
                else -> Color(0xFF5CD8FF)
            }
            drawCircle(
                color = col.copy(alpha = (orbReveal * (0.45f + 0.5f * tw)).coerceIn(0f, 1f)),
                radius = unit * (0.0016f + 0.0032f * s2),
                center = Offset(orbCenter.x + cos(a) * rr, orbCenter.y + sin(a) * rr * 0.9f),
            )
        }
        drawCircle(
            color = Color(0xFFF2FDFF).copy(alpha = 0.98f * orbReveal),
            radius = unit * 0.0105f * (0.9f + 0.25f * orbPulse),
            center = orbCenter,
        )
    }
    }   // close drawTransform — applies spin + 3D tilt to the whole avatar
}

/**
 * Full-screen Apex avatar preview with demo state controls. Uses the same native avatar that
 * drives Home / Live Voice when Apex is the selected character.
 */
@Composable
internal fun KayaApexAvatarScreen(onBack: () -> Unit, onOpenLiveVoice: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    val handle = remember { KayaApexAvatarHandle() }
    var demoState by remember { mutableStateOf(KayaVoiceState.IDLE) }
    val demoLevel = when (demoState) {
        KayaVoiceState.SPEAKING -> 0.62f
        KayaVoiceState.LISTENING -> 0.14f
        else -> 0f
    }
    val demoLine = "Main yahan hoon, Kaya. Aapki awaaz sun rahi hoon."

    Box(Modifier.fillMaxSize().background(Color(0xFF050A18))) {
        KayaApexAvatar(
            state = demoState,
            level = demoLevel,
            handle = handle,
            onTap = onOpenLiveVoice,
            modifier = Modifier.fillMaxSize(),
        )

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Text("‹ Back", color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        GlassCard(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .navigationBarsPadding().padding(horizontal = 14.dp, vertical = 12.dp),
            corner = 24.dp,
            strong = true
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Apex Energy Avatar",
                    color = colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Text(
                    "Tap avatar to start live voice, drag karke ghumao, ya neeche state chuno. Yehi live avatar Home / Voice screen par Apex character ke saath chalta hai.",
                    color = colors.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(
                        label = "Idle",
                        accent = Color(0xFF7FB6FF),
                        active = demoState == KayaVoiceState.IDLE,
                        onClick = { demoState = KayaVoiceState.IDLE }
                    )
                    GlassPill(
                        label = "Listening",
                        accent = Color(0xFF35DCFF),
                        active = demoState == KayaVoiceState.LISTENING,
                        onClick = { demoState = KayaVoiceState.LISTENING }
                    )
                    GlassPill(
                        label = "Speaking",
                        accent = Color(0xFFFFB347),
                        active = demoState == KayaVoiceState.SPEAKING,
                        onClick = { demoState = KayaVoiceState.SPEAKING }
                    )
                }
                if (demoState == KayaVoiceState.SPEAKING) {
                    Text(
                        "“$demoLine”",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                }
                KayaGradientButton(
                    text = "Start Live Voice",
                    onClick = onOpenLiveVoice,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            demoState = KayaVoiceState.IDLE
                            handle.replayAssembly()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Replay Assembly", maxLines = 1) }
                    KayaGradientButton(
                        text = if (demoState == KayaVoiceState.SPEAKING) "Stop Speaking" else "Test Speaking",
                        onClick = {
                            demoState = if (demoState == KayaVoiceState.SPEAKING) KayaVoiceState.LISTENING
                            else KayaVoiceState.SPEAKING
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
