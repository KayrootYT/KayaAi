package com.kayai.assistant

import android.content.Context
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import com.kayai.assistant.voice.KayaVoiceState

/**
 * Ported from the fun.inc Joyride SkyView (MIT/Apache-2.0, Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company). Only the
 * pouch changes the onboarding state; the other scenes are illustrations.
 * KayaAi tap adaptation: a tap with no drag fires the click listener (the
 * app's tap-to-talk action) and only replays the intro when none is set.
 */
internal enum class KayaSkyScene { WELCOME, SIGN_IN, ACCESS, HOME }

internal class KayaSkyView(
    context: Context,
    private val scene: KayaSkyScene,
    private val listener: Listener,
    private val interactive: Boolean = true
) : KayaKineticView(context) {

    interface Listener {
        fun progress(motion: KayaTriMotion)
        fun failed()
    }

    private val motion = KayaTriMotion(resources.displayMetrics.density, scene != KayaSkyScene.WELCOME)
    private val renderer = KayaTriRenderer(motion, scene) { error ->
        post {
            Log.w("KayaTriGL", "Could not render artwork: $error")
            if (isAttachedToWindow) listener.failed()
        }
    }
    private val orbit: KayaAppOrbit? = renderer.orbit
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var moved = false

    init {
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        if (scene == KayaSkyScene.WELCOME) {
            isFocusable = true
            contentDescription = "Meet Kaya"
            setOnClickListener {
                synchronized(motion) {
                    if (motion.opening()) return@setOnClickListener
                    motion.open()
                }
                begin()
            }
        } else {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun setLive(live: Boolean) {
        renderer.live = live
        requestRender()
    }

    fun setVoiceState(state: KayaVoiceState, level: Float) {
        synchronized(motion) {
            motion.voiceState = state
            motion.voiceLevel = level
        }
    }

    fun position(centerY: Float, diameter: Float) {
        synchronized(motion) { motion.layout(centerY, diameter) }
        requestRender()
    }

    override fun getAccessibilityClassName(): CharSequence =
        if (isClickable) android.widget.Button::class.java.name else android.widget.ImageView::class.java.name

    override fun needsFrames(): Boolean = motion.needsFrames()

    override fun tick(ms: Float, animate: Boolean) {
        val landed = motion.landed()
        synchronized(motion) {
            motion.advance(ms, animate)
            orbit?.advance(ms * .001f, animate)
        }
        if (scene != KayaSkyScene.WELCOME) return
        if (!landed && motion.landed() && animate) performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
        if (motion.opening()) listener.progress(motion)
    }

    private fun settle() {
        isClickable = false
        isFocusable = false
        contentDescription = null
    }

    fun rest() {
        pauseFrames()
        synchronized(motion) { motion.rest() }
        settle()
        listener.progress(motion)
        requestRender()
    }

    fun advanceIntro() {
        synchronized(motion) { motion.advanceIntro() }
    }

    private fun begin() {
        settle()
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        listener.progress(motion)
        restart()
    }

    override fun grab(x: Float, y: Float): Boolean {
        if (!interactive) return false
        if (scene == KayaSkyScene.HOME) return false
        startX = x
        startY = y
        moved = false
        var grip = false
        synchronized(motion) {
            val o = orbit
            if (o != null && o.touch(x, y)) return true
            grip = motion.down(x, y)
            if (!motion.holding()) return false
        }
        if (grip) performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
        return true
    }

    override fun drag(x: Float, y: Float) {
        if (kotlin.math.hypot(x - startX, y - startY) > slop) moved = true
        if (!moved && scene != KayaSkyScene.WELCOME) return
        val tick = (motion.torn() * 10).toInt()
        var opened = false
        synchronized(motion) {
            val o = orbit
            if (o != null && o.holding()) {
                o.drag(x, y)
                return
            }
            opened = motion.move(x, y)
        }
        if (opened) {
            begin()
        } else if (tick != (motion.torn() * 10).toInt()) {
            if (Build.VERSION.SDK_INT >= 34) {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
            } else {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    override fun lift(vx: Float, vy: Float, released: Boolean) {
        var orbitHandled = false
        synchronized(motion) {
            val o = orbit
            if (o != null && o.holding()) {
                o.release(if (moved) vx else 0f, if (moved) vy else 0f, !moved && released)
                orbitHandled = true
            } else {
                motion.up(if (moved) vx else 0f, if (moved) vy else 0f)
            }
        }
        if (orbitHandled) return
        if (!moved && released) {
            if (scene == KayaSkyScene.WELCOME) {
                performClick()
            } else if (!performClick()) {
                synchronized(motion) { motion.replay() }
            }
        }
    }
}
