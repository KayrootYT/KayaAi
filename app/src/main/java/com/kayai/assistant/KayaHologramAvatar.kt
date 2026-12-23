package com.kayai.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Kaya's holographic avatar — an original, procedurally drawn glowing figure
 * (inspired by futuristic hologram interfaces, not copied from any asset).
 *
 * Motion: breathing float, hair sway, rotating HUD rings, a travelling scan band,
 * rising particles and a live waveform meter. The face reacts to voice state:
 * Listening = eyes open + level rings, Thinking = faster spin, Speaking = mouth
 * animation + meter, Interrupted = hologram flicker, Error = red alert ring.
 */
@Composable
internal fun KayaHologramAvatar(
    state: KayaVoiceState,
    level: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val motion = rememberInfiniteTransition(label = "hologram-motion")
    val breathe by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 950 else 1900), RepeatMode.Reverse),
        label = "breathe"
    )
    val sway by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2800), RepeatMode.Reverse),
        label = "sway"
    )
    val spin by motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 5200 else 14000, easing = LinearEasing), RepeatMode.Restart),
        label = "spin"
    )
    val scan by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
        label = "scan"
    )
    val blink by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(4300, easing = LinearEasing), RepeatMode.Restart),
        label = "blink"
    )
    val mouthAnim by motion.animateFloat(
        0.25f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.SPEAKING) 170 else 1200), RepeatMode.Reverse),
        label = "mouth"
    )

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val t = spin * (PI.toFloat() / 180f)
        val flicker = if (state == KayaVoiceState.INTERRUPTED) {
            0.68f + 0.32f * abs(sin(t * 9f))
        } else 1f
        val energy = when (state) {
            KayaVoiceState.SPEAKING -> 1f
            KayaVoiceState.LISTENING -> 0.35f + 0.65f * level.coerceIn(0f, 1f)
            KayaVoiceState.THINKING -> 0.55f
            KayaVoiceState.INTERRUPTED -> 0.8f
            else -> 0.25f
        }
        val base = Color(0xFF59E6FF)
        val glow = accent.copy(alpha = 0.55f * flicker)
        // Blend the state accent with the hologram cyan so the figure stays recognizably Kaya.
        val holo = Color(
            red = (accent.red + base.red) / 2f,
            green = (accent.green + base.green) / 2f,
            blue = (accent.blue + base.blue) / 2f,
            alpha = flicker,
        )

        // ---- Halo + HUD rings ----
        drawCircle(
            Brush.radialGradient(
                listOf(holo.copy(alpha = 0.38f * flicker), holo.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(cx, cy), radius = unit * 0.52f
            ),
            radius = unit * 0.52f, center = Offset(cx, cy)
        )
        val ringR = unit * 0.46f
        drawArc(
            holo.copy(alpha = 0.75f), spin, 250f, false,
            topLeft = Offset(cx - ringR, cy - ringR), size = Size(ringR * 2, ringR * 2),
            style = Stroke(unit * 0.012f)
        )
        drawArc(
            Color.White.copy(alpha = if (state == KayaVoiceState.ERROR) 0.7f else 0.35f),
            -spin * 0.6f, 130f, false,
            topLeft = Offset(cx - ringR * 1.06f, cy - ringR * 1.06f),
            size = Size(ringR * 2.12f, ringR * 2.12f),
            style = Stroke(unit * 0.006f)
        )
        if (state == KayaVoiceState.LISTENING) {
            val pulseR = ringR * (0.72f + 0.22f * breathe + 0.10f * level)
            drawCircle(holo.copy(alpha = 0.35f), pulseR, Offset(cx, cy), style = Stroke(unit * 0.008f))
        }

        // ---- Figure geometry (normalized boxes) ----
        val figW = unit * 0.60f
        val figH = unit * 0.76f
        val floatY = sin(breathe * PI.toFloat() * 2f) * unit * 0.014f
        val swayX = sin(sway * PI.toFloat() * 2f) * unit * 0.010f
        val left = cx - figW / 2f + swayX
        val top = cy - figH * 0.54f + floatY
        fun nx(fx: Float) = left + fx * figW
        fun ny(fy: Float) = top + fy * figH

        // Silhouette: long hair flowing into shoulders/torso, tapering into light at the base.
        fun silhouette(swayShift: Float): Path = Path().apply {
            moveTo(nx(0.50f), ny(0.03f))
            cubicTo(nx(0.70f), ny(0.05f), nx(0.80f), ny(0.20f), nx(0.79f + swayShift), ny(0.38f))
            cubicTo(nx(0.78f), ny(0.48f), nx(0.93f), ny(0.55f), nx(0.90f), ny(0.72f))
            cubicTo(nx(0.87f), ny(0.86f), nx(0.72f), ny(0.96f), nx(0.62f), ny(1.00f))
            lineTo(nx(0.38f), ny(1.00f))
            cubicTo(nx(0.28f), ny(0.96f), nx(0.13f), ny(0.86f), nx(0.10f), ny(0.72f))
            cubicTo(nx(0.07f), ny(0.55f), nx(0.22f), ny(0.48f), nx(0.21f - swayShift), ny(0.38f))
            cubicTo(nx(0.20f), ny(0.20f), nx(0.30f), ny(0.05f), nx(0.50f), ny(0.03f))
            close()
        }
        val body = silhouette(swayX / figW * 0.5f)
        val breatheScale = 1f + 0.012f * sin(breathe * PI.toFloat() * 2f)

        // Fill + layered glow strokes.
        drawPath(
            body,
            Brush.verticalGradient(
                listOf(
                    holo.copy(alpha = 0.55f),
                    holo.copy(alpha = 0.30f),
                    holo.copy(alpha = 0.10f),
                    holo.copy(alpha = 0.02f),
                ),
                startY = top, endY = top + figH
            )
        )
        drawPath(body, holo.copy(alpha = 0.16f), style = Stroke(unit * 0.030f))
        drawPath(body, holo.copy(alpha = 0.45f), style = Stroke(unit * 0.014f))
        drawPath(body, Color.White.copy(alpha = 0.85f * flicker), style = Stroke(unit * 0.005f))

        // ---- Inside the hologram: scanlines, scan band, veins, particles ----
        clipPath(body) {
            val lineGap = unit * 0.022f
            var y = top
            while (y < top + figH) {
                drawLine(Color.White.copy(alpha = 0.07f), Offset(left, y), Offset(left + figW, y), unit * 0.003f)
                y += lineGap
            }
            val bandY = top + scan * figH
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.20f), Color.Transparent),
                    startY = bandY - unit * 0.05f, endY = bandY + unit * 0.05f
                ),
                topLeft = Offset(left, bandY - unit * 0.05f),
                size = Size(figW, unit * 0.10f)
            )
            // Energy veins from the neck branching through the torso.
            val veinStroke = unit * 0.009f
            fun vein(points: List<Pair<Float, Float>>, sparkle: Boolean = false) {
                val p = Path()
                points.forEachIndexed { i, (fx, fy) ->
                    if (i == 0) p.moveTo(nx(fx), ny(fy)) else p.lineTo(nx(fx), ny(fy))
                }
                drawPath(p, Color.White.copy(alpha = if (sparkle) 0.75f else 0.5f), style = Stroke(veinStroke))
                drawPath(p, holo.copy(alpha = 0.55f), style = Stroke(veinStroke * 2.4f))
            }
            vein(listOf(0.50f to 0.34f, 0.47f to 0.50f, 0.52f to 0.68f, 0.48f to 0.86f))
            vein(listOf(0.48f to 0.48f, 0.34f to 0.58f, 0.28f to 0.74f), sparkle = true)
            vein(listOf(0.52f to 0.48f, 0.66f to 0.58f, 0.72f to 0.74f), sparkle = true)
            vein(listOf(0.50f to 0.62f, 0.42f to 0.78f, 0.44f to 0.92f))
            // Chest core glow, pulsing with breath + voice energy.
            val coreR = figW * (0.10f + 0.03f * sin(breathe * PI.toFloat() * 2f) + 0.05f * energy)
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.85f), holo.copy(alpha = 0.4f), Color.Transparent),
                    center = Offset(nx(0.50f), ny(0.56f)), radius = coreR
                ),
                radius = coreR, center = Offset(nx(0.50f), ny(0.56f))
            )
            // Rising particles (deterministic pseudo-random per index).
            for (i in 0 until 28) {
                val seed = (i * 37 % 100) / 100f
                val px = nx(0.18f + 0.64f * ((seed * 7.13f) % 1f))
                val rise = ((seed + scan * 0.55f + i * 0.017f) % 1f)
                val py = ny(0.96f - rise * 0.88f)
                val twinkle = 0.25f + 0.75f * abs(sin(t * 2f + i * 1.7f))
                val pr = unit * (0.004f + 0.004f * ((i * 13 % 5) / 4f))
                drawCircle(Color.White.copy(alpha = 0.55f * twinkle * flicker), pr, Offset(px, py))
            }
        }

        // ---- Hair strands swaying outside the silhouette ----
        val hairSway = swayX * 1.8f
        listOf(0.30f to -1f, 0.50f to 0.4f, 0.70f to 1f).forEach { (fx, dir) ->
            val strand = Path().apply {
                moveTo(nx(fx), ny(0.10f))
                cubicTo(
                    nx(fx + 0.06f * dir), ny(0.34f),
                    nx(fx + 0.10f * dir) + hairSway * dir, ny(0.55f),
                    nx(fx + 0.07f * dir) + hairSway * dir * 1.4f, ny(0.78f)
                )
            }
            drawPath(strand, holo.copy(alpha = 0.5f), style = Stroke(unit * 0.008f))
            drawPath(strand, Color.White.copy(alpha = 0.65f), style = Stroke(unit * 0.003f))
        }

        // ---- Face (serene, bowed hologram): glowing eyes + animated mouth ----
        rotate(degrees = 3f * swayX / unit * 10f, pivot = Offset(cx, ny(0.22f))) {
            val headCx = nx(0.50f)
            val headCy = ny(0.20f) + floatY * 0.3f
            val headW = figW * 0.30f * breatheScale
            val headH = figH * 0.24f * breatheScale
            val eyeY = headCy + headH * 0.10f
            val eyeDx = headW * 0.34f
            val closed = blink > 0.965f || state == KayaVoiceState.IDLE || state == KayaVoiceState.THINKING
            for (side in listOf(-1f, 1f)) {
                val ex = headCx + eyeDx * side
                if (closed) {
                    val eye = Path().apply {
                        moveTo(ex - headW * 0.13f, eyeY)
                        quadraticTo(ex, eyeY + headH * 0.07f, ex + headW * 0.13f, eyeY)
                    }
                    drawPath(eye, Color.White.copy(alpha = 0.9f * flicker), style = Stroke(unit * 0.008f))
                } else {
                    val eyeGlow = 0.7f + 0.3f * sin(t * 3f)
                    drawCircle(Color.White.copy(alpha = eyeGlow * flicker), unit * 0.016f, Offset(ex, eyeY))
                    drawCircle(holo.copy(alpha = 0.5f), unit * 0.030f, Offset(ex, eyeY))
                }
            }
            // Mouth: gentle arc, opens with speaking animation + level.
            val mouthW = headW * (0.12f + 0.05f * (mouthAnim - 0.25f))
            val mouthOpen = if (state == KayaVoiceState.SPEAKING) {
                headH * 0.10f * mouthAnim * (0.6f + 0.4f * energy)
            } else if (state == KayaVoiceState.LISTENING) {
                headH * 0.03f
            } else headH * 0.018f
            val mouthY = headCy + headH * 0.34f
            drawOval(
                Color.White.copy(alpha = 0.85f * flicker),
                topLeft = Offset(headCx - mouthW, mouthY - mouthOpen / 2f),
                size = Size(mouthW * 2f, mouthOpen.coerceAtLeast(unit * 0.004f))
            )
            // Forehead light dot (hologram projector mark).
            drawCircle(holo.copy(alpha = 0.8f), unit * 0.010f, Offset(headCx, headCy - headH * 0.30f))
        }

        // ---- Bottom waveform meter (like a hologram audio display) ----
        val bars = 21
        val barAreaW = unit * 0.52f
        val barBaseY = top + figH + unit * 0.055f
        val spacing = barAreaW / bars
        for (i in 0 until bars) {
            val phase = i - bars / 2
            val env = 1f - abs(phase) / (bars / 2f) * 0.55f
            val wave = 0.5f + 0.5f * sin(t * (2.2f + energy * 3f) + i * 0.85f)
            val barH = unit * (0.012f + 0.075f * energy * env * (0.35f + 0.65f * wave))
            val bx = cx - barAreaW / 2f + i * spacing + spacing * 0.22f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.85f), holo.copy(alpha = 0.55f))
                ),
                topLeft = Offset(bx, barBaseY - barH / 2f),
                size = Size(spacing * 0.56f, barH),
                cornerRadius = CornerRadius(spacing * 0.28f)
            )
        }
        // Base projector line under the figure.
        drawLine(
            holo.copy(alpha = 0.6f),
            Offset(cx - unit * 0.30f, barBaseY + unit * 0.045f),
            Offset(cx + unit * 0.30f, barBaseY + unit * 0.045f),
            unit * 0.004f
        )
        // Corner sparkles.
        for (i in 0 until 8) {
            val ang = i * (PI.toFloat() / 4f) + t * 0.15f
            val rr = unit * (0.40f + 0.05f * ((i * 29 % 7) / 6f))
            val px = cx + cos(ang) * rr
            val py = cy - unit * 0.06f + sin(ang) * rr * 0.8f
            drawCircle(Color.White.copy(alpha = 0.5f * abs(sin(t + i))), unit * 0.005f, Offset(px, py))
        }
    }
}
