package com.kayai.assistant

import android.content.Context
import android.util.Log
import android.view.ViewConfiguration
import com.kayai.assistant.voice.KayaVoiceState

/**
 * Ported from the fun.inc Joyride SkyView in its SIGN_IN (floating companion)
 * configuration. Copyright 2026 Thomas Dimson and contributors / Fun Limited
 * Liability Company; Joyride is MIT/Apache-2.0 licensed.
 *
 * KayaAi adaptations: a plain tap on the avatar fires the click listener (the
 * app's tap-to-talk / open-voice action) instead of replaying the intro, and
 * [interactive] = false leaves every touch to the parent (character picker).
 */
internal class KayaSkyView(
    context: Context,
    onFailed: () -> Unit,
    private val interactive: Boolean = true
) : KayaKineticView(context) {

    private val motion = KayaTriMotion(resources.displayMetrics.density)
    private val renderer = KayaTriRenderer(motion) { error ->
        post {
            Log.w("KayaTriGL", "Could not render artwork: $error")
            if (isAttachedToWindow) onFailed()
        }
    }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var moved = false

    init {
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setVoiceState(state: KayaVoiceState, level: Float) {
        synchronized(motion) {
            motion.voiceState = state
            motion.voiceLevel = level
        }
    }

    override fun needsFrames(): Boolean = motion.needsFrames()

    override fun tick(ms: Float, animate: Boolean) {
        synchronized(motion) {
            motion.advance(ms, animate)
        }
    }

    override fun grab(x: Float, y: Float): Boolean {
        if (!interactive) return false
        startX = x
        startY = y
        moved = false
        synchronized(motion) {
            motion.down(x, y)
            if (!motion.holding()) return false
        }
        return true
    }

    override fun drag(x: Float, y: Float) {
        if (kotlin.math.hypot(x - startX, y - startY) > slop) moved = true
        if (!moved) return
        synchronized(motion) {
            motion.move(x, y)
        }
    }

    override fun lift(vx: Float, vy: Float, released: Boolean) {
        synchronized(motion) {
            motion.up(if (moved) vx else 0f, if (moved) vy else 0f)
        }
        if (!moved && released) {
            // A tap talks to the app; without a click listener it replays the intro.
            if (!performClick()) {
                synchronized(motion) { motion.replay() }
            }
        }
    }
}
