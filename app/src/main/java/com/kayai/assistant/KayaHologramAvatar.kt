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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Kaya's portrait-style animated avatar.
 *
 * A recognizable feminine face, long dark hair, expressive eyes and a lavender
 * futuristic outfit replace the previous abstract human-shaped hologram. The
 * portrait remains lightweight Compose Canvas artwork; only the halo, hair sway,
 * breathing and voice meter animate so it stays smooth on mid-range phones.
 */
@Composable
internal fun KayaHologramAvatar(
    state: KayaVoiceState,
    level: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val motion = rememberInfiniteTransition(label = "kaya-portrait-motion")
    val breathe by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 900 else 2100), RepeatMode.Reverse),
        label = "breathe"
    )
    val sway by motion.animateFloat(
        -1f, 1f,
        infiniteRepeatable(tween(3200), RepeatMode.Reverse),
        label = "hair-sway"
    )
    val spin by motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 4800 else 15000, easing = LinearEasing), RepeatMode.Restart),
        label = "halo-spin"
    )
    val mouth by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.SPEAKING) 190 else 1500), RepeatMode.Reverse),
        label = "speaking-mouth"
    )
    val blink by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(3900, easing = LinearEasing), RepeatMode.Restart),
        label = "blink"
    )

    Canvas(modifier.fillMaxSize()) {
        val unit = minOf(size.width, size.height)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val bob = sin(breathe * PI.toFloat()) * unit * 0.012f
        val energy = when (state) {
            KayaVoiceState.LISTENING -> 0.25f + level.coerceIn(0f, 1f) * 0.75f
            KayaVoiceState.SPEAKING -> 1f
            KayaVoiceState.THINKING -> 0.62f
            KayaVoiceState.INTERRUPTED -> 0.82f
            KayaVoiceState.ERROR -> 0.15f
            KayaVoiceState.IDLE -> 0.30f
        }
        val lilac = Color(0xFFB99AFF)
        val cyan = Color(0xFF71E8FF)
        val halo = if (state == KayaVoiceState.ERROR) Color(0xFFFF7588) else accent
        val flicker = if (state == KayaVoiceState.INTERRUPTED) 0.78f + 0.22f * abs(sin(spin * 0.11f)) else 1f

        drawCircle(
            Brush.radialGradient(
                listOf(halo.copy(alpha = 0.27f), lilac.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(cx, cy), radius = unit * 0.53f
            ),
            unit * 0.53f, Offset(cx, cy)
        )
        val orbit = unit * 0.47f
        rotate(spin, Offset(cx, cy)) {
            drawArc(cyan.copy(alpha = 0.72f), 205f, 118f, false,
                Offset(cx - orbit, cy - orbit), Size(orbit * 2, orbit * 2),
                style = Stroke(unit * 0.009f))
            drawArc(Color.White.copy(alpha = 0.38f), 18f, 48f, false,
                Offset(cx - orbit * 1.06f, cy - orbit * 1.06f), Size(orbit * 2.12f, orbit * 2.12f),
                style = Stroke(unit * 0.004f))
        }

        val faceW = unit * 0.35f
        val faceH = unit * 0.40f
        val faceCx = cx + sway * unit * 0.006f
        val faceCy = cy - unit * 0.12f + bob
        val faceTop = faceCy - faceH * 0.50f
        val faceLeft = faceCx - faceW * 0.50f

        // Hair mass behind the face, with long flowing sides.
        val hair = Path().apply {
            moveTo(faceCx, faceTop - faceH * 0.10f)
            cubicTo(faceCx - faceW * 0.72f, faceTop - faceH * 0.22f,
                faceLeft - faceW * 0.48f, faceCy + faceH * 0.30f,
                faceLeft - faceW * 0.32f, faceCy + faceH * 0.90f)
            cubicTo(faceLeft - faceW * 0.12f, faceCy + faceH * 1.08f,
                faceCx - faceW * 0.06f, faceCy + faceH * 0.91f,
                faceCx, faceCy + faceH * 0.80f)
            cubicTo(faceCx + faceW * 0.18f, faceCy + faceH * 1.06f,
                faceLeft + faceW * 1.42f, faceCy + faceH * 1.02f,
                faceLeft + faceW * 1.34f, faceCy + faceH * 0.47f)
            cubicTo(faceLeft + faceW * 1.38f, faceTop - faceH * 0.15f,
                faceCx + faceW * 0.68f, faceTop - faceH * 0.23f,
                faceCx, faceTop - faceH * 0.10f)
            close()
        }
        drawPath(hair, Brush.linearGradient(
            listOf(Color(0xFF17182B), Color(0xFF44305B), Color(0xFF17182B)),
            start = Offset(faceLeft, faceTop), end = Offset(faceCx + faceW, faceCy + faceH)
        ))
        drawPath(hair, Color(0xFFB69BEA).copy(alpha = 0.28f), style = Stroke(unit * 0.006f))

        // Shoulders and upper body.
        val shoulderTop = faceCy + faceH * 0.66f
        val shoulders = Path().apply {
            moveTo(cx - unit * 0.32f, cy + unit * 0.43f)
            cubicTo(cx - unit * 0.30f, shoulderTop, cx - unit * 0.18f, shoulderTop - unit * 0.03f, faceCx, shoulderTop)
            cubicTo(cx + unit * 0.18f, shoulderTop - unit * 0.03f, cx + unit * 0.30f, shoulderTop, cx + unit * 0.32f, cy + unit * 0.43f)
            quadraticTo(cx, cy + unit * 0.53f, cx - unit * 0.32f, cy + unit * 0.43f)
            close()
        }
        drawPath(shoulders, Brush.verticalGradient(
            listOf(Color(0xFFF4EFFF), Color(0xFFBDA6F2), Color(0xFF7358B8)),
            startY = shoulderTop, endY = cy + unit * 0.52f
        ))
        drawPath(shoulders, Color.White.copy(alpha = 0.42f), style = Stroke(unit * 0.004f))

        // Neck.
        drawRoundRect(
            Brush.verticalGradient(listOf(Color(0xFFF7CDBA), Color(0xFFD99586))),
            Offset(faceCx - faceW * 0.19f, faceCy + faceH * 0.37f),
            Size(faceW * 0.38f, faceH * 0.42f),
            androidx.compose.ui.geometry.CornerRadius(faceW * 0.10f)
        )

        // Face and soft cheek shading.
        drawOval(
            Brush.linearGradient(
                listOf(Color(0xFFFFE2D2), Color(0xFFF4BDAA), Color(0xFFFFD9C8)),
                start = Offset(faceLeft, faceTop), end = Offset(faceCx + faceW * 0.7f, faceCy + faceH * 0.5f)
            ),
            Offset(faceLeft, faceTop), Size(faceW, faceH)
        )
        drawOval(Color(0xFFFF9E9F).copy(alpha = 0.16f),
            Offset(faceCx - faceW * 0.40f, faceCy + faceH * 0.13f), Size(faceW * 0.25f, faceH * 0.13f))
        drawOval(Color(0xFFFF9E9F).copy(alpha = 0.16f),
            Offset(faceCx + faceW * 0.15f, faceCy + faceH * 0.13f), Size(faceW * 0.25f, faceH * 0.13f))

        // Hairline and centre-parted front locks.
        val fringe = Path().apply {
            moveTo(faceCx - faceW * 0.51f, faceCy - faceH * 0.10f)
            cubicTo(faceCx - faceW * 0.56f, faceTop - faceH * 0.20f, faceCx - faceW * 0.12f, faceTop - faceH * 0.12f, faceCx, faceTop + faceH * 0.05f)
            cubicTo(faceCx + faceW * 0.10f, faceTop - faceH * 0.12f, faceCx + faceW * 0.54f, faceTop - faceH * 0.12f, faceCx + faceW * 0.51f, faceCy - faceH * 0.04f)
            cubicTo(faceCx + faceW * 0.34f, faceCy - faceH * 0.25f, faceCx + faceW * 0.18f, faceCy - faceH * 0.25f, faceCx, faceTop + faceH * 0.14f)
            cubicTo(faceCx - faceW * 0.16f, faceTop - faceH * 0.02f, faceCx - faceW * 0.28f, faceCy - faceH * 0.16f, faceCx - faceW * 0.51f, faceCy - faceH * 0.10f)
            close()
        }
        drawPath(fringe, Brush.linearGradient(listOf(Color(0xFF17182B), Color(0xFF49345E)), start = Offset(faceLeft, faceTop), end = Offset(faceCx + faceW, faceCy)))
        drawPath(fringe, Color(0xFFD2B8FF).copy(alpha = 0.28f), style = Stroke(unit * 0.003f))

        // Eyes, irises, catchlights and brows.
        val eyeY = faceCy + faceH * 0.02f
        val eyeDx = faceW * 0.22f
        val eyeW = faceW * 0.16f
        val eyeH = faceH * if (blink > 0.965f) 0.012f else 0.055f
        for (side in listOf(-1f, 1f)) {
            val ex = faceCx + eyeDx * side
            drawOval(Color(0xFF3A2430), Offset(ex - eyeW * 0.62f, eyeY - eyeH * 0.55f), Size(eyeW * 1.24f, eyeH * 1.65f))
            if (blink <= 0.965f) {
                drawOval(Color(0xFF8A4B37), Offset(ex - eyeW * 0.30f, eyeY - eyeH * 0.50f), Size(eyeW * 0.60f, eyeH * 1.25f))
                drawCircle(Color(0xFF211927), eyeH * 0.38f, Offset(ex, eyeY))
                drawCircle(Color.White, eyeH * 0.15f, Offset(ex - eyeW * 0.12f, eyeY - eyeH * 0.18f))
            }
            val brow = Path().apply {
                moveTo(ex - eyeW * 0.62f, eyeY - eyeH * 1.65f)
                quadraticTo(ex, eyeY - eyeH * 2.25f, ex + eyeW * 0.62f, eyeY - eyeH * 1.55f)
            }
            drawPath(brow, Color(0xFF4A2D35), style = Stroke(unit * 0.009f))
            drawLine(Color(0xFF38212A), Offset(ex - eyeW * 0.56f, eyeY - eyeH * 0.45f),
                Offset(ex - eyeW * 0.75f, eyeY - eyeH * 0.90f), unit * 0.003f)
        }

        // Nose and lips.
        val nose = Path().apply {
            moveTo(faceCx, eyeY + faceH * 0.055f)
            quadraticTo(faceCx - faceW * 0.035f, eyeY + faceH * 0.16f, faceCx + faceW * 0.015f, eyeY + faceH * 0.17f)
        }
        drawPath(nose, Color(0xFFB87973).copy(alpha = 0.55f), style = Stroke(unit * 0.004f))
        val lipY = faceCy + faceH * 0.29f
        val lipW = faceW * 0.12f
        val open = if (state == KayaVoiceState.SPEAKING) 0.35f + mouth * 0.65f else 0.12f
        drawOval(Color(0xFFB84D67), Offset(faceCx - lipW, lipY - faceH * 0.012f),
            Size(lipW * 2f, faceH * (0.018f + open * 0.035f)))
        drawLine(Color.White.copy(alpha = 0.7f), Offset(faceCx - lipW * 0.55f, lipY),
            Offset(faceCx + lipW * 0.55f, lipY), unit * 0.003f)

        // Small glowing earrings and outfit collar.
        for (side in listOf(-1f, 1f)) {
            val ex = faceCx + side * faceW * 0.53f
            drawCircle(Color(0xFFFFE6B2), unit * 0.010f, Offset(ex, faceCy + faceH * 0.23f))
            drawCircle(cyan.copy(alpha = 0.9f), unit * 0.006f, Offset(ex, faceCy + faceH * 0.29f))
        }
        val collar = Path().apply {
            moveTo(cx - unit * 0.16f, shoulderTop + unit * 0.02f)
            lineTo(faceCx - faceW * 0.23f, shoulderTop + unit * 0.16f)
            lineTo(faceCx, shoulderTop + unit * 0.10f)
            lineTo(faceCx + faceW * 0.23f, shoulderTop + unit * 0.16f)
            lineTo(cx + unit * 0.16f, shoulderTop + unit * 0.02f)
        }
        drawPath(collar, Color.White.copy(alpha = 0.65f), style = Stroke(unit * 0.012f))
        drawLine(cyan.copy(alpha = 0.95f), Offset(cx - unit * 0.13f, shoulderTop + unit * 0.22f),
            Offset(cx + unit * 0.13f, shoulderTop + unit * 0.22f), unit * 0.006f)

        // Voice-reactive waveform and soft state glow.
        val bars = 19
        val width = unit * 0.48f
        val gap = width / bars
        val baseY = cy + unit * 0.49f
        for (i in 0 until bars) {
            val centre = 1f - abs(i - bars / 2f) / (bars / 2f)
            val wave = 0.35f + 0.65f * abs(sin(spin * 0.035f + i * 0.75f))
            val barH = unit * (0.012f + 0.045f * energy * centre * wave)
            drawRoundRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.88f), cyan.copy(alpha = 0.72f))),
                Offset(cx - width / 2f + i * gap, baseY - barH / 2f),
                Size(gap * 0.52f, barH),
                androidx.compose.ui.geometry.CornerRadius(gap * 0.25f)
            )
        }
        drawCircle(halo.copy(alpha = 0.18f * flicker), unit * (0.36f + energy * 0.025f),
            Offset(cx, cy), style = Stroke(unit * 0.006f))
    }
}
