package com.kayai.assistant.ui

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sin

private val NEON = intArrayOf(
    0xFF00F0FF.toInt(), 0xFF7B2FFF.toInt(), 0xFFFF2BD6.toInt(),
    0xFFFF8A00.toInt(), 0xFF00FF9D.toInt(), 0xFF00F0FF.toInt()
)

/**
 * active = Live voice chal raha hai
 * level  = mic/TTS ki awaaz, 0f..1f
 */
@Composable
fun NeonRingOverlay(
    active: Boolean,
    level: () -> Float = { 0f },
    cornerRadius: Dp = 36.dp
) {
    val show by animateFloatAsState(if (active) 1f else 0f, tween(600), label = "ring")
    if (!active && show == 0f) return

    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { time = (it - start) / 1e9f }
    }

    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
    }
    val dot = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val matrix = remember { Matrix() }
    val pos = remember { FloatArray(2) }
    // Draw ke andar state write nahi karte, isliye plain holders.
    val cache = remember { arrayOfNulls<Any>(2) }
    val smooth = remember { FloatArray(1) }

    Canvas(Modifier.fillMaxSize()) {
        val t = time
        val w = size.width
        val h = size.height
        if (cache[0] != size) {
            cache[0] = size
            cache[1] = SweepGradient(w / 2, h / 2, NEON, null)
        }
        val shader = cache[1] as SweepGradient
        smooth[0] += (level().coerceIn(0f, 1f) - smooth[0]) * 0.2f
        val breath = (sin(t * 2.4f) + 1f) / 2f
        val power = 1f + smooth[0] * 1.6f + breath * 0.25f

        matrix.setRotate(t * 90f, w / 2, h / 2)
        shader.setLocalMatrix(matrix)
        paint.shader = shader

        val inset = 3.dp.toPx()
        val r = cornerRadius.toPx()
        path.reset()
        path.addRoundRect(RectF(inset, inset, w - inset, h - inset), r, r, Path.Direction.CW)
        measure.setPath(path, true)

        drawIntoCanvas { c ->
            // Glow ki 5 layers: bahar halki, andar tez
            val widths = floatArrayOf(34f, 22f, 13f, 7f, 3f)
            val alphas = floatArrayOf(0.07f, 0.13f, 0.25f, 0.55f, 1f)
            for (i in widths.indices) {
                paint.strokeWidth = widths[i].dp.toPx() * if (i < 3) power else 1f
                paint.alpha = (alphas[i] * show * 255).toInt()
                c.nativeCanvas.drawPath(path, paint)
            }
            // 2 comets jo ring par daudte hain
            val len = measure.length
            for (k in 0..1) {
                val head = (t * 0.28f + k * 0.5f) % 1f
                for (j in 0 until 28) {
                    val f = 1f - j / 28f
                    val d = ((head - j * 0.004f + 1f) % 1f) * len
                    measure.getPosTan(d, pos, null)
                    dot.color = android.graphics.Color.WHITE
                    dot.alpha = (f * f * show * 255).toInt()
                    c.nativeCanvas.drawCircle(pos[0], pos[1], (1f + 3f * f).dp.toPx(), dot)
                }
            }
        }
    }
}
