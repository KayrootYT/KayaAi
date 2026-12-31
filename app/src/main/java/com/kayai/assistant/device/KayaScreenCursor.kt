package com.kayai.assistant.device

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot

/**
 * Smooth, non-touchable floating AI cursor drawn as a compact 96dp x 96dp overlay
 * (never a full-screen window, so Android 12+ touch pass-through stays unaffected).
 *
 * Uses Gravity.TOP | Gravity.START with the arrow tip anchored at the window center,
 * so screen coordinates from AccessibilityNodeInfo / Vision match the pointer tip
 * pixel-for-pixel.
 */
internal class KayaScreenCursor(private val context: Context) {
    enum class Mode { MOVE, TAP, LONG_PRESS, TYPE, SWIPE }

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val windowSize = (96f * density).toInt().coerceIn(160, 340)

    private var cursorView: CursorView? = null
    private var params: WindowManager.LayoutParams? = null
    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var fadeAnimator: ValueAnimator? = null
    private var currentX = context.resources.displayMetrics.widthPixels * 0.5f
    private var currentY = context.resources.displayMetrics.heightPixels * 0.5f
    private var attached = false

    private val autoHideRunnable = Runnable { fadeOutAndDetach() }

    /** Glides smoothly to (x, y) and triggers a tap ripple at the tip. */
    fun moveToAndTap(x: Int, y: Int, longPress: Boolean = false) {
        if (!canDraw()) return
        val mode = if (longPress) Mode.LONG_PRESS else Mode.TAP
        handler.post {
            showAndGlide(x.toFloat(), y.toFloat(), mode, glideMs = 260L) {
                playRipple(mode, if (longPress) 650L else 420L)
            }
        }
    }

    /** Glides smoothly to a search/text field and shows a glowing focus ring. */
    fun moveToAndType(x: Int, y: Int) {
        if (!canDraw()) return
        handler.post {
            showAndGlide(x.toFloat(), y.toFloat(), Mode.TYPE, glideMs = 260L) {
                playRipple(Mode.TYPE, 520L)
            }
        }
    }

    /** Glides to start point, then drags smoothly along the exact swipe/scroll path. */
    fun animateSwipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Long = 360L) {
        if (!canDraw()) return
        handler.post {
            showAndGlide(startX.toFloat(), startY.toFloat(), Mode.SWIPE, glideMs = 180L) {
                playRipple(Mode.SWIPE, durationMs.coerceIn(240L, 900L))
                glideLinear(
                    endX.toFloat(),
                    endY.toFloat(),
                    durationMs.coerceIn(240L, 900L),
                    null
                )
            }
        }
    }

    /** Pure glide without a tap ripple (used when hovering over a target). */
    fun moveTo(x: Int, y: Int) {
        if (!canDraw()) return
        handler.post { showAndGlide(x.toFloat(), y.toFloat(), Mode.MOVE, glideMs = 280L, null) }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        handler.post {
            cancelAnimators()
            detachNow()
        }
    }

    private fun canDraw(): Boolean =
        windowManager != null && runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    private fun ensureAttached(x: Float, y: Float): CursorView? {
        val wm = windowManager ?: return null
        val existing = cursorView
        if (attached && existing != null) return existing

        val view = CursorView(context, density)
        val lp = WindowManager.LayoutParams(
            windowSize,
            windowSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = (x - windowSize / 2f).toInt()
            this.y = (y - windowSize / 2f).toInt()
        }
        return if (runCatching { wm.addView(view, lp) }.isSuccess) {
            cursorView = view
            params = lp
            currentX = x
            currentY = y
            attached = true
            view
        } else {
            null
        }
    }

    private fun showAndGlide(
        targetX: Float,
        targetY: Float,
        mode: Mode,
        glideMs: Long,
        onArrive: (() -> Unit)?
    ) {
        handler.removeCallbacks(autoHideRunnable)
        fadeAnimator?.cancel()
        val wasAttached = attached
        val view = ensureAttached(targetX, targetY) ?: return
        view.alpha = 1f
        view.mode = mode
        view.invalidate()

        val dist = hypot((targetX - currentX).toDouble(), (targetY - currentY).toDouble()).toFloat()
        if (!wasAttached || dist < 12f) {
            updatePosition(targetX, targetY)
            onArrive?.invoke()
        } else {
            val scaledMs = (glideMs * (dist / (320f * density)).coerceIn(0.65f, 1.35f)).toLong()
                .coerceIn(140L, 420L)
            glideLinear(targetX, targetY, scaledMs, onArrive)
        }
        handler.postDelayed(autoHideRunnable, IDLE_HIDE_MS)
    }

    private fun glideLinear(targetX: Float, targetY: Float, durationMs: Long, onDone: (() -> Unit)?) {
        moveAnimator?.cancel()
        val startX = currentX
        val startY = currentY
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                updatePosition(startX + (targetX - startX) * f, startY + (targetY - startY) * f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === moveAnimator) {
                        updatePosition(targetX, targetY)
                        onDone?.invoke()
                    }
                }
            })
            start()
        }
    }

    private fun playRipple(mode: Mode, durationMs: Long) {
        val view = cursorView ?: return
        rippleAnimator?.cancel()
        view.mode = mode
        rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { anim ->
                view.ripple = anim.animatedValue as Float
                view.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === rippleAnimator) {
                        view.ripple = 0f
                        view.invalidate()
                    }
                }
            })
            start()
        }
    }

    private fun updatePosition(x: Float, y: Float) {
        val wm = windowManager ?: return
        val view = cursorView ?: return
        val lp = params ?: return
        if (!attached) return
        currentX = x
        currentY = y
        lp.x = (x - windowSize / 2f).toInt()
        lp.y = (y - windowSize / 2f).toInt()
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun fadeOutAndDetach() {
        val view = cursorView ?: return
        fadeAnimator?.cancel()
        fadeAnimator = ValueAnimator.ofFloat(view.alpha, 0f).apply {
            duration = 280L
            addUpdateListener { anim ->
                view.alpha = anim.animatedValue as Float
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation === fadeAnimator && view.alpha <= 0.02f) detachNow()
                }
            })
            start()
        }
    }

    private fun cancelAnimators() {
        moveAnimator?.cancel()
        rippleAnimator?.cancel()
        fadeAnimator?.cancel()
        moveAnimator = null
        rippleAnimator = null
        fadeAnimator = null
    }

    private fun detachNow() {
        val wm = windowManager
        val view = cursorView
        if (wm != null && view != null && attached) {
            runCatching { wm.removeView(view) }
        }
        cursorView = null
        params = null
        attached = false
    }

    /** Sleek glowing AI pointer drawn with its exact hotspot tip at the center of the view. */
    private class CursorView(context: Context, private val d: Float) : View(context) {
        var mode: Mode = Mode.MOVE
        var ripple: Float = 0f

        private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pointerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pointerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 2.0f * d
            strokeJoin = Paint.Join.ROUND
        }
        private val pointerPath = Path()

        init {
            contentDescription = "Kaya AI cursor"
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f

            val accent = when (mode) {
                Mode.TYPE -> Color.rgb(94, 242, 185)
                Mode.SWIPE -> Color.rgb(168, 128, 255)
                Mode.LONG_PRESS -> Color.rgb(255, 196, 84)
                else -> Color.rgb(104, 224, 255)
            }

            // Soft glow aura around the hotspot tip.
            auraPaint.color = Color.argb(64, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(cx, cy, 13f * d, auraPaint)

            // Expanding ripple ring when tapping / typing / dragging.
            if (ripple > 0.01f) {
                val maxR = when (mode) {
                    Mode.LONG_PRESS -> 38f * d
                    Mode.TYPE -> 30f * d
                    Mode.SWIPE -> 22f * d
                    else -> 32f * d
                }
                val r = 6f * d + (maxR - 6f * d) * ripple
                val alpha = ((1f - ripple) * 230f).toInt().coerceIn(0, 255)
                ringPaint.color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
                ringPaint.strokeWidth = (3.4f - 2.0f * ripple) * d
                canvas.drawCircle(cx, cy, r, ringPaint)

                // Crisp inner white flash at the start of a tap.
                if (ripple < 0.45f) {
                    val innerAlpha = ((1f - ripple / 0.45f) * 210f).toInt().coerceIn(0, 255)
                    dotPaint.color = Color.argb(innerAlpha, 255, 255, 255)
                    canvas.drawCircle(cx, cy, (5f + 5f * ripple) * d, dotPaint)
                }
            }

            // Slight press bounce during tap.
            val pressScale = if ((mode == Mode.TAP || mode == Mode.LONG_PRESS) && ripple in 0.01f..0.4f) {
                0.86f + 0.14f * (ripple / 0.4f)
            } else 1f

            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(pressScale, pressScale)

            // Pointer tip sits right at (0, 0) = (cx, cy).
            pointerPath.reset()
            pointerPath.moveTo(0f, 0f)
            pointerPath.lineTo(0f, 24f * d)
            pointerPath.lineTo(6.8f * d, 18.2f * d)
            pointerPath.lineTo(12.2f * d, 26.8f * d)
            pointerPath.lineTo(16.0f * d, 24.4f * d)
            pointerPath.lineTo(10.6f * d, 16.0f * d)
            pointerPath.lineTo(18.5f * d, 15.2f * d)
            pointerPath.close()

            pointerFill.shader = LinearGradient(
                0f, 0f, 18f * d, 26f * d,
                accent,
                Color.rgb(138, 92, 255),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(pointerPath, pointerFill)
            canvas.drawPath(pointerPath, pointerStroke)

            // Tiny bright tip beacon dot.
            dotPaint.color = Color.WHITE
            canvas.drawCircle(0f, 0f, 2.2f * d, dotPaint)
            canvas.restore()
        }
    }

    companion object {
        private const val IDLE_HIDE_MS = 2_800L
    }
}
