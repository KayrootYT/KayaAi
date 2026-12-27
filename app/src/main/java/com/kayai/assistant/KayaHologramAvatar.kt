package com.kayai.assistant

import android.net.Uri
import android.widget.FrameLayout
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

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
 * Kaya's lifelike holographic portrait avatar.
 *
 * A real-human-style young woman drawn procedurally with soft gradients (skin shading,
 * dark flowing hair strands, glossy lips, detailed eyes) and a gentle blur/glow so she
 * reads like a softly-focused hologram rather than a cartoon. She reacts like she is
 * listening and talking: breathing, blinking, gaze shifts, nods while listening,
 * lip-sync + head bob while speaking, surprise flicker on interrupt, and full
 * emotion expressions (brows, eyelids, smile/frown/pout, head tilt, blush).
 *
 * This is an original procedural illustration (no photo/copied asset).
 */
@Composable
internal fun KayaVideoAvatar(
    speaking: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val exo = remember {
        ExoPlayer.Builder(context).build().apply {
            val item = MediaItem.fromUri(Uri.parse("android.resource://${context.packageName}/raw/kaya_avatar"))
            setMediaItem(item)
            repeatMode = Player.REPEAT_MODE_ALL
            playWhenReady = speaking
            volume = 0f
            prepare()
        }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exo
                useController = false
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
    )
}

@Composable
internal fun KayaHologramAvatar(
    state: KayaVoiceState,
    level: Float,
    accent: Color,
    modifier: Modifier = Modifier,
    emotion: KayAiEmotion = KayAiEmotion.NEUTRAL,
    male: Boolean = false,
) {
    val motion = rememberInfiniteTransition(label = "kaya-portrait-motion")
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
        val holoCyan = Color(0xFF6FE7FF)
        val aura = Color(
            red = (accent.red * 0.5f + holoCyan.red * 0.5f),
            green = (accent.green * 0.5f + holoCyan.green * 0.5f),
            blue = (accent.blue * 0.5f + holoCyan.blue * 0.5f),
            alpha = flicker,
        )

        // Soft hologram halo behind her.
        drawCircle(
            Brush.radialGradient(
                listOf(aura.copy(alpha = 0.30f), aura.copy(alpha = 0.07f), Color.Transparent),
                center = Offset(cx, cy), radius = unit * 0.52f
            ),
            radius = unit * 0.52f, center = Offset(cx, cy)
        )
        val ringR = unit * 0.47f
        drawArc(
            aura.copy(alpha = 0.5f), spin, 235f, false,
            topLeft = Offset(cx - ringR, cy - ringR), size = Size(ringR * 2, ringR * 2),
            style = Stroke(unit * 0.008f, cap = StrokeCap.Round)
        )
        if (state == KayaVoiceState.LISTENING) {
            val pulseR = ringR * (0.76f + 0.16f * breathe + 0.08f * level)
            drawCircle(aura.copy(alpha = 0.28f), pulseR, Offset(cx, cy), style = Stroke(unit * 0.006f))
        }

        // ---- Body/head motion: breathing float, listening nods, speaking bob, interrupt shake ----
        val breatheWave = sin(breathe * PI.toFloat() * 2f)
        val floatY = breatheWave * unit * 0.012f
        val swayX = sin(sway * PI.toFloat() * 2f) * unit * 0.010f
        val nodY = when (state) {
            KayaVoiceState.LISTENING -> sin(sway * PI.toFloat() * 4f) * unit * 0.006f
            KayaVoiceState.SPEAKING -> (mouthAnim - 0.6f) * unit * 0.010f
            else -> 0f
        }
        val shakeX = when (state) {
            KayaVoiceState.INTERRUPTED -> sin(t * 14f) * unit * 0.006f
            KayaVoiceState.ERROR -> sin(t * 9f) * unit * 0.004f
            else -> 0f
        }
        val headTilt = when {
            state == KayaVoiceState.THINKING -> -5f
            emotion == KayAiEmotion.SHY || emotion == KayAiEmotion.AFFECTION || emotion == KayAiEmotion.CARING -> 5.5f
            emotion == KayAiEmotion.JEALOUS || emotion == KayAiEmotion.NARAZ -> -4f
            emotion == KayAiEmotion.JOY || emotion == KayAiEmotion.EXCITEMENT -> -2f + breatheWave * 1.5f
            emotion == KayAiEmotion.SADNESS -> 3f
            emotion == KayAiEmotion.WORRY -> 3.5f
            emotion == KayAiEmotion.FAKE_ANGER -> -2.5f
            emotion == KayAiEmotion.SURPRISE -> -1.5f
            emotion == KayAiEmotion.PRIDE -> -2f
            emotion == KayAiEmotion.BOREDOM -> 4f
            else -> swayX / unit * 60f
        }

        val figW = unit * 0.64f
        val figH = unit * 0.80f
        val left = cx - figW / 2f + swayX + shakeX
        val top = cy - figH * 0.54f + floatY + nodY
        fun nx(fx: Float) = left + fx * figW
        fun ny(fy: Float) = top + fy * figH

        // Skin/hair palette (warm Indian skin tones, deep black-brown hair).
        val skinLight = Color(0xFFFFE3D3)
        val skinMid = Color(0xFFF0BE9E)
        val skinShadow = Color(0xFFD89A76)
        val hairDeep = Color(0xFF170D08)
        val hairMid = Color(0xFF2E1A0F)
        val hairLight = Color(0xFF5A3520)

        rotate(degrees = headTilt, pivot = Offset(cx, ny(0.40f))) {
            // ---- Back hair mass (soft-focus edge via wide translucent stroke first) ----
            val hairSideY = if (male) 0.40f else 0.52f
            val hairLowY = if (male) 0.54f else 0.90f
            val hairBottomY = if (male) 0.58f else 0.97f
            val backHair = Path().apply {
                moveTo(nx(0.50f), ny(0.03f))
                cubicTo(nx(0.78f), ny(0.04f), nx(0.88f), ny(0.24f), nx(0.86f) + swayX * 0.6f, ny(hairSideY))
                cubicTo(nx(0.84f), ny((hairSideY + hairLowY) / 2f), nx(0.76f), ny(hairLowY), nx(0.66f), ny(hairBottomY))
                lineTo(nx(0.34f), ny(hairBottomY))
                cubicTo(nx(0.24f), ny(hairLowY), nx(0.16f), ny((hairSideY + hairLowY) / 2f), nx(0.14f) - swayX * 0.6f, ny(hairSideY))
                cubicTo(nx(0.12f), ny(0.24f), nx(0.22f), ny(0.04f), nx(0.50f), ny(0.03f))
                close()
            }
            drawPath(backHair, hairDeep.copy(alpha = 0.35f), style = Stroke(unit * 0.045f))
            drawPath(
                backHair,
                Brush.verticalGradient(listOf(Color(0xFF332012), hairMid, hairDeep), startY = top, endY = top + figH)
            )

            // ---- Neck (with soft chin shadow) + clothing ----
            val neckPath = Path().apply {
                moveTo(nx(0.44f), ny(0.52f)); lineTo(nx(0.56f), ny(0.52f))
                lineTo(nx(0.565f), ny(0.72f))
                cubicTo(nx(0.52f), ny(0.76f), nx(0.48f), ny(0.76f), nx(0.435f), ny(0.72f))
                close()
            }
            drawPath(neckPath, Brush.verticalGradient(listOf(skinShadow, skinMid, skinLight)))
            val clothing = Path().apply {
                moveTo(nx(0.30f), ny(0.78f))
                cubicTo(nx(0.40f), ny(0.70f), nx(0.60f), ny(0.70f), nx(0.70f), ny(0.78f))
                cubicTo(nx(0.82f), ny(0.84f), nx(0.88f), ny(0.92f), nx(0.88f), ny(1.00f))
                lineTo(nx(0.12f), ny(1.00f))
                cubicTo(nx(0.12f), ny(0.92f), nx(0.18f), ny(0.84f), nx(0.30f), ny(0.78f))
                close()
            }
            drawPath(
                clothing,
                Brush.verticalGradient(listOf(Color(0xFF17514F), Color(0xFF0B2E33), Color(0xFF071E22)))
            )
            // Subtle clothing sheen + neckline shadow.
            drawPath(
                clothing,
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(nx(0.50f), ny(0.80f)), radius = figW * 0.30f
                )
            )

            // ---- Face shape (realistic proportions: wider forehead/cheeks, tapered chin) ----
            val face = Path().apply {
                moveTo(nx(0.50f), ny(0.145f))
                cubicTo(nx(0.665f), ny(0.15f), nx(0.695f), ny(0.28f), nx(0.675f), ny(0.42f))
                cubicTo(nx(0.655f), ny(0.53f), nx(0.60f), ny(0.605f), nx(0.50f), ny(0.615f))
                cubicTo(nx(0.40f), ny(0.605f), nx(0.345f), ny(0.53f), nx(0.325f), ny(0.42f))
                cubicTo(nx(0.305f), ny(0.28f), nx(0.335f), ny(0.15f), nx(0.50f), ny(0.145f))
                close()
            }
            drawPath(
                face,
                Brush.radialGradient(
                    listOf(skinLight, skinMid, skinShadow.copy(alpha = 0.9f)),
                    center = Offset(nx(0.50f), ny(0.36f)), radius = figW * 0.42f
                )
            )
            // Soft facial shading clipped to the face (fake-blur layers, no hard edges).
            clipPath(face) {
                // Forehead + cheekbone highlights.
                drawOval(
                    Brush.radialGradient(listOf(Color.White.copy(alpha = 0.20f), Color.Transparent), center = Offset(nx(0.50f), ny(0.26f)), radius = figW * 0.20f),
                    topLeft = Offset(nx(0.36f), ny(0.17f)), size = Size(figW * 0.28f, figH * 0.14f)
                )
                for (side in listOf(-1f, 1f)) {
                    drawOval(
                        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent), center = Offset(nx(0.50f + 0.11f * side), ny(0.47f)), radius = figW * 0.09f),
                        topLeft = Offset(nx(0.50f + 0.11f * side) - figW * 0.085f, ny(0.43f)),
                        size = Size(figW * 0.17f, figH * 0.07f)
                    )
                }
                // Side shadow (left warmer/darker) + chin/jaw shadow under lips.
                drawRect(
                    Brush.horizontalGradient(listOf(skinShadow.copy(alpha = 0.30f), Color.Transparent, skinShadow.copy(alpha = 0.12f))),
                    topLeft = Offset(nx(0.30f), ny(0.10f)), size = Size(figW * 0.40f, figH * 0.55f)
                )
                drawOval(
                    Brush.radialGradient(listOf(skinShadow.copy(alpha = 0.20f), Color.Transparent), center = Offset(nx(0.50f), ny(0.60f)), radius = figW * 0.13f),
                    topLeft = Offset(nx(0.41f), ny(0.56f)), size = Size(figW * 0.18f, figH * 0.07f)
                )
                // Cyan hologram rim wash on one side.
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent, aura.copy(alpha = 0.18f))),
                    topLeft = Offset(nx(0.30f), ny(0.10f)), size = Size(figW * 0.40f, figH * 0.55f)
                )
            }

            // Blush (stronger for shy/joy/affection; subtle for the male character).
            var blushAlpha = when (emotion) {
                KayAiEmotion.SHY, KayAiEmotion.AFFECTION -> 0.42f
                KayAiEmotion.JOY, KayAiEmotion.PLAYFUL, KayAiEmotion.EXCITEMENT -> 0.34f
                else -> 0.20f
            }
            if (male) blushAlpha *= 0.35f
            for (side in listOf(-1f, 1f)) {
                val bx = nx(0.50f + 0.125f * side)
                drawOval(
                    Brush.radialGradient(listOf(Color(0xFFF08A7D).copy(alpha = blushAlpha), Color.Transparent), center = Offset(bx, ny(0.48f)), radius = figW * 0.085f),
                    topLeft = Offset(bx - figW * 0.08f, ny(0.45f)), size = Size(figW * 0.16f, figH * 0.06f)
                )
            }
            // Tiny beauty mark (left cheek) for a lifelike touch.
            drawCircle(Color(0xFF6B3A26).copy(alpha = 0.55f), unit * 0.004f, Offset(nx(0.415f), ny(0.505f)))
            // Fine skin texture: deterministic micro-dots (pores/faint freckles), very low alpha.
            for (i in 0 until 42) {
                val seedX = ((i * 37) % 100) / 100f
                val seedY = ((i * 53) % 100) / 100f
                val tx = nx(0.36f + seedX * 0.28f)
                val ty = ny(0.30f + seedY * 0.27f)
                val shade = if (i % 2 == 0) skinShadow.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.06f)
                drawCircle(shade, unit * (0.0022f + 0.0012f * ((i * 7) % 3) / 2f), Offset(tx, ty))
            }

            // ---- Eyes: almond shape, brown iris, lids by emotion/state, blink, gaze ----
            val eyeY = ny(0.395f)
            val eyeDx = figW * 0.115f
            val eyeW = figW * 0.098f
            val baseEyeH = figH * 0.048f
            val lidOpen = when {
                state == KayaVoiceState.THINKING -> 0.78f
                state == KayaVoiceState.INTERRUPTED -> 1f
                emotion == KayAiEmotion.SHY -> 0.62f
                emotion == KayAiEmotion.BOREDOM -> 0.68f
                emotion == KayAiEmotion.SADNESS -> 0.70f
                emotion == KayAiEmotion.WORRY -> 0.74f
                emotion == KayAiEmotion.FAKE_ANGER -> 0.84f
                emotion == KayAiEmotion.ANGER || emotion == KayAiEmotion.NARAZ || emotion == KayAiEmotion.FRUSTRATION -> 0.80f
                emotion == KayAiEmotion.JOY || emotion == KayAiEmotion.PLAYFUL -> 0.84f
                else -> 0.96f
            }
            val eyeH = baseEyeH * lidOpen
            val gazeShiftX = when {
                state == KayaVoiceState.THINKING -> eyeW * 0.26f
                emotion == KayAiEmotion.SHY -> -eyeW * 0.20f
                emotion == KayAiEmotion.JEALOUS -> eyeW * 0.22f
                else -> gaze * eyeW * 0.10f
            }
            val gazeShiftY = when {
                state == KayaVoiceState.THINKING -> -eyeH * 0.22f
                emotion == KayAiEmotion.SHY || emotion == KayAiEmotion.SADNESS -> eyeH * 0.20f
                else -> 0f
            }
            val isBlinking = blink > 0.962f
            for (side in listOf(-1f, 1f)) {
                val ex = nx(0.50f) + eyeDx * side
                // Eyebrow: soft, tapered, double-layer (fake blur); shape follows emotion.
                val browY = eyeY - baseEyeH * 1.35f
                val innerLift = when (emotion) {
                    KayAiEmotion.SADNESS, KayAiEmotion.CARING, KayAiEmotion.WORRY -> -baseEyeH * 0.30f
                    KayAiEmotion.ANGER, KayAiEmotion.NARAZ, KayAiEmotion.FRUSTRATION, KayAiEmotion.FAKE_ANGER -> baseEyeH * 0.34f
                    KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL, KayAiEmotion.TEASING, KayAiEmotion.SURPRISE, KayAiEmotion.PRIDE -> -baseEyeH * 0.18f
                    else -> 0f
                }
                val outerLift = when (emotion) {
                    KayAiEmotion.SADNESS -> baseEyeH * 0.20f
                    KayAiEmotion.ANGER, KayAiEmotion.NARAZ -> -baseEyeH * 0.26f
                    KayAiEmotion.TEASING -> if (side < 0f) -baseEyeH * 0.30f else baseEyeH * 0.05f
                    else -> 0f
                }
                val browPath = Path().apply {
                    moveTo(ex - eyeW * 0.62f * side, browY + outerLift)
                    quadraticTo(ex, browY - baseEyeH * 0.34f + (innerLift + outerLift) / 2f, ex + eyeW * 0.62f * side, browY + innerLift)
                }
                drawPath(browPath, Color(0xFF4A2E1B).copy(alpha = 0.35f), style = Stroke(unit * 0.020f, cap = StrokeCap.Round))
                drawPath(browPath, Color(0xFF33200F).copy(alpha = 0.65f), style = Stroke(unit * 0.009f, cap = StrokeCap.Round))

                if (isBlinking) {
                    val lash = Path().apply {
                        moveTo(ex - eyeW * 0.55f, eyeY)
                        quadraticTo(ex, eyeY + baseEyeH * 0.38f, ex + eyeW * 0.55f, eyeY)
                    }
                    drawPath(lash, Color(0xFF2E1A10).copy(alpha = 0.75f), style = Stroke(unit * 0.010f, cap = StrokeCap.Round))
                } else {
                    val eyePath = Path().apply {
                        moveTo(ex - eyeW * 0.60f, eyeY)
                        quadraticTo(ex, eyeY - eyeH * 0.78f, ex + eyeW * 0.60f, eyeY)
                        quadraticTo(ex, eyeY + eyeH * 0.62f, ex - eyeW * 0.60f, eyeY)
                        close()
                    }
                    drawPath(eyePath, Color(0xFFF8F1E9))
                    clipPath(eyePath) {
                        val ix = ex + gazeShiftX
                        val iy = eyeY + gazeShiftY
                        val irisR = eyeH * 0.52f
                        drawCircle(
                            Brush.radialGradient(
                                listOf(Color(0xFF7A4A24), Color(0xFF4A2A12), Color(0xFF201004)),
                                center = Offset(ix, iy), radius = irisR
                            ),
                            radius = irisR, center = Offset(ix, iy)
                        )
                        // Dark limbal ring at the iris edge (key realism cue).
                        drawCircle(Color(0xFF1A0D04).copy(alpha = 0.75f), irisR, Offset(ix, iy), style = Stroke(irisR * 0.22f))
                        drawCircle(Color(0xFF120A04), irisR * 0.46f, Offset(ix, iy))
                        // Lower waterline glint.
                        drawArc(
                            Color.White.copy(alpha = 0.35f), 20f, 140f, false,
                            topLeft = Offset(ix - irisR, iy - irisR), size = Size(irisR * 2, irisR * 2),
                            style = Stroke(irisR * 0.10f)
                        )
                        drawCircle(Color.White.copy(alpha = 0.95f), irisR * 0.24f, Offset(ix - irisR * 0.30f, iy - irisR * 0.30f))
                        drawCircle(Color.White.copy(alpha = 0.65f), irisR * 0.11f, Offset(ix + irisR * 0.28f, iy + irisR * 0.24f))
                        // Upper eyelid skin covering the top by (1-lidOpen).
                        if (lidOpen < 0.98f) {
                            drawRect(
                                skinMid.copy(alpha = 0.95f),
                                topLeft = Offset(ex - eyeW, eyeY - eyeH),
                                size = Size(eyeW * 2f, eyeH * (1.25f - lidOpen))
                            )
                        }
                    }
                    // Upper lash line (soft) + a few outer lashes.
                    val upperLash = Path().apply {
                        moveTo(ex - eyeW * 0.60f, eyeY - eyeH * (lidOpen * 0.55f))
                        quadraticTo(ex, eyeY - eyeH * (0.35f + lidOpen * 0.45f), ex + eyeW * 0.60f, eyeY - eyeH * (lidOpen * 0.55f))
                    }
                    drawPath(upperLash, Color(0xFF2E1A10).copy(alpha = 0.80f), style = Stroke(unit * 0.010f, cap = StrokeCap.Round))
                    for (li in 0..2) {
                        val lx = ex + eyeW * 0.52f * side + li * eyeW * 0.05f * side
                        drawLine(
                            Color(0xFF2E1A10).copy(alpha = 0.55f),
                            Offset(lx, eyeY - eyeH * 0.30f),
                            Offset(lx + eyeW * 0.10f * side, eyeY - eyeH * (0.42f + li * 0.08f)),
                            strokeWidth = unit * 0.005f, cap = StrokeCap.Round
                        )
                    }
                    // Faint lower lid.
                    val lowerLid = Path().apply {
                        moveTo(ex - eyeW * 0.42f, eyeY + eyeH * 0.42f)
                        quadraticTo(ex, eyeY + eyeH * 0.68f, ex + eyeW * 0.42f, eyeY + eyeH * 0.42f)
                    }
                    drawPath(lowerLid, skinShadow.copy(alpha = 0.45f), style = Stroke(unit * 0.006f, cap = StrokeCap.Round))
                }
            }

            // Bindi (female character only): small deep-red dot with a tiny gold glint.
            if (!male) {
                drawCircle(Color(0xFF8E1F2F), unit * 0.010f, Offset(nx(0.50f), ny(0.322f)))
                drawCircle(Color(0xFFFFD37E).copy(alpha = 0.85f), unit * 0.0035f, Offset(nx(0.496f), ny(0.319f)))
            }

            // ---- Nose: soft shadow + nostrils ----
            val noseBaseY = ny(0.505f)
            drawLine(
                Color.White.copy(alpha = 0.16f),
                Offset(nx(0.492f), ny(0.43f)), Offset(nx(0.500f), noseBaseY),
                strokeWidth = unit * 0.008f, cap = StrokeCap.Round
            )
            for (side in listOf(-1f, 1f)) {
                drawOval(
                    Color(0xFFA66A48).copy(alpha = 0.38f),
                    topLeft = Offset(nx(0.50f + 0.028f * side) - figW * 0.014f, noseBaseY - figH * 0.008f),
                    size = Size(figW * 0.028f, figH * 0.014f)
                )
            }
            val noseBase = Path().apply {
                moveTo(nx(0.472f), noseBaseY + figH * 0.010f)
                quadraticTo(nx(0.50f), noseBaseY + figH * 0.022f, nx(0.528f), noseBaseY + figH * 0.010f)
            }
            drawPath(noseBase, Color(0xFFA66A48).copy(alpha = 0.30f), style = Stroke(unit * 0.006f, cap = StrokeCap.Round))

            // ---- Lips: glossy, emotion-shaped, lip-sync when speaking ----
            val mouthY = ny(0.562f)
            val mouthW = figW * when (emotion) {
                KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL -> 0.072f
                KayAiEmotion.NARAZ, KayAiEmotion.SHY -> 0.048f
                else -> 0.060f
            }
            val openH = when (state) {
                KayaVoiceState.SPEAKING -> figH * (0.014f + 0.034f * mouthAnim * (0.5f + 0.5f * energy))
                KayaVoiceState.LISTENING -> figH * 0.010f
                else -> figH * 0.005f
            }
            // Smile curve control: negative = smile up, positive = frown.
            val smileCurve = when (emotion) {
                KayAiEmotion.JOY, KayAiEmotion.EXCITEMENT, KayAiEmotion.PLAYFUL, KayAiEmotion.AFFECTION, KayAiEmotion.TEASING, KayAiEmotion.FAKE_ANGER, KayAiEmotion.PRIDE, KayAiEmotion.SURPRISE -> -figH * 0.016f
                KayAiEmotion.SADNESS, KayAiEmotion.ANGER, KayAiEmotion.NARAZ, KayAiEmotion.FRUSTRATION, KayAiEmotion.BOREDOM -> figH * 0.014f
                else -> -figH * 0.006f
            }
            if (openH > figH * 0.009f) {
                drawOval(
                    Color(0xFF7E2A38),
                    topLeft = Offset(nx(0.50f) - mouthW * 0.70f, mouthY - openH * 0.42f),
                    size = Size(mouthW * 1.40f, openH)
                )
                // Upper teeth hint when speaking wide.
                if (openH > figH * 0.030f) {
                    drawRoundRect(
                        Color.White.copy(alpha = 0.92f),
                        topLeft = Offset(nx(0.50f) - mouthW * 0.52f, mouthY - openH * 0.40f),
                        size = Size(mouthW * 1.04f, openH * 0.34f),
                        cornerRadius = CornerRadius(unit * 0.006f)
                    )
                }
            }
            // Lower lip (fuller, glossy).
            val lowerLip = Path().apply {
                moveTo(nx(0.50f) - mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY + openH * 0.85f + figH * 0.020f, nx(0.50f) + mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY + figH * 0.006f, nx(0.50f) - mouthW, mouthY + smileCurve)
                close()
            }
            drawPath(
                lowerLip,
                Brush.verticalGradient(
                    if (male) listOf(Color(0xFFB07A6E), Color(0xFF96604F)) else listOf(Color(0xFFDD7A7E), Color(0xFFC25560)),
                    startY = mouthY, endY = mouthY + figH * 0.03f
                )
            )
            drawOval(
                Color.White.copy(alpha = 0.35f),
                topLeft = Offset(nx(0.50f) - mouthW * 0.42f, mouthY + figH * 0.006f),
                size = Size(mouthW * 0.84f, figH * 0.010f)
            )
            // Upper lip with cupid's bow.
            val upperLip = Path().apply {
                moveTo(nx(0.50f) - mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f) - mouthW * 0.28f, mouthY - figH * 0.010f + smileCurve * 0.4f, nx(0.50f), mouthY - figH * 0.012f + smileCurve * 0.3f)
                quadraticTo(nx(0.50f) + mouthW * 0.28f, mouthY - figH * 0.010f + smileCurve * 0.4f, nx(0.50f) + mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY + figH * 0.004f + smileCurve, nx(0.50f) - mouthW, mouthY + smileCurve)
                close()
            }
            drawPath(
                upperLip,
                Brush.verticalGradient(
                    if (male) listOf(Color(0xFFB98A76), Color(0xFF9C6A58)) else listOf(Color(0xFFE58A8A), Color(0xFFC85A63)),
                    startY = mouthY - figH * 0.02f, endY = mouthY
                )
            )
            // Mouth line.
            val mouthLine = Path().apply {
                moveTo(nx(0.50f) - mouthW, mouthY + smileCurve)
                quadraticTo(nx(0.50f), mouthY + smileCurve * 1.6f + openH * 0.25f, nx(0.50f) + mouthW, mouthY + smileCurve)
            }
            drawPath(mouthLine, Color(0xFF8A3B44).copy(alpha = 0.55f), style = Stroke(unit * 0.006f, cap = StrokeCap.Round))

            // ---- Front hair: hairline strands + long waves over shoulders ----
            // Hairline sweeps across the forehead top.
            for (i in 0..6) {
                val fx = 0.36f + i * 0.047f
                val strand = Path().apply {
                    moveTo(nx(fx), ny(0.10f))
                    quadraticTo(nx(fx + 0.02f), ny(0.16f), nx(fx + 0.015f), ny(0.20f))
                }
                drawPath(strand, hairMid.copy(alpha = 0.75f), style = Stroke(unit * 0.009f, cap = StrokeCap.Round))
            }
            // Side-part shine band (soft).
            val shine = Path().apply {
                moveTo(nx(0.34f), ny(0.08f))
                cubicTo(nx(0.30f), ny(0.30f), nx(0.26f), ny(0.55f), nx(0.24f) + swayX * 0.8f, ny(0.82f))
            }
            drawPath(shine, hairLight.copy(alpha = 0.35f), style = Stroke(unit * 0.035f, cap = StrokeCap.Round))
            // Wavy locks over shoulders, swaying gently.
            val lockStarts = if (male) emptyList() else listOf(0.24f, 0.31f, 0.69f, 0.76f, 0.28f, 0.72f)
            lockStarts.forEachIndexed { li, fx ->
                val dir = if (fx < 0.5f) -1f else 1f
                val swayAmt = swayX * (1.1f + li * 0.12f) * dir * -1f
                val waveSign = if (li % 2 == 0) 1f else -1f
                val lock = Path().apply {
                    moveTo(nx(fx), ny(0.14f))
                    cubicTo(
                        nx(fx + 0.055f * dir * waveSign), ny(0.38f),
                        nx(fx - 0.045f * dir * waveSign) + swayAmt, ny(0.62f),
                        nx(fx + 0.035f * dir * waveSign) + swayAmt * 1.2f, ny(0.92f)
                    )
                }
                drawPath(lock, hairDeep.copy(alpha = 0.85f), style = Stroke(unit * 0.026f, cap = StrokeCap.Round))
                drawPath(lock, hairMid.copy(alpha = 0.8f), style = Stroke(unit * 0.014f, cap = StrokeCap.Round))
                drawPath(lock, hairLight.copy(alpha = 0.45f), style = Stroke(unit * 0.005f, cap = StrokeCap.Round))
            }
            // Cyan hologram rim light along right hair + shoulder edge.
            val rim = Path().apply {
                moveTo(nx(0.72f), ny(0.10f))
                cubicTo(nx(0.84f), ny(0.26f), nx(0.82f), ny(0.52f), nx(0.80f), ny(0.74f))
                cubicTo(nx(0.79f), ny(0.84f), nx(0.76f), ny(0.92f), nx(0.72f), ny(0.97f))
            }
            drawPath(rim, aura.copy(alpha = 0.55f * flicker), style = Stroke(unit * 0.010f, cap = StrokeCap.Round))
            drawPath(rim, Color.White.copy(alpha = 0.5f * flicker), style = Stroke(unit * 0.004f, cap = StrokeCap.Round))
            // Flyaway baby hairs along the hairline and sides (female character).
            if (!male) for (i in 0 until 10) {
                val fx = 0.30f + i * 0.044f
                val swayAmt = swayX * (0.6f + (i % 3) * 0.3f)
                val fly = Path().apply {
                    moveTo(nx(fx), ny(0.07f + (i % 2) * 0.02f))
                    quadraticTo(
                        nx(fx + 0.02f) + swayAmt, ny(0.13f),
                        nx(fx + 0.035f) + swayAmt * 1.3f, ny(0.19f + (i % 3) * 0.02f)
                    )
                }
                drawPath(fly, hairMid.copy(alpha = 0.5f), style = Stroke(unit * 0.0035f, cap = StrokeCap.Round))
            }
            // Gold jhumka earrings (female character): stud + swinging bell drop, over the front hair.
            if (!male) for (side in listOf(-1f, 1f)) {
                val earX = nx(0.50f + 0.185f * side)
                val earY = ny(0.475f)
                val swing = sin(sway * PI.toFloat() * 2f - side * 0.7f) * unit * 0.006f
                val bellY = earY + unit * 0.028f
                // Stud
                drawCircle(Color(0xFFFFD37E), unit * 0.007f, Offset(earX, earY))
                drawCircle(Color.White.copy(alpha = 0.8f), unit * 0.0025f, Offset(earX - unit * 0.002f, earY - unit * 0.002f))
                // Chain + bell
                drawLine(
                    Color(0xFFFFD37E).copy(alpha = 0.9f),
                    Offset(earX, earY + unit * 0.006f),
                    Offset(earX + swing, bellY - unit * 0.008f),
                    strokeWidth = unit * 0.003f, cap = StrokeCap.Round
                )
                val bell = Path().apply {
                    moveTo(earX + swing - unit * 0.009f, bellY + unit * 0.010f)
                    quadraticTo(earX + swing, bellY - unit * 0.006f, earX + swing + unit * 0.009f, bellY + unit * 0.010f)
                    quadraticTo(earX + swing + unit * 0.011f, bellY + unit * 0.018f, earX + swing, bellY + unit * 0.020f)
                    quadraticTo(earX + swing - unit * 0.011f, bellY + unit * 0.018f, earX + swing - unit * 0.009f, bellY + unit * 0.010f)
                    close()
                }
                drawPath(bell, Brush.verticalGradient(listOf(Color(0xFFFFE3A0), Color(0xFFD9A441))))
                drawCircle(Color(0xFFFFF0C0), unit * 0.003f, Offset(earX + swing - unit * 0.003f, bellY + unit * 0.006f))
            }
        }

        // ---- Subtle hologram scanlines over hair/clothing + floating dust ----
        val scanStep = unit * 0.035f
        var sy = top + figH * 0.10f
        var lineIdx = 0
        while (sy < top + figH * 0.98f) {
            val phase = ((sy - top) / figH + scanStep * 0.0f)
            val moving = abs(sin(t * 1.6f + lineIdx * 0.7f)) * 0.05f
            drawLine(
                aura.copy(alpha = 0.05f + moving * 0.4f),
                Offset(left + figW * 0.10f, sy), Offset(left + figW * 0.90f, sy),
                strokeWidth = unit * 0.003f
            )
            sy += scanStep; lineIdx++
        }
        for (i in 0 until 18) {
            val seed = (i * 37 % 100) / 100f
            val px = cx + (seed - 0.5f) * unit * 0.9f
            val rise = ((seed + t * 0.02f + i * 0.11f) % 1f)
            val py = cy + unit * 0.42f - rise * unit * 0.85f
            val tw = 0.25f + 0.75f * abs(sin(t * 2f + i * 1.7f))
            drawCircle(Color.White.copy(alpha = 0.45f * tw * flicker), unit * 0.004f, Offset(px, py))
        }

        // ---- Bottom live waveform meter ----
        val bars = 21
        val barAreaW = unit * 0.54f
        val barBaseY = top + figH + unit * 0.045f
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

/** Selectable AI assistant characters (VoisLabs-style picker: round portraits, Male/Female). */
enum class KayaAvatarCharacter(val label: String, val gender: String, val tagline: String) {
    FEMALE("Kaya", "Female", "Garam-dil, chulbuli AI companion"),
    MALE("Kabir", "Male", "Shaant, samajhdaar AI companion"),
}

object KayaAvatarCharacterPref {
    private const val PREFS = "kayai_voice_studio"
    private const val KEY = "avatar_character"

    fun read(context: android.content.Context): KayaAvatarCharacter {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getString(KEY, KayaAvatarCharacter.FEMALE.name)
        return runCatching { KayaAvatarCharacter.valueOf(raw ?: KayaAvatarCharacter.FEMALE.name) }
            .getOrDefault(KayaAvatarCharacter.FEMALE)
    }

    fun write(context: android.content.Context, character: KayaAvatarCharacter) {
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(KEY, character.name).apply()
    }
}
