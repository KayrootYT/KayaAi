package com.kayai.assistant

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sign

/**
 * Ported from the fun.inc Joyride AppOrbit (MIT/Apache-2.0, Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company): one orbit
 * for the whole ring; hit testing only selects which tile to flip on a tap.
 */
internal class KayaAppOrbit {
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var animated = false
    private val tiles = Array(COUNT) { Tile() }
    private var time = 0f
    private var phase = 0f
    private var speed = 0f
    private var tilt = 0f
    private var tiltSpeed = 0f
    private var direction = -1f
    private var bank = 0f
    private var onRing = false
    private var pressed = -1
    private var tangentX = 0f
    private var tangentY = 0f

    fun resize(w: Int, h: Int) {
        cx = w * .5f
        cy = h * .5f
        radius = min(w, h) * .186f
    }

    fun holding(): Boolean = onRing

    fun touch(px: Float, py: Float): Boolean {
        if (radius <= 0) return false
        val x = (px - cx) / radius
        val y = (cy - py) / radius
        lastX = x
        lastY = y
        val distance = hypot(x.toDouble(), y.toDouble()).toFloat()
        var front = -10f
        pressed = -1
        for (i in tiles.indices) {
            val t = tiles[i]
            if (t.size < .2f || hypot(t.shownX - x, t.shownY - y) > t.size * 1.18f || t.z <= front) continue
            if (t.z < 0 && distance < .91f) continue
            front = t.z
            pressed = i
        }
        onRing = pressed >= 0 || (distance >= 1f && distance <= 2.37f)
        if (onRing) {
            val r = max(.4f, distance)
            tangentX = -y / r
            tangentY = x / r
        }
        return onRing
    }

    fun drag(px: Float, py: Float) {
        speed = 0f
        tiltSpeed = 0f
        val fromX = lastX
        val fromY = lastY
        val x = (px - cx) / radius
        val y = (cy - py) / radius
        lastX = x
        lastY = y
        val angle = atan2(fromX * y - fromY * x, fromX * x + fromY * y)
        val r = hypot(x.toDouble(), y.toDouble()).toFloat()
        val previous = hypot(fromX.toDouble(), fromY.toDouble()).toFloat()
        // Near the centre the polar angle is unstable; let a straight swipe continue through it.
        val around = triEase(.3f, .85f, min(r, previous))
        turn(around * angle + (1f - around) * (x - fromX) * .62f, (r - previous) * .55f)
        if (r > .6f) {
            tangentX = -y / r
            tangentY = x / r
        }
    }

    private fun turn(angle: Float, lean: Float) {
        phase += clamp(angle, -.66f, .66f)
        tilt = clamp(tilt + lean, -.95f, .95f)
    }

    private fun toss(vx: Float, vy: Float) {
        speed = clamp(vx * .62f, -7.4f, 7.4f)
        if (abs(speed) > .35f) direction = sign(speed)
        tiltSpeed = clamp(vy * .84f, -4f, 4f)
    }

    fun release(pixelsX: Float, pixelsY: Float, tap: Boolean) {
        val vx = pixelsX / radius
        val vy = -pixelsY / radius
        if (tap && pressed >= 0) {
            tiles[pressed].spin += TAU
        } else if (!tap && hypot(vx.toDouble(), vy.toDouble()) > .1) {
            var along = tangentX * vx + tangentY * vy
            if (abs(along) < .25f * hypot(vx.toDouble(), vy.toDouble())) {
                along = if (abs(vx) > abs(vy)) vx else vy
            }
            toss(along, tangentY * vx - tangentX * vy)
        }
        onRing = false
    }

    fun advance(dt: Float, animate: Boolean) {
        animated = animate
        if (!animate) {
            speed = 0f; tilt = 0f; tiltSpeed = 0f; time = 0f; phase = 0f; bank = 0f
        } else {
            time += dt
            val drag = exp(-1.44f * dt)
            phase = (phase + direction * .29f * dt + speed * (1f - drag) / 1.44f) % TAU
            speed *= drag
            bank += (.3f * speed - bank) * (1f - exp(-12f * dt))
            tiltSpeed -= (9f * tilt + 4f * tiltSpeed) * dt
            tilt = clamp(tilt + tiltSpeed * dt, -.95f, .95f)
        }
        val angle = .29f + .12f * sin(.53f * time) + .56f * tilt
        val incline = .55f + .12f * cos(.76f * time) + .49f * tilt
        val cosA = cos(angle)
        val sinA = sin(angle)
        for (i in tiles.indices) {
            val t = tiles[i]
            val a = phase + TAU * (.29f - i.toFloat() / COUNT)
            val stretch = 1.85f + .07f * sin(i + time)
            val x = stretch * cos(a)
            var y = stretch * sin(a)
            t.z = -y * sin(incline)
            y *= cos(incline)
            t.x = x * cosA - y * sinA
            t.y = x * sinA + y * cosA
            t.spin = if (animate) t.spin * exp(-4.8f * dt) else 0f
        }
    }

    fun sample(out: Array<KayaTriMotion.ObjectPose>) {
        val entrance = if (animated) time / 1.04f else 2f
        for (i in tiles.indices) {
            val t = tiles[i]
            val u = entrance - .044f * i
            val fly = triEase(.12f, .63f, u) + .065f * (triEase(.53f, .7f, u) - triEase(.7f, .92f, u))
            var turn = sin(time * .77f + i * 5f) * .38f + bank
            val beat = (time * .48f + .8f + i * .125f) % 2f
            if (time > 0) turn += .5f * TAU * (triEase(.86f, 1.14f, beat) + triEase(1.72f, 2f, beat))
            t.size = (.428f + .041f * t.z) * fly
            t.shownX = t.x * fly
            t.shownY = t.y * fly
            out[i].place(
                cx + radius * t.shownX,
                cy - radius * t.shownY,
                radius * t.size,
                turn + t.spin + (1f - fly) * 2f,
                .24f * sin(i * 3.2f + time),
                .225f * cos(1.6f * i + time * .9f) - .10f * t.x
            )
            out[i].z = radius * (t.z * fly - (1f - fly) * 1.2f)
        }
    }

    private class Tile {
        var x = 0f; var y = 0f; var z = 0f; var size = 0f
        var spin = 0f; var shownX = 0f; var shownY = 0f
    }

    companion object {
        const val COUNT = 8
        private const val TAU = (2f * PI.toFloat())
        private fun clamp(value: Float, low: Float, high: Float) = max(low, min(high, value))
    }
}
