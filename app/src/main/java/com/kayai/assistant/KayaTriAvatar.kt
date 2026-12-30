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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/**
 * Code-drawn 3D triangular blob avatar (reference: a smooth glowing rounded-triangle
 * character slowly rotating in 3D, two glossy oval eyes, woven-knot core).
 *
 * The 3D turn is faked in 2D: the silhouette squeezes horizontally with cos(rotation),
 * mirrors on the back face, and the eyes hide while edge-on. All animated values are
 * read inside the Canvas draw block, so animation invalidates drawing, not composition.
 */
@Composable
internal fun KayaTriCanvasAvatar(
    modifier: Modifier = Modifier,
    state: KayaVoiceState = KayaVoiceState.IDLE,
    level: Float = 0.12f,
    accent: Color = Color(0xFF6FE7FF),
) {
    val motionEnabled = LocalKayaMotionEnabled.current
    val motion = rememberInfiniteTransition(label = "kaya-tri-motion")
    val spin = motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(12_000, easing = LinearEasing), RepeatMode.Restart),
        label = "tri-spin"
    )
    val breatheRaw = motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(
            tween(if (state == KayaVoiceState.THINKING) 1050 else 2100),
            RepeatMode.Reverse
        ),
        label = "tri-breathe"
    )
    val blinkRaw = motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(4_200, easing = LinearEasing), RepeatMode.Restart),
        label = "tri-blink"
    )

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f

        val spinDeg = if (motionEnabled) spin.value else 24f
        val breathe = if (motionEnabled) breatheRaw.value else 0.5f
        val blinkCycle = if (motionEnabled) blinkRaw.value else 0f
        val eyeOpen = if (blinkCycle in 0.90f..0.96f) 0.18f else 1f

        val rad = Math.toRadians(spinDeg.toDouble()).toFloat()
        val cosY = cos(rad)
        val squeezeAbs = 0.22f + 0.78f * abs(cosY)
        val squeeze = if (abs(cosY) < 0.001f) squeezeAbs else sign(cosY) * squeezeAbs
        val frontFace = cosY > 0.12f
        val bobY = sin(breathe * PI.toFloat() * 2f) * unit * 0.012f
        val speakPulse = if (state == KayaVoiceState.SPEAKING) level.coerceIn(0f, 1f) else 0f
        val pulseScale = 1f + (breathe - 0.5f) * 0.035f + speakPulse * 0.045f

        fun p(x: Float, y: Float): Offset =
            Offset(cx + x * unit * squeeze * pulseScale, cy + y * unit * pulseScale + bobY)

        // Soft aura behind the blob (state accent).
        drawCircle(
            brush = Brush.radialGradient(
                listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.05f), Color.Transparent),
                center = Offset(cx, cy + bobY),
                radius = unit * 0.62f
            ),
            radius = unit * 0.62f,
            center = Offset(cx, cy + bobY)
        )

        // Rounded-triangle silhouette, transformed by the fake Y-rotation squeeze.
        val a = p(-0.34f, -0.36f)
        val b = p(0.45f, -0.12f)
        val c = p(-0.06f, 0.45f)
        val body = Path().apply {
            moveTo(a.x, a.y)
            cubicTo(
                p(-0.10f, -0.44f).x, p(-0.10f, -0.44f).y,
                p(0.18f, -0.40f).x, p(0.18f, -0.40f).y,
                b.x, b.y
            )
            cubicTo(
                p(0.28f, 0.16f).x, p(0.28f, 0.16f).y,
                p(0.10f, 0.30f).x, p(0.10f, 0.30f).y,
                c.x, c.y
            )
            cubicTo(
                p(-0.30f, 0.22f).x, p(-0.30f, 0.22f).y,
                p(-0.44f, -0.08f).x, p(-0.44f, -0.08f).y,
                a.x, a.y
            )
            close()
        }

        val lightCenter = p(-0.08f, -0.10f)
        drawPath(
            path = body,
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF7FD4FF),
                    Color(0xFF1E9BE0),
                    Color(0xFF0A4FA3),
                    Color(0xFF06306E)
                ),
                center = lightCenter,
                radius = unit * 0.85f * pulseScale
            )
        )

        // Interior shading: translucent swirls + specular sheen, clipped to the body.
        clipPath(body) {
            val sheen = p(-0.16f, -0.22f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFFBFF1FF).copy(alpha = 0.50f), Color.Transparent),
                    center = sheen,
                    radius = unit * 0.30f
                ),
                radius = unit * 0.30f,
                center = sheen
            )
            val swirlAlpha = 0.10f + 0.08f * abs(cosY)
            for (i in 0 until 3) {
                drawArc(
                    color = Color(0xFF9BEAFF).copy(alpha = swirlAlpha),
                    startAngle = spinDeg * 0.4f + i * 120f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(cx - unit * (0.20f + i * 0.05f), cy - unit * (0.20f + i * 0.05f) + bobY),
                    size = Size(unit * (0.40f + i * 0.10f), unit * (0.40f + i * 0.10f)),
                    style = Stroke(width = unit * 0.012f)
                )
            }
        }

        // Bright fresnel-like rim: wide soft pass, then a crisp core pass.
        drawPath(body, Color(0xFF38BDF8).copy(alpha = 0.28f), style = Stroke(width = unit * 0.045f))
        drawPath(body, Color(0xFF8FE9FF).copy(alpha = 0.90f), style = Stroke(width = unit * 0.014f))

        // Glossy oval eyes on the front face.
        if (frontFace && squeezeAbs > 0.35f) {
            val eyeW = unit * 0.085f * squeezeAbs
            val eyeH = unit * 0.145f * eyeOpen * pulseScale
            listOf(p(-0.14f, -0.21f), p(0.09f, -0.21f)).forEach { eye ->
                drawOval(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF123A5E), Color(0xFF020A16)),
                        center = eye,
                        radius = maxOf(eyeW, eyeH)
                    ),
                    topLeft = Offset(eye.x - eyeW / 2f, eye.y - eyeH / 2f),
                    size = Size(eyeW, eyeH)
                )
                drawCircle(
                    Color.White.copy(alpha = 0.55f),
                    radius = unit * 0.012f,
                    center = Offset(eye.x - eyeW * 0.18f, eye.y - eyeH * 0.22f)
                )
            }
        }

        // Woven-knot core: three rotated ellipse loops with glow, squashed with the turn.
        val knotCenter = p(0.03f, 0.09f)
        val knotR = unit * 0.16f * pulseScale * (1f + speakPulse * 0.12f)
        withTransform({
            scale(scaleX = squeezeAbs, scaleY = 1f, pivot = knotCenter)
        }) {
            val rot = spinDeg * 0.6f
            for (pass in 0..1) {
                val strokeW = if (pass == 0) knotR * 0.34f else knotR * 0.17f
                val col = if (pass == 0) {
                    Color(0xFF38BDF8).copy(alpha = 0.35f)
                } else {
                    Color(0xFFA9ECFF)
                }
                for (i in 0 until 3) {
                    withTransform({ rotate(rot + i * 60f, knotCenter) }) {
                        drawOval(
                            color = col,
                            topLeft = Offset(knotCenter.x - knotR * 0.95f, knotCenter.y - knotR * 0.55f),
                            size = Size(knotR * 1.90f, knotR * 1.10f),
                            style = Stroke(width = strokeW)
                        )
                    }
                }
            }
            drawCircle(
                color = Color(0xFFDFF7FF).copy(alpha = 0.85f),
                radius = knotR * 0.30f,
                center = knotCenter
            )
        }
    }
}
