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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Kaya's expressive interactive anime/fairy avatar inspired by a luminous emerald-haired
 * companion: realistic blinking, eye-gaze tracking, eyebrow & lip-sync expressions,
 * rosy cheek shimmer, swaying emerald hair with pearl sparkles, and live voice waveform.
 */
@Composable
internal fun KayaHologramAvatar(
    state: KayaVoiceState,
    level: Float,
    accent: Color,
    modifier: Modifier = Modifier,
    emotion: KayAiEmotion = KayAiEmotion.NEUTRAL
) {
    val motion = rememberInfiniteTransition(label = "kaya-avatar-motion")
    val breathe by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 1050 else 2100), RepeatMode.Reverse),
        label = "breathe"
    )
    val sway by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(3100), RepeatMode.Reverse),
        label = "sway"
    )
    val spin by motion.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.THINKING) 5400 else 15000, easing = LinearEasing), RepeatMode.Restart),
        label = "spin"
    )
    val blink by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "blink"
    )
    val gaze by motion.animateFloat(
        -1f, 1f,
        infiniteRepeatable(tween(3800), RepeatMode.Reverse),
        label = "gaze"
    )
    val mouthAnim by motion.animateFloat(
        0.22f, 1f,
        infiniteRepeatable(tween(if (state == KayaVoiceState.SPEAKING) 165 else 1100), RepeatMode.Reverse),
        label = "mouth"
    )

    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val t = spin * (PI.toFloat() / 180f)
        val flicker = if (state == KayaVoiceState.INTERRUPTED) 0.72f + 0.28f * abs(sin(t * 9f)) else 1f
        val energy = when (state) {
            KayaVoiceState.SPEAKING -> 1f
            KayaVoiceState.LISTENING -> 0.38f + 0.62f * level.coerceIn(0f, 1f)
            KayaVoiceState.THINKING -> 0.58f
            KayaVoiceState.INTERRUPTED -> 0.8f
            else -> 0.24f
        }

        // Emerald hair & iris palette blended subtly with current mood/state accent.
        val emeraldLight = Color(0xFF39E69B)
        val emeraldMid = Color(0xFF0E8F5B)
        val emeraldDeep = Color(0xFF053827)
        val irisColor = when (emotion) {
            KayAiEmotion.ANGER -> Color(0xFFFF5E73)
            KayAiEmotion.JEALOUS -> Color(0xFFFF5EB3)
            KayAiEmotion.SADNESS -> Color(0xFF5FB4FF)
            else -> emeraldLight
        }
        val aura = Color(
            red = (accent.red * 0.45f + emeraldLight.red * 0.55f),
            green = (accent.green * 0.45f + emeraldLight.green * 0.55f),
            blue = (accent.blue * 0.45f + emeraldLight.blue * 0.55f),
            alpha = flicker
        )

        // ---- Ambient Aura + Subtle HUD Orbit Ring ----
        drawCircle(
            Brush.radialGradient(
                listOf(aura.copy(alpha = 0.38f), aura.copy(alpha = 0.09f), Color.Transparent),
                center = Offset(cx, cy),
                radius = unit * 0.52f
            ),
            radius = unit * 0.52f,
            center = Offset(cx, cy)
        )
        val ringR = unit * 0.46f
        drawArc(
            aura.copy(alpha = 0.65f), spin, 235f, false,
            topLeft = Offset(cx - ringR, cy - ringR),
            size = Size(ringR * 2, ringR * 2),
            style = Stroke(unit * 0.010f, cap = StrokeCap.Round)
        )
        if (state == KayaVoiceState.LISTENING) {
            val pulseR = ringR * (0.76f + 0.16f * breathe + 0.08f * level)
            drawCircle(aura.copy(alpha = 0.34f), pulseR, Offset(cx, cy), style = Stroke(unit * 0.008f))
        }

        // ---- Head / Face Motion ----
        val floatY = sin(breathe * PI.toFloat() * 2f) * unit * 0.014f
        val swayX = sin(sway * PI.toFloat() * 2f) * unit * 0.011f
        val headTilt = when (emotion) {
            KayAiEmotion.SHY, KayAiEmotion.AFFECTION, KayAiEmotion.CARING -> 4.5f
            KayAiEmotion.NARAZ, KayAiEmotion.JEALOUS -> -4f
            else -> 2.4f * (swayX / unit * 25f)
        }.let { baseTilt ->
            if (state == KayaVoiceState.THINKING) -5.5f else baseTilt
        }

        val figW = unit * 0.66f
        val figH = unit * 0.78f
        val left = cx - figW / 2f + swayX
        val top = cy - figH * 0.54f + floatY
        fun nx(fx: Float) = left + fx * figW
        fun ny(fy: Float) = top + fy * figH

        rotate(degrees = headTilt, pivot = Offset(cx, ny(0.36f))) {
            // ---- Back Hair Silhouette (lush emerald locks) ----
            val backHair = Path().apply {
                moveTo(nx(0.50f), ny(0.02f))
                cubicTo(nx(0.84f), ny(0.04f), nx(0.95f), ny(0.30f), nx(0.90f) + swayX * 0.7f, ny(0.68f))
                cubicTo(nx(0.88f), ny(0.84f), nx(0.76f), ny(0.94f), nx(0.68f), ny(0.96f))
                lineTo(nx(0.32f), ny(0.96f))
                cubicTo(nx(0.24f), ny(0.94f), nx(0.12f), ny(0.84f), nx(0.10f) + swayX * 0.7f, ny(0.68f))
                cubicTo(nx(0.05f), ny(0.30f), nx(0.16f), ny(0.04f), nx(0.50f), ny(0.02f))
                close()
            }
            drawPath(
                backHair,
                Brush.verticalGradient(listOf(emeraldMid, emeraldDeep, Color(0xFF031F16)))
            )

            // ---- Neck & Delicate Shoulders ----
            val neck = Path().apply {
                moveTo(nx(0.43f), ny(0.56f))
                lineTo(nx(0.57f), ny(0.56f))
                lineTo(nx(0.59f), ny(0.72f))
                cubicTo(nx(0.72f), ny(0.76f), nx(0.78f), ny(0.86f), nx(0.74f), ny(0.94f))
                lineTo(nx(0.26f), ny(0.94f))
                cubicTo(nx(0.22f), ny(0.86f), nx(0.28f), ny(0.76f), nx(0.41f), ny(0.72f))
                close()
            }
            drawPath(
                neck,
                Brush.verticalGradient(listOf(Color(0xFFF6C6B8), Color(0xFFFFDFD5), Color(0xFFE9F4F2)))
            )

            // ---- Face Contour ----
            val face = Path().apply {
                moveTo(nx(0.50f), ny(0.14f))
                cubicTo(nx(0.74f), ny(0.14f), nx(0.77f), ny(0.36f), nx(0.72f), ny(0.50f))
                cubicTo(nx(0.67f), ny(0.60f), nx(0.56f), ny(0.64f), nx(0.50f), ny(0.64f))
                cubicTo(nx(0.44f), ny(0.64f), nx(0.33f), ny(0.60f), nx(0.28f), ny(0.50f))
                cubicTo(nx(0.23f), ny(0.36f), nx(0.26f), ny(0.14f), nx(0.50f), ny(0.14f))
                close()
            }
            drawPath(
                face,
                Brush.radialGradient(
                    listOf(Color(0xFFFFEDE8), Color(0xFFFFDBD2), Color(0xFFF2C2B6)),
                    center = Offset(nx(0.50f), ny(0.38f)),
                    radius = figW * 0.34f
                )
            )

            // ---- Rosy Cheek Blush + Starlight Shimmer (extra rosy when SHY / AFFECTION / JOY) ----
            val blushAlpha = when (emotion) {
                KayAiEmotion.SHY, KayAiEmotion.AFFECTION -> 0.56f
                KayAiEmotion.JOY, KayAiEmotion.PLAYFUL, KayAiEmotion.EXCITEMENT -> 0.44f
                else -> 0.32f
            }
            for (side in listOf(-1f, 1f)) {
                val bx = nx(0.50f + 0.14f * side)
                val by = ny(0.46f)
                drawOval(
                    Brush.radialGradient(
                        listOf(Color(0xFFFF7A9A).copy(alpha = blushAlpha), Color.Transparent),
                        center = Offset(bx, by),
                        radius = figW * 0.10f
                    ),
                    topLeft = Offset(bx - figW * 0.09f, by - figH * 0.035f),
                    size = Size(figW * 0.18f, figH * 0.07f)
                )
            }
            // Cheek glitter freckles
            listOf(0.34f to 0.45f, 0.37f to 0.47f, 0.66f to 0.45f, 0.63f to 0.48f).forEachIndexed { idx, (fx, fy) ->
                val tw = 0.35f + 0.65f * abs(sin(t * 2.5f + idx * 1.4f))
                drawCircle(Color.White.copy(alpha = 0.78f * tw), unit * 0.0045f, Offset(nx(fx), ny(fy)))
            }

            // ---- Expressive Eyes (blink + gaze + iris + eyelashes + emotion brows) ----
            val eyeY = ny(0.38f)
            val eyeDx = figW * 0.125f
            val eyeW = figW * 0.095f
            val eyeH = figH * 0.056f
            val isBlinking = blink > 0.962f
            val gazeShiftX = when {
                state == KayaVoiceState.THINKING -> eyeW * 0.22f
                emotion == KayAiEmotion.SHY -> -eyeW * 0.18f
                emotion == KayAiEmotion.JEALOUS -> eyeW * 0.24f
                else -> gaze * eyeW * 0.10f
            }
            val gazeShiftY = if (state == KayaVoiceState.THINKING) -eyeH * 0.16f else 0f

            for (side in listOf(-1f, 1f)) {
                val ex = nx(0.50f) + eyeDx * side

                // Eyebrows (expressive tilt for anger, naraz, sad, happy)
                val browBaseY = eyeY - eyeH * 1.18f
                val innerLift = when (emotion) {
                    KayAiEmotion.SADNESS, KayAiEmotion.CARING -> -eyeH * 0.22f
                    KayAiEmotion.ANGER, KayAiEmotion.NARAZ, KayAiEmotion.FRUSTRATION -> eyeH * 0.28f
                    KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL -> -eyeH * 0.16f
                    else -> 0f
                }
                val outerLift = when (emotion) {
                    KayAiEmotion.SADNESS -> eyeH * 0.16f
                    KayAiEmotion.ANGER -> -eyeH * 0.20f
                    else -> 0f
                }
                val browPath = Path().apply {
                    moveTo(ex - eyeW * 0.58f * side, browBaseY + innerLift)
                    quadraticTo(
                        ex, browBaseY - eyeH * 0.26f,
                        ex + eyeW * 0.62f * side, browBaseY + outerLift
                    )
                }
                drawPath(browPath, Color(0xFF0A2E21), style = Stroke(unit * 0.011f, cap = StrokeCap.Round))

                if (isBlinking || state == KayaVoiceState.IDLE && blink > 0.90f) {
                    // Graceful closed eyelid lash curve
                    val lash = Path().apply {
                        moveTo(ex - eyeW * 0.60f, eyeY + eyeH * 0.08f)
                        quadraticTo(ex, eyeY + eyeH * 0.35f, ex + eyeW * 0.60f, eyeY + eyeH * 0.08f)
                    }
                    drawPath(lash, Color(0xFF10241D), style = Stroke(unit * 0.014f, cap = StrokeCap.Round))
                } else {
                    // Sclera
                    val eyeClip = Path().apply {
                        moveTo(ex - eyeW * 0.62f, eyeY)
                        quadraticTo(ex, eyeY - eyeH * 0.72f, ex + eyeW * 0.62f, eyeY)
                        quadraticTo(ex, eyeY + eyeH * 0.62f, ex - eyeW * 0.62f, eyeY)
                        close()
                    }
                    drawPath(eyeClip, Color(0xFFFCFFFE))
                    clipPath(eyeClip) {
                        val ix = ex + gazeShiftX
                        val iy = eyeY + gazeShiftY
                        val irisR = eyeH * 0.54f
                        drawCircle(
                            Brush.radialGradient(
                                listOf(irisColor, emeraldMid, Color(0xFF04261B)),
                                center = Offset(ix, iy),
                                radius = irisR
                            ),
                            radius = irisR,
                            center = Offset(ix, iy)
                        )
                        // Pupil
                        drawCircle(Color(0xFF04140E), irisR * 0.44f, Offset(ix, iy))
                        // Bright anime catchlights
                        drawCircle(Color.White.copy(alpha = 0.96f), irisR * 0.25f, Offset(ix - irisR * 0.28f, iy - irisR * 0.28f))
                        drawCircle(Color.White.copy(alpha = 0.78f), irisR * 0.13f, Offset(ix + irisR * 0.26f, iy + irisR * 0.22f))
                    }
                    // Upper eyeliner + lashes
                    val upperLash = Path().apply {
                        moveTo(ex - eyeW * 0.66f, eyeY + eyeH * 0.04f)
                        quadraticTo(ex, eyeY - eyeH * 0.76f, ex + eyeW * 0.68f, eyeY - eyeH * 0.06f)
                    }
                    drawPath(upperLash, Color(0xFF071A13), style = Stroke(unit * 0.015f, cap = StrokeCap.Round))
                }
            }

            // ---- Delicate Nose Highlight ----
            val noseY = ny(0.47f)
            drawLine(
                Color(0xFFE0A498).copy(alpha = 0.65f),
                Offset(nx(0.495f), noseY - figH * 0.02f),
                Offset(nx(0.505f), noseY),
                strokeWidth = unit * 0.006f,
                cap = StrokeCap.Round
            )

            // ---- Expressive Glossy Lips (Lip-sync + Emotion Smile/Pout/Frown) ----
            val mouthY = ny(0.545f)
            val mouthW = figW * when (emotion) {
                KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL -> 0.078f
                KayAiEmotion.NARAZ, KayAiEmotion.SHY -> 0.052f
                else -> 0.066f
            }
            val openH = when (state) {
                KayaVoiceState.SPEAKING -> figH * (0.016f + 0.036f * mouthAnim * (0.5f + 0.5f * energy))
                KayaVoiceState.LISTENING -> figH * 0.011f
                else -> figH * 0.006f
            }
            val smileCurve = when (emotion) {
                KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL, KayAiEmotion.AFFECTION, KayAiEmotion.TEASING -> -figH * 0.014f
                KayAiEmotion.SADNESS, KayAiEmotion.ANGER, KayAiEmotion.NARAZ, KayAiEmotion.FRUSTRATION -> figH * 0.012f
                else -> -figH * 0.005f
            }

            // Mouth interior when speaking
            if (openH > figH * 0.010f) {
                drawOval(
                    Color(0xFF8A2B3E),
                    topLeft = Offset(nx(0.50f) - mouthW * 0.72f, mouthY - openH * 0.45f),
                    size = Size(mouthW * 1.44f, openH)
                )
            }
            // Glossy pink lips
            val lipColor = Color(0xFFFF7D96)
            val lipPath = Path().apply {
                moveTo(nx(0.50f) - mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY - openH * 0.55f, nx(0.50f) + mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY + openH * 0.75f + figH * 0.012f, nx(0.50f) - mouthW, mouthY + smileCurve)
                close()
            }
            drawPath(lipPath, lipColor)
            drawCircle(Color.White.copy(alpha = 0.55f), unit * 0.007f, Offset(nx(0.50f), mouthY + openH * 0.35f))

            // ---- Front Emerald Hair Bangs & Swaying Side Strands ----
            val hairShift = swayX * 1.4f
            listOf(
                Triple(0.50f, 0.28f, -1f),
                Triple(0.50f, 0.72f, 1f),
                Triple(0.32f, 0.20f, -1f),
                Triple(0.68f, 0.80f, 1f),
            ).forEach { (startX, endX, dir) ->
                val strand = Path().apply {
                    moveTo(nx(startX), ny(0.06f))
                    cubicTo(
                        nx((startX + endX) / 2f) + hairShift * 0.5f, ny(0.24f),
                        nx(endX) + hairShift * dir, ny(0.48f),
                        nx(endX + 0.04f * dir) + hairShift * 1.3f, ny(0.84f)
                    )
                }
                drawPath(strand, emeraldMid.copy(alpha = 0.88f), style = Stroke(unit * 0.020f, cap = StrokeCap.Round))
                drawPath(strand, emeraldLight.copy(alpha = 0.55f), style = Stroke(unit * 0.006f, cap = StrokeCap.Round))
            }

            // Pearl & starlight ornaments in hair
            listOf(0.22f to 0.16f, 0.18f to 0.28f, 0.78f to 0.18f, 0.82f to 0.32f).forEachIndexed { idx, (fx, fy) ->
                val px = nx(fx) + hairShift * 0.4f
                val py = ny(fy)
                drawCircle(Color.White.copy(alpha = 0.90f), unit * 0.011f, Offset(px, py))
                drawCircle(emeraldLight.copy(alpha = 0.45f), unit * 0.018f * abs(sin(t + idx)), Offset(px, py))
            }
        }

        // ---- Bottom Live Voice Waveform Meter ----
        val bars = 21
        val barAreaW = unit * 0.54f
        val barBaseY = top + figH + unit * 0.048f
        val spacing = barAreaW / bars
        for (i in 0 until bars) {
            val phase = i - bars / 2
            val env = 1f - abs(phase) / (bars / 2f) * 0.55f
            val wave = 0.5f + 0.5f * sin(t * (2.2f + energy * 3f) + i * 0.85f)
            val barH = unit * (0.010f + 0.068f * energy * env * (0.35f + 0.65f * wave))
            val bx = cx - barAreaW / 2f + i * spacing + spacing * 0.22f
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.90f), aura.copy(alpha = 0.65f))),
                topLeft = Offset(bx, barBaseY - barH / 2f),
                size = Size(spacing * 0.56f, barH),
                cornerRadius = CornerRadius(spacing * 0.28f)
            )
        }
    }
}
