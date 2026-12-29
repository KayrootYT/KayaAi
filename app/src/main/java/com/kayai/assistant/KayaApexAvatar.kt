package com.kayai.assistant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
            detectTapGestures(onTap = { latestOnTap?.invoke() })
        }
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
                energy = energy,
                flicker = flicker,
                reveal = reveal,
                state = state,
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
) {
    val twoPi = (PI * 2.0).toFloat()
    fun sx(x: Float) = cx + x * unit
    fun sy(yUp: Float) = baseY - yUp * unit

    // ------------------------------------------------------------------
    // Deep navy full-screen backdrop with slow topographic energy waves.
    // ------------------------------------------------------------------
    if (tall) {
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF07112B), Color(0xFF0A1C40), Color(0xFF040A18)),
                startY = 0f,
                endY = h,
            ),
            size = Size(w, h),
        )
        drawCircle(
            Brush.radialGradient(
                listOf(
                    Color(0xFF0A7CFF).copy(alpha = 0.24f),
                    Color(0xFF0A7CFF).copy(alpha = 0.08f),
                    Color.Transparent,
                ),
                center = Offset(cx, baseY),
                radius = unit * 0.70f,
            ),
            radius = unit * 0.70f,
            center = Offset(cx, baseY),
        )
        val waveGrow = smoothEdge(0.50f, 1f, asm)
        if (waveGrow > 0.01f) {
            for (i in 0 until 6) {
                val path = Path()
                val base = h * (0.58f + i * 0.042f)
                var x = -8f
                var first = true
                while (x <= w + 8f) {
                    val nx = x / w
                    val y = base +
                        sin(nx * 6.2f * twoPi + t * (0.38f + i * 0.05f) + i * 1.35f) * (unit * 0.050f) +
                        sin(nx * 13.0f * twoPi - t * 0.42f + i * 0.7f) * (unit * 0.018f)
                    if (first) {
                        path.moveTo(x, y)
                        first = false
                    } else {
                        path.lineTo(x, y)
                    }
                    x += w / 28f
                }
                val alpha = ((0.24f - i * 0.024f) * waveGrow * (0.85f + 0.35f * energy))
                    .coerceIn(0f, 1f)
                val color = if (i == 2 || i == 4) Color(0xFFFF9A1F) else Color(0xFF2BB8FF)
                drawPath(
                    path = path,
                    color = color.copy(alpha = alpha),
                    style = Stroke(width = unit * 0.0036f, cap = StrokeCap.Round),
                )
            }
        }
    }

    // Soft holographic halo behind the bust.
    drawCircle(
        Brush.radialGradient(
            listOf(
                Color(0xFF0A7CFF).copy(alpha = ((0.28f + 0.14f * energy) * flicker).coerceIn(0f, 0.5f)),
                Color(0xFF35E6FF).copy(alpha = 0.10f),
                Color.Transparent,
            ),
            center = Offset(cx, baseY - unit * 0.06f),
            radius = unit * 0.58f,
        ),
        radius = unit * 0.58f,
        center = Offset(cx, baseY - unit * 0.06f),
    )

    // Expanding sound rings while speaking / listening.
    val ringStrength = speak * 0.55f + listen * 0.22f
    if (ringStrength > 0.02f) {
        val ringCenter = Offset(cx, baseY - unit * 0.03f)
        for (i in 0 until 4) {
            val phase = frac(t * (0.26f + 0.22f * lvl) + i / 4f)
            val radius = unit * (0.22f + phase * 0.56f)
            val alpha = ((1f - phase) * ringStrength * 0.72f).coerceIn(0f, 1f)
            drawCircle(
                color = Color(0xFF35C8FF).copy(alpha = alpha),
                radius = radius,
                center = ringCenter,
                style = Stroke(width = unit * 0.0055f),
            )
        }
    }

    // ------------------------------------------------------------------
    // Silhouette: head, jaw, neck and shoulders.
    // ------------------------------------------------------------------
    val body = Path().apply {
        moveTo(sx(0f), sy(0.32f))
        cubicTo(sx(0.085f), sy(0.32f), sx(0.128f), sy(0.235f), sx(0.128f), sy(0.135f))
        cubicTo(sx(0.128f), sy(0.085f), sx(0.112f), sy(0.045f), sx(0.094f), sy(0.015f))
        cubicTo(sx(0.078f), sy(-0.005f), sx(0.064f), sy(-0.03f), sx(0.062f), sy(-0.065f))
        cubicTo(sx(0.060f), sy(-0.10f), sx(0.10f), sy(-0.125f), sx(0.17f), sy(-0.16f))
        cubicTo(sx(0.28f), sy(-0.21f), sx(0.36f), sy(-0.31f), sx(0.36f), sy(-0.46f))
        lineTo(sx(0.36f), sy(-1.60f))
        lineTo(sx(-0.36f), sy(-1.60f))
        lineTo(sx(-0.36f), sy(-0.46f))
        cubicTo(sx(-0.36f), sy(-0.31f), sx(-0.28f), sy(-0.21f), sx(-0.17f), sy(-0.16f))
        cubicTo(sx(-0.10f), sy(-0.125f), sx(-0.06f), sy(-0.10f), sx(-0.062f), sy(-0.065f))
        cubicTo(sx(-0.064f), sy(-0.03f), sx(-0.078f), sy(-0.005f), sx(-0.094f), sy(0.015f))
        cubicTo(sx(-0.112f), sy(0.045f), sx(-0.128f), sy(0.085f), sx(-0.128f), sy(0.135f))
        cubicTo(sx(-0.128f), sy(0.235f), sx(-0.085f), sy(0.32f), sx(0f), sy(0.32f))
        close()
    }

    // Interior deep-blue volume.
    drawPath(
        path = body,
        brush = Brush.verticalGradient(
            listOf(
                Color(0xFF0B3278).copy(alpha = 0.72f * reveal),
                Color(0xFF071B46).copy(alpha = 0.62f * reveal),
                Color(0xFF030B1D).copy(alpha = 0.46f * reveal),
            ),
            startY = sy(0.32f),
            endY = sy(-1.40f),
        ),
        style = androidx.compose.ui.graphics.drawscope.Fill,
    )

    clipPath(body) {
        // --------------------------------------------------------------
        // Animated cyan topographic contour lines.
        // --------------------------------------------------------------
        val contourAlpha = smoothEdge(0.40f, 0.88f, asm)
        if (contourAlpha > 0.01f) {
            var yBase = baseY - 0.33f * unit
            val yEnd = baseY + 0.80f * unit
            val step = 0.040f * unit
            var idx = 0
            while (yBase <= yEnd) {
                val path = Path()
                var x = -0.41f
                var first = true
                while (x <= 0.41f) {
                    val y = yBase +
                        sin(x * 24f + t * 0.8f + idx * 0.35f) * (0.010f * unit) +
                        sin(x * 11f - t * 0.5f + idx * 1.1f) * (0.006f * unit)
                    val px = sx(x)
                    if (first) {
                        path.moveTo(px, y)
                        first = false
                    } else {
                        path.lineTo(px, y)
                    }
                    x += 0.025f
                }
                val alpha = (contourAlpha * (if (idx % 4 == 0) 0.62f else 0.30f) *
                    (0.82f + 0.26f * energy)).coerceIn(0f, 1f)
                drawPath(
                    path = path,
                    color = Color(0xFF35E6FF).copy(alpha = alpha),
                    style = Stroke(width = unit * 0.0028f, cap = StrokeCap.Round),
                )
                yBase += step
                idx++
            }
        }

        // --------------------------------------------------------------
        // Amber / yellow face heat-map with wavy scan lines.
        // --------------------------------------------------------------
        val faceCx = sx(0f)
        val faceCy = sy(0.118f)
        val faceRx = 0.105f * unit
        val faceRy = 0.145f * unit
        val facePower = (0.30f + 0.70f * smoothEdge(0.52f, 1f, asm)) *
            (0.78f + 0.35f * lvl) * flicker
        drawOval(
            brush = Brush.radialGradient(
                listOf(
                    Color(0xFFFFF3A0).copy(alpha = (0.95f * facePower).coerceIn(0f, 1f)),
                    Color(0xFFFFB01F).copy(alpha = (0.78f * facePower).coerceIn(0f, 1f)),
                    Color(0xFFFF5A0A).copy(alpha = (0.38f * facePower).coerceIn(0f, 1f)),
                    Color.Transparent,
                ),
                center = Offset(faceCx, faceCy),
                radius = faceRy * 1.05f,
            ),
            topLeft = Offset(faceCx - faceRx, faceCy - faceRy),
            size = Size(faceRx * 2f, faceRy * 2f),
        )
        val faceClip = Path().apply {
            addOval(Rect(faceCx - faceRx, faceCy - faceRy, faceCx + faceRx, faceCy + faceRy))
        }
        clipPath(faceClip) {
            var fy = faceCy - faceRy
            var fi = 0
            while (fy <= faceCy + faceRy) {
                val path = Path()
                var fx = faceCx - faceRx
                var first = true
                while (fx <= faceCx + faceRx) {
                    val fy2 = fy + sin(fx * 0.055f + t * (1.5f + 1.2f * lvl) + fi * 0.8f) *
                        (0.0045f * unit)
                    if (first) {
                        path.moveTo(fx, fy2)
                        first = false
                    } else {
                        path.lineTo(fx, fy2)
                    }
                    fx += faceRx * 0.18f
                }
                val alpha = (facePower * (if (fi % 2 == 0) 0.42f else 0.22f)).coerceIn(0f, 1f)
                drawPath(
                    path = path,
                    color = Color(0xFFFFF6C8).copy(alpha = alpha),
                    style = Stroke(width = unit * 0.0022f),
                )
                fy += 0.011f * unit
                fi++
            }
        }

        // --------------------------------------------------------------
        // Golden energy filaments running up the neck.
        // --------------------------------------------------------------
        val neckAlpha = smoothEdge(0.35f, 0.85f, asm)
        if (neckAlpha > 0.01f) {
            val neckTop = baseY - 0.005f * unit
            val neckBottom = baseY + 0.26f * unit
            for (k in 0 until 3) {
                val path = Path()
                var yy = neckTop
                var first = true
                while (yy <= neckBottom) {
                    val yUp = (baseY - yy) / unit
                    val baseX = (k - 1) * 0.023f +
                        sin(yUp * 38f + t * 1.4f + k) * 0.010f +
                        sin(yUp * 82f - t * 1.8f + k * 1.7f) * 0.005f
                    val xx = sx(baseX)
                    if (first) {
                        path.moveTo(xx, yy)
                        first = false
                    } else {
                        path.lineTo(xx, yy)
                    }
                    yy += 0.012f * unit
                }
                val ga = ((0.45f + 0.35f * lvl) * neckAlpha).coerceIn(0f, 1f)
                drawPath(
                    path = path,
                    color = Color(0xFFFFB01F).copy(alpha = ga * 0.32f),
                    style = Stroke(width = unit * 0.014f, cap = StrokeCap.Round),
                )
                drawPath(
                    path = path,
                    color = Color(0xFFFFC94D).copy(alpha = ga),
                    style = Stroke(width = unit * 0.0045f, cap = StrokeCap.Round),
                )
            }
        }
    }

    // Glowing cyan silhouette edge.
    val edgeAlpha = smoothEdge(0.20f, 0.68f, asm)
    if (edgeAlpha > 0.01f) {
        drawPath(
            path = body,
            color = Color(0xFF35E6FF).copy(alpha = 0.10f * edgeAlpha),
            style = Stroke(width = unit * 0.036f, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            color = Color(0xFF35E6FF).copy(alpha = 0.22f * edgeAlpha),
            style = Stroke(width = unit * 0.014f, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            color = Color(0xFF9CF6FF).copy(alpha = (0.95f * edgeAlpha).coerceIn(0f, 1f)),
            style = Stroke(
                width = unit * 0.0055f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }

    // ------------------------------------------------------------------
    // Particle halo / assembly cloud.
    // ------------------------------------------------------------------
    val headCenterY = sy(0.155f)
    for (i in 0 until 64) {
        val s1 = hash(i, 12.9898f)
        val s2 = hash(i, 78.233f)
        val s3 = hash(i, 37.719f)
        val targetAng = s1 * twoPi + t * (0.04f + 0.08f * s2)
        val targetR = unit * (0.19f + 0.22f * s3)
        val tx = cx + cos(targetAng) * targetR * 0.95f
        val ty = headCenterY + sin(targetAng) * targetR * 1.05f - unit * 0.01f

        val cloudAng = s2 * twoPi + t * (0.6f + 1.1f * s3) + (1f - asm) * 2.2f
        val cloudR = unit * (0.12f + 0.42f * s1) * (0.75f - 0.30f * asm)
        val cxp = cx + cos(cloudAng) * cloudR
        val cyp = baseY - unit * 0.06f + sin(cloudAng) * cloudR

        val e = smoothEdge(0.10f, 0.95f, asm)
        val x = cxp + (tx - cxp) * e
        val y = cyp + (ty - cyp) * e
        val twinkle = 0.65f + 0.35f * sin(t * (1.2f + 2f * s3) + s1 * 10f)
        val alpha = ((if (e < 0.95f) 0.85f else 0.55f + 0.35f * energy) * twinkle)
            .coerceIn(0f, 1f)
        val color = when {
            s2 > 0.88f -> Color(0xFFFF9A1F)
            s3 > 0.82f -> Color(0xFFD8F6FF)
            else -> Color(0xFF35E6FF)
        }
        val radius = unit * (0.0022f + 0.0028f * s1) * (0.8f + 0.5f * twinkle)
        drawCircle(color.copy(alpha = alpha), radius = radius, center = Offset(x, y))
    }

    // ------------------------------------------------------------------
    // Chest energy orb + soft vertical beam.
    // ------------------------------------------------------------------
    val orbCenter = Offset(sx(0f), sy(-0.315f))
    val orbPulse = 1f + 0.12f * sin(t * 2.4f) + 0.35f * lvl
    drawCircle(
        brush = Brush.radialGradient(
            listOf(
                Color(0xFFE8FCFF).copy(alpha = 0.95f),
                Color(0xFF7FE8FF).copy(alpha = 0.72f),
                Color(0xFF0A7CFF).copy(alpha = 0.26f),
                Color.Transparent,
            ),
            center = orbCenter,
            radius = unit * 0.17f * orbPulse,
        ),
        radius = unit * 0.17f * orbPulse,
        center = orbCenter,
    )
    drawCircle(
        color = Color(0xFFE8FCFF).copy(alpha = 0.95f),
        radius = unit * 0.016f * (0.9f + 0.3f * orbPulse),
        center = orbCenter,
    )
    val beam = Path().apply {
        moveTo(orbCenter.x - unit * 0.032f, orbCenter.y)
        lineTo(orbCenter.x + unit * 0.032f, orbCenter.y)
        lineTo(orbCenter.x + unit * 0.004f, sy(0.04f))
        lineTo(orbCenter.x - unit * 0.004f, sy(0.04f))
        close()
    }
    drawPath(
        path = beam,
        brush = Brush.verticalGradient(
            listOf(
                Color(0xFF7FE8FF).copy(alpha = (0.22f * orbPulse).coerceAtMost(0.45f)),
                Color.Transparent,
            ),
            startY = orbCenter.y,
            endY = sy(0.04f),
        ),
    )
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
                    "Tap avatar to start live voice, ya neeche state chuno. Yehi live avatar Home / Voice screen par Apex character ke saath chalta hai.",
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
