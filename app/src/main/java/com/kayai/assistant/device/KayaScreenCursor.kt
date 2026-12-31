// Adapted from SkydivePointer / SkydiveOverlays in fundotinc/joyride
// (Copyright (c) 2026 Thomas Dimson and contributors). SPDX-License-Identifier: MIT.
// Modified for KayaAi: TYPE_ACCESSIBILITY_OVERLAY inside KayAiAccessibilityService
// (works without SYSTEM_ALERT_WINDOW / Display-over-other-apps permission),
// mode-colored tap/type/swipe pulses, smooth auto-hide when idle.
package com.kayai.assistant.device

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
import android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.kayai.assistant.R

/**
 * Floating AI pointer rendered via TYPE_ACCESSIBILITY_OVERLAY so it ALWAYS shows
 * over every app (including YouTube, Chrome, search bars) as soon as Accessibility
 * is enabled — no extra "Display over other apps" permission needed.
 *
 * The window is strictly FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE and trusted by
 * Android's Accessibility input layer, so it never intercepts or blocks touches.
 */
internal class KayaScreenCursor(private val service: AccessibilityService) {
    enum class Mode { MOVE, TAP, LONG_PRESS, TYPE, SWIPE }

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var layer: PointerLayer? = null
    private var attached = false
    private val autoHideRunnable = Runnable { layer?.hide() }

    /** Parks the pointer gently on screen (e.g. right when launching YouTube) so the user sees it wake up. */
    fun wakeUp() {
        handler.post {
            val view = ensureAttached() ?: return@post
            scheduleHide()
            view.parkIfHidden()
        }
    }

    /** Glides smoothly to (x, y) and triggers a tap ripple + press bounce at the exact tip. */
    fun moveToAndTap(x: Int, y: Int, longPress: Boolean = false) {
        handler.post {
            val view = ensureAttached() ?: return@post
            scheduleHide()
            val mode = if (longPress) Mode.LONG_PRESS else Mode.TAP
            view.point(x.toFloat(), y.toFloat(), mode, press = true, travelMs = if (longPress) 240L else 200L)
        }
    }

    /** Glides smoothly to a search/text field and shows a glowing green-cyan focus ring. */
    fun moveToAndType(x: Int, y: Int) {
        handler.post {
            val view = ensureAttached() ?: return@post
            scheduleHide()
            view.point(x.toFloat(), y.toFloat(), Mode.TYPE, press = true, travelMs = 210L)
        }
    }

    /** Glides to start point, then drags visibly along the exact swipe/scroll path. */
    fun animateSwipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Long = 360L) {
        handler.post {
            val view = ensureAttached() ?: return@post
            scheduleHide()
            val clamped = durationMs.coerceIn(200L, 900L)
            view.point(startX.toFloat(), startY.toFloat(), Mode.SWIPE, press = true, travelMs = 110L)
            handler.postDelayed({
                if (attached && layer === view) {
                    view.point(endX.toFloat(), endY.toFloat(), Mode.SWIPE, press = false, travelMs = clamped)
                    scheduleHide()
                }
            }, 115L)
        }
    }

    /** Pure glide without a press ripple. */
    fun moveTo(x: Int, y: Int) {
        handler.post {
            val view = ensureAttached() ?: return@post
            scheduleHide()
            view.point(x.toFloat(), y.toFloat(), Mode.MOVE, press = false, travelMs = 200L)
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        handler.post {
            val view = layer
            val wm = windowManager
            if (view != null) {
                view.hideNow()
                if (wm != null && attached) {
                    runCatching { wm.removeViewImmediate(view) }
                }
            }
            layer = null
            attached = false
        }
    }

    private fun scheduleHide() {
        handler.removeCallbacks(autoHideRunnable)
        handler.postDelayed(autoHideRunnable, IDLE_HIDE_MS)
    }

    private fun ensureAttached(): PointerLayer? {
        val wm = windowManager ?: return null
        val existing = layer
        if (attached && existing != null && (existing.isAttachedToWindow || existing.parent != null)) return existing
        if (existing != null && attached) {
            runCatching { wm.removeViewImmediate(existing) }
            layer = null
            attached = false
        }
        val view = PointerLayer(service)
        val lp = WindowManager.LayoutParams(
            MATCH_PARENT,
            MATCH_PARENT,
            TYPE_ACCESSIBILITY_OVERLAY,
            FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Kaya AI Pointer"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return if (runCatching { wm.addView(view, lp) }.isSuccess) {
            layer = view
            attached = true
            view
        } else {
            null
        }
    }

    /**
     * Joyride-style cursor layer: the tip of R.drawable.kaya_cursor sits at (4dp, 4dp) inside
     * its 44dp box, shares the exact screen coordinate with the expanding pulse ring and the
     * injected Accessibility gesture, rocks gently when idle, and auto-flips at screen edges.
     */
    private class PointerLayer(context: Context) : FrameLayout(context) {
        private val d = resources.displayMetrics.density
        private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
        private val pressOvershoot = OvershootInterpolator(2f)
        private val ink = 0xff161522.toInt()
        private var destination: PointF? = null
        private var pulseAccent: Int = Color.WHITE

        private val cursor = ImageView(context).apply {
            setImageResource(R.drawable.kaya_cursor)
            setLayerType(LAYER_TYPE_SOFTWARE, Paint().apply {
                setShadowLayer(2.5f * d, 0f, 1f * d, 0xbd10142c.toInt())
            })
            alpha = 0f
        }

        private val idle = CursorIdle()
        private val rocking = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CursorIdle.PERIOD_MS
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
        }

        private val pulse = object : View(context) {
            private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                pen.color = ink
                pen.strokeWidth = 5f * d
                canvas.drawCircle(width / 2f, height / 2f, 27f * d, pen)
                pen.color = pulseAccent
                pen.strokeWidth = 3f * d
                canvas.drawCircle(width / 2f, height / 2f, 27f * d, pen)
            }
        }.apply {
            alpha = 0f
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            clipChildren = false
            layoutDirection = LAYOUT_DIRECTION_LTR
            addView(pulse, (62f * d).toInt(), (62f * d).toInt())
            addView(cursor, (44f * d).toInt(), (44f * d).toInt())
            cursor.pivotX = 4f * d
            cursor.pivotY = 4f * d
        }

        fun parkIfHidden() {
            if (cursor.alpha > 0.05f) return
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            val h = if (height > 0) height else resources.displayMetrics.heightPixels
            val startX = destination?.x ?: (w * 0.38f)
            val startY = destination?.y ?: (h * 0.33f)
            point(startX, startY, Mode.MOVE, press = true, travelMs = 0L)
        }

        fun point(x: Float, y: Float, mode: Mode, press: Boolean, travelMs: Long) {
            val w = if (width > 0) width else resources.displayMetrics.widthPixels
            val h = if (height > 0) height else resources.displayMetrics.heightPixels
            val moved = destination?.equals(x, y) != true
            if (moved) destination = PointF(x, y)
            val effTravel = if (travelMs <= 0L) 0L else travelMs.coerceIn(90L, 650L)

            if (isAttachedToWindow && !rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) {
                rocking.start()
            }
            if (rocking.isStarted && (moved || press)) {
                idle.move(rocking.currentPlayTime, if (press) maxOf(effTravel, PRESS_MS) else effTravel)
            }

            val left = x - cursor.pivotX
            val top = y - cursor.pivotY
            val sx = if (x + 41f * d > w) -1f else 1f
            val sy = if (y + 41f * d > h) -1f else 1f

            if (moved || cursor.alpha < 0.05f) {
                cursor.animate().cancel()
                cursor.scaleX = sx
                cursor.scaleY = sy
                if (cursor.alpha < 0.05f || effTravel == 0L) {
                    cursor.translationX = left
                    cursor.translationY = top
                    cursor.alpha = 1f
                } else {
                    cursor.animate()
                        .translationX(left)
                        .translationY(top)
                        .alpha(1f)
                        .setDuration(effTravel)
                        .setInterpolator(glide)
                        .start()
                }
            }

            if (!press) return
            pulseAccent = when (mode) {
                Mode.TYPE -> Color.rgb(94, 242, 185)
                Mode.SWIPE -> Color.rgb(168, 128, 255)
                Mode.LONG_PRESS -> Color.rgb(255, 196, 84)
                else -> Color.WHITE
            }
            pulse.invalidate()
            pulse.animate().cancel()
            pulse.translationX = x - 31f * d
            pulse.translationY = y - 31f * d
            pulse.alpha = 1f
            pulse.scaleX = 0.25f
            pulse.scaleY = 0.25f
            pulse.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(0f)
                .setDuration(if (mode == Mode.LONG_PRESS) 520L else 330L)
                .start()

            cursor.scaleX = sx * 0.82f
            cursor.scaleY = sy * 0.74f
            cursor.animate()
                .scaleX(sx)
                .scaleY(sy)
                .setDuration(PRESS_MS)
                .setInterpolator(pressOvershoot)
                .start()
        }

        fun hide() {
            pulse.animate().cancel()
            pulse.alpha = 0f
            cursor.animate().cancel()
            cursor.animate()
                .alpha(0f)
                .setDuration(260L)
                .withEndAction {
                    rocking.cancel()
                    cursor.rotation = 0f
                    idle.reset()
                }
                .start()
        }

        fun hideNow() {
            pulse.animate().cancel()
            cursor.animate().cancel()
            pulse.alpha = 0f
            cursor.alpha = 0f
            rocking.cancel()
            cursor.rotation = 0f
            idle.reset()
        }

        override fun onDetachedFromWindow() {
            rocking.cancel()
            cursor.rotation = 0f
            idle.reset()
            super.onDetachedFromWindow()
        }

        private companion object {
            const val PRESS_MS = 190L
        }
    }

    companion object {
        private const val IDLE_HIDE_MS = 4_000L
    }
}
