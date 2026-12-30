package com.kayai.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.view.MotionEvent
import android.view.VelocityTracker

/**
 * Ported from the fun.inc Joyride KineticView (MIT/Apache-2.0, Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company):
 * one display clock and one finger, for the pouch and companion.
 */
internal abstract class KayaKineticView(context: Context) : GLSurfaceView(context) {

    private val frame = Runnable { advance() }
    private var velocity: VelocityTracker? = null
    private var pointer = -1
    private var lastFrame = 0L
    private var visible = false

    init {
        setEGLContextClientVersion(3)
    }

    open fun needsFrames(): Boolean = true
    abstract fun tick(ms: Float, animate: Boolean)
    abstract fun grab(x: Float, y: Float): Boolean
    abstract fun drag(x: Float, y: Float)
    abstract fun lift(vx: Float, vy: Float, released: Boolean)

    override fun onVisibilityAggregated(shown: Boolean) {
        super.onVisibilityAggregated(shown)
        visible = shown
        pauseFrames()
        if (shown && needsFrames()) postOnAnimation(frame)
    }

    override fun onDetachedFromWindow() {
        visible = false
        pauseFrames()
        super.onDetachedFromWindow()
    }

    fun pauseFrames() {
        removeCallbacks(frame)
        lastFrame = 0
        release(false)
    }

    fun restart() {
        pauseFrames()
        if (visible) postOnAnimation(frame)
    }

    private fun advance() {
        if (!visible || !needsFrames()) return
        val now = SystemClock.uptimeMillis()
        val animate = ValueAnimator.areAnimatorsEnabled()
        val ms = if (lastFrame == 0L) 0f else minOf(64f, (now - lastFrame).toFloat())
        lastFrame = now
        tick(ms, animate)
        requestRender()
        if (visible && needsFrames() && animate) postOnAnimation(frame)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            release(false)
            if (!grab(event.x, event.y)) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            pointer = event.getPointerId(0)
            velocity = VelocityTracker.obtain()
            velocity?.addMovement(event)
        } else {
            val tracker = velocity ?: return false
            tracker.addMovement(event)
            val i = event.findPointerIndex(pointer)
            if (action == MotionEvent.ACTION_CANCEL || i < 0 ||
                (action == MotionEvent.ACTION_POINTER_UP && i == event.actionIndex)
            ) {
                release(false)
            } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                drag(event.getX(i), event.getY(i))
                if (action == MotionEvent.ACTION_UP) release(true)
            }
        }
        if (!ValueAnimator.areAnimatorsEnabled()) advance()
        return true
    }

    private fun release(toss: Boolean) {
        val tracker = velocity ?: return
        var vx = 0f
        var vy = 0f
        if (toss && ValueAnimator.areAnimatorsEnabled()) {
            tracker.computeCurrentVelocity(1000)
            vx = tracker.getXVelocity(pointer)
            vy = tracker.getYVelocity(pointer)
        }
        tracker.recycle()
        velocity = null
        pointer = -1
        lift(vx, vy, toss)
        parent?.requestDisallowInterceptTouchEvent(false)
    }
}
