package com.kayai.assistant

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal enum class KayAiAvatarMood { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/** Lightweight, vector-rendered assistant face. No image assets, network calls or GPU shaders. */
@Composable
internal fun KayAiAvatar(
    mood: KayAiAvatarMood,
    modifier: Modifier = Modifier
) {
    val motion = rememberInfiniteTransition(label = "kayai-avatar-motion")
    val breathe by motion.animateFloat(
        initialValue = 0.985f,
        targetValue = if (mood == KayAiAvatarMood.LISTENING || mood == KayAiAvatarMood.SPEAKING) 1.035f else 1.012f,
        animationSpec = infiniteRepeatable(tween(if (mood == KayAiAvatarMood.THINKING) 850 else 1900), RepeatMode.Reverse),
        label = "avatar-breathe"
    )
    val blink by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200), RepeatMode.Restart),
        label = "avatar-blink"
    )
    val mouth by motion.animateFloat(
        initialValue = 0.25f,
        targetValue = if (mood == KayAiAvatarMood.SPEAKING) 1f else 0.35f,
        animationSpec = infiniteRepeatable(tween(if (mood == KayAiAvatarMood.SPEAKING) 180 else 1200), RepeatMode.Reverse),
        label = "avatar-mouth"
    )
    val accent = when (mood) {
        KayAiAvatarMood.ERROR -> Color(0xFFFF7777)
        KayAiAvatarMood.LISTENING -> Color(0xFF71D8D0)
        KayAiAvatarMood.THINKING -> Color(0xFFB6A2FF)
        KayAiAvatarMood.SPEAKING -> Color(0xFFFFA7C5)
        KayAiAvatarMood.IDLE -> Color(0xFF9AB8FF)
    }
    Box(modifier.scale(breathe)) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val unit = size.minDimension
            val headW = unit * 0.59f
            val headH = unit * 0.69f
            val left = cx - headW / 2f
            val top = cy - headH / 2f
            val glow = if (mood == KayAiAvatarMood.ERROR) 0.22f else 0.30f

            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = glow), accent.copy(alpha = 0.05f), Color.Transparent), Offset(cx, cy), unit * 0.49f), unit * 0.49f, Offset(cx, cy))
            drawCircle(accent.copy(alpha = 0.34f), unit * 0.405f, Offset(cx, cy), style = Stroke(width = unit * 0.012f))
            drawCircle(accent.copy(alpha = 0.16f), unit * 0.445f, Offset(cx, cy), style = Stroke(width = unit * 0.004f))

            // Soft glass-like face shell.
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF303A59), Color(0xFF11182B), Color(0xFF202A45)),
                    start = Offset(left, top), end = Offset(left + headW, top + headH)
                ),
                topLeft = Offset(left, top),
                size = Size(headW, headH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.20f)
            )
            drawRoundRect(
                color = accent.copy(alpha = 0.72f),
                topLeft = Offset(left, top),
                size = Size(headW, headH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.20f),
                style = Stroke(width = unit * 0.012f)
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.11f),
                topLeft = Offset(left + headW * 0.10f, top + headH * 0.055f),
                size = Size(headW * 0.80f, headH * 0.32f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * 0.12f),
                style = Stroke(width = unit * 0.006f)
            )

            val eyeY = cy - headH * 0.075f
            val eyeGap = headW * 0.205f
            val eyeW = headW * 0.095f
            val blinkNow = blink > 0.94f
            for (side in listOf(-1f, 1f)) {
                val ex = cx + eyeGap * side
                if (blinkNow) {
                    drawLine(Color(0xFFEAF3FF), Offset(ex - eyeW, eyeY), Offset(ex + eyeW, eyeY), strokeWidth = unit * 0.012f)
                } else {
                    drawOval(Color(0xFFEAF3FF), Offset(ex - eyeW, eyeY - eyeW * 1.12f), Size(eyeW * 2f, eyeW * 2.24f))
                    drawCircle(Color(0xFF263958), eyeW * 0.48f, Offset(ex, eyeY))
                    drawCircle(Color.White, eyeW * 0.16f, Offset(ex - eyeW * 0.14f, eyeY - eyeW * 0.22f))
                }
            }

            val mouthY = cy + headH * 0.205f
            val mouthWidth = headW * (0.11f + 0.045f * mouth)
            val mouthHeight = if (mood == KayAiAvatarMood.SPEAKING) headH * (0.035f + 0.055f * mouth) else headH * 0.018f
            val mouthPath = Path().apply {
                moveTo(cx - mouthWidth, mouthY)
                quadraticTo(cx, mouthY + mouthHeight * 1.9f, cx + mouthWidth, mouthY)
            }
            drawPath(mouthPath, color = accent.copy(alpha = 0.95f), style = Stroke(width = unit * 0.016f))
            drawCircle(Color.White.copy(alpha = 0.25f), unit * 0.012f, Offset(left + headW * 0.18f, top + headH * 0.15f))
            drawCircle(accent.copy(alpha = 0.65f), unit * 0.012f, Offset(left + headW * 0.82f, top + headH * 0.15f))
        }
    }
}
