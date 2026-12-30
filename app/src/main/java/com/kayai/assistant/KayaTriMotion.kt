package com.kayai.assistant

import com.kayai.assistant.voice.KayaVoiceState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/**
 * Motion port from the fun.inc Joyride UnwrapMotion floating mode (the SIGN_IN /
 * HOME companion path): idle breath/blink/gaze, drag-to-spin with a spring back
 * to the front face, and the damped tilt spring. Copyright 2026 Thomas Dimson
 * and contributors / Fun Limited Liability Company; Joyride is MIT/Apache-2.0.
 * The pouch tear/fall/recover/fly phases are not used by KayaAi's avatar, so
 * they are omitted; Kaya voice-state squash/gaze tweaks sit on top of idle().
 */
internal class KayaTriMotion(private val dp: Float) {

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var introY = 0f
    private var introRadius = 0f
    private var clock = 0f
    private var idleTime = 0f
    private var yaw = -.38f
    private var pitch = .09f
    private var roll = -.048f
    private var spin = 0f
    private var tiltSpeed = 0f
    private var direction = 1f
    private var gripX = 0f
    private var gripY = 0f
    private var face = 0f
    private var holding = false
    private val hit = Frame()

    /** KayaAi voice state, written by the renderer each frame. */
    @Volatile var voiceState: KayaVoiceState = KayaVoiceState.IDLE
    @Volatile var voiceLevel: Float = 0.12f

    init {
        yaw = 0f
        pitch = 0f
    }

    fun angularSpeed(): Float = spin
    fun age(): Float = idleTime * .001f
    fun replay() { idleTime = 0f }
    fun needsFrames(): Boolean = true

    fun resize(width: Int, height: Int) {
        cx = width * .5f
        cy = height * .51f
        radius = min(288f * dp * .5f, min(width * .37f, height * .265f))
        introY = height * .5f
    }

    fun layout(middleY: Float, diameter: Float) {
        introY = middleY
        introRadius = diameter * .5f / .92f
    }

    fun down(x: Float, y: Float): Boolean {
        if (introRadius <= 0) return false
        sample(hit)
        if (hypot(x - hit.cursor.x, y - hit.cursor.y) > introRadius + 12f * dp) return false
        grabCursor(x, y)
        return false
    }

    private fun grabCursor(x: Float, y: Float) {
        yaw %= 2f * PI.toFloat()
        holding = true
        spin = 0f
        tiltSpeed = 0f
        gripX = x
        gripY = y
    }

    fun move(x: Float, y: Float): Boolean {
        if (!holding) return false
        val size = introRadius
        yaw += (x - gripX) * 1.9f / size
        pitch = max(-1.14f, min(1.14f, pitch + (y - gripY) * 1.5f / size))
        gripX = x
        gripY = y
        return false
    }

    fun up(vx: Float, vy: Float) {
        if (holding) {
            val size = introRadius
            spin = max(-20f, min(20f, vx * 1.9f / size))
            tiltSpeed = max(-7f, min(7f, vy * 1.5f / size))
            val turn = 2f * PI.toFloat()
            face = round((yaw + spin * .5f) / turn) * turn
        }
        holding = false
    }

    fun holding(): Boolean = holding

    fun advance(ms: Float, animate: Boolean) {
        if (!animate) {
            clock = 0f; spin = 0f; tiltSpeed = 0f; idleTime = 2000f
            if (!holding) yaw = 0f; pitch = 0f; face = 0f
            return
        }
        idleTime += ms // He still breathes and blinks while held.
        if (holding) return
        clock += ms
        // Carry the release velocity into the turn (damped spring to the front face).
        val dt = ms * .001f
        val rate = 3.6f
        val offset = yaw - face
        val drift = (spin + rate * offset) * dt
        val decay = exp(-rate * dt)
        yaw = face + (offset + drift) * decay
        spin = (spin - rate * drift) * decay
        level(0f, dt)
    }

    /** Tilt has stops. A critically damped spring carries a diagonal flick back to upright. */
    private fun level(rest: Float, dt: Float) {
        val offset = pitch - rest
        val drift = (tiltSpeed + 5f * offset) * dt
        val decay = exp(-5f * dt)
        pitch = rest + (offset + drift) * decay
        tiltSpeed = (tiltSpeed - 5f * drift) * decay
        if (abs(pitch) > 1.14f) {
            pitch = if (pitch > 0) 1.14f else -1.14f
            tiltSpeed = 0f
        }
    }

    class ObjectPose {
        val rotation = FloatArray(9)
        var x = 0f; var y = 0f; var z = 0f; var radius = 0f
        var yaw = 0f; var pitch = 0f; var roll = 0f

        fun place(centerX: Float, centerY: Float, size: Float, turn: Float, tilt: Float, lean: Float) {
            x = centerX; y = centerY; z = 0f; radius = size
            yaw = turn; pitch = tilt; roll = lean
            // Rz Rx Ry, columns in GL order.
            val a = cos(turn); val b = sin(turn)
            val c = cos(tilt); val d = sin(tilt)
            val e = cos(lean); val f = sin(lean)
            rotation[0] = e * a - f * d * b
            rotation[1] = f * a + e * d * b
            rotation[2] = -c * b
            rotation[3] = -f * c
            rotation[4] = e * c
            rotation[5] = d
            rotation[6] = e * b + f * d * a
            rotation[7] = f * b - e * d * a
            rotation[8] = c * a
        }
    }

    class Frame {
        val cursor = ObjectPose()
        var focal = 0f
        var floor = 0f
        var light = 0f
        var glow = 0f
        var contact = 0f
        var squash = 0f
        var taper = 0f
        var bend = 0f
        var eyes = 0f
        var rightEye = 0f
        var lookX = 0f
        var lookY = 0f
    }

    fun sample(f: Frame) {
        f.focal = max(1f, 7f * radius)
        f.light = 1f
        f.floor = introY + introRadius
        idle(f)
        // KayaAi additions on top of the idle formulas.
        when (voiceState) {
            KayaVoiceState.SPEAKING -> f.squash += .05f * voiceLevel.coerceIn(0f, 1f) * kotlin.math.abs(sin(clock * .009f))
            KayaVoiceState.THINKING -> f.lookY -= .02f
            else -> Unit
        }
    }

    /** Small, out-of-phase movements keep the face alive between throws. The eyes lead the head. */
    private fun idle(f: Frame) {
        val t = clock * .001f
        val breath = sin(idleTime * .00236f)
        val sway = sin(t * 1.58f)
        val turn = sin(t * 1.19f)
        val glance = triPulse(t % 8f, 1.6f, 1.84f, 2.55f) - triPulse(t % 8f, 5.1f, 5.32f, 6.15f)
        val beat = idleTime % 12300f
        val blink = triPulse(beat, 1020f, 1090f, 1220f) + triPulse(beat, 4640f, 4705f, 4840f) +
            triPulse(beat, 8760f, 8830f, 8960f) + triPulse(beat, 9060f, 9120f, 9230f)
        f.cursor.place(
            cx + .022f * sway * introRadius,
            introY - .059f * breath * introRadius,
            introRadius,
            yaw + .15f * turn,
            pitch - .066f * sway,
            .095f * sin(t * 1.88f)
        )
        f.squash = 1f + .021f * breath
        f.taper = .012f * breath
        f.bend = .014f * sway
        f.eyes = 1f - .92f * blink
        f.rightEye = 1f - .92f * blink
        f.lookX = .034f * glance - .025f * turn
        f.lookY = -.021f * sway
        f.glow = 0f
        f.contact = 0f
    }

    companion object {
        fun clamp01(x: Float): Float = max(0f, min(1f, x))
        fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t
        fun sq(v: Float): Float = v * v
        fun pulse(t: Float, start: Float, peak: Float, end: Float): Float =
            triEase(start, peak, t) - triEase(peak, end, t)
    }
}

internal fun triPulse(t: Float, start: Float, peak: Float, end: Float): Float =
    KayaTriMotion.pulse(t, start, peak, end)
