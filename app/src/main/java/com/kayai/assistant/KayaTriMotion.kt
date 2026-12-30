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
import kotlin.math.sign
import kotlin.math.sin

/**
 * Full port of the fun.inc Joyride UnwrapMotion (MIT/Apache-2.0, Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company): one clock for
 * the pouch and the companion, in pixel positions and radian rotations. The tear
 * belongs to the pouch; lifting a finger leaves a cut and a new place to pick it up.
 * KayaAi addition: [voiceState]/[voiceLevel] add a small speaking squash and a
 * thinking gaze on top of the sampled pose.
 */
internal class KayaTriMotion(private val dp: Float, private val floating: Boolean) {

    @Volatile var voiceState: KayaVoiceState = KayaVoiceState.IDLE
    @Volatile var voiceLevel: Float = 0.12f

    private val hit = Frame()
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var floor = 0f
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
    private var gripCut = 0f
    private var squareAt = 0f
    private var squareYaw = 0f
    private var squarePitch = 0f
    private var squareRoll = 0f
    private var face = 0f
    private var holding = false
    private var tearing = false
    private var square = false
    private var cut = 0f
    private var elapsed = -1f
    private var sweep = 0f
    private var skipped = 0f

    init {
        if (floating) {
            rest()
            yaw = 0f
            pitch = 0f
            roll = 0f
        }
    }

    fun angularSpeed(): Float = spin
    fun age(): Float = idleTime * .001f
    fun replay() { idleTime = 0f }

    fun resize(width: Int, height: Int) {
        cx = width * .5f
        cy = height * .51f
        radius = min(SIZE_UNWRAP * dp * .5f, min(width * .37f, height * .265f))
        floor = height * .88f
    }

    /** Measured by the page, independently of GL surface creation. */
    fun layout(middleY: Float, diameter: Float) {
        introY = middleY
        introRadius = diameter * .5f / .92f
    }

    fun opening(): Boolean = elapsed >= 0
    fun needsFoil(): Boolean = !floating && elapsed < POUR_MS * FOIL_GONE + sweep
    private fun end(): Float = HOLD + sweep
    fun done(): Boolean = elapsed >= end()
    fun needsFrames(): Boolean = floating || !done()
    fun holding(): Boolean = holding
    fun landed(): Boolean = elapsed >= POUR_MS + sweep
    fun torn(): Float = cut
    fun introTime(): Float = elapsed - sweep - INTRO

    fun rest() {
        elapsed = end()
        cut = 1f
    }

    fun advanceIntro() {
        val t = introTime()
        if (t < 0 || t >= BUTTON) return
        val cue = if (t < HI) HI else if (t < DESCRIPTION) DESCRIPTION else BUTTON
        skipped += cue - t
        elapsed = INTRO + sweep + cue
    }

    /** A grip on the seam gives haptic feedback. A grip on the body just holds the rotation. */
    fun down(x: Float, y: Float): Boolean {
        if (radius <= 0) return false
        if (floating) {
            if (introRadius <= 0) return false
            sample(hit)
            if (hypot(x - hit.cursor.x, y - hit.cursor.y) > introRadius + 12f * dp) return false
            grabCursor(x, y)
            return false
        }
        if (opening()) return false
        sample(hit)
        holding = true
        spin = 0f
        tiltSpeed = 0f
        gripX = x
        gripY = y
        gripCut = cut
        tearing = hypot(hit.dotX - x, hit.dotY - y) <= SIZE_TEAR_TARGET * dp * .5f
        if (tearing && !square) align()
        return tearing
    }

    private fun grabCursor(x: Float, y: Float) {
        yaw %= 2f * PI.toFloat()
        holding = true
        spin = 0f
        tiltSpeed = 0f
        gripX = x
        gripY = y
    }

    private fun align() {
        square = true
        squareAt = clock
        squareYaw = yaw
        squarePitch = pitch
        squareRoll = roll
        face = round(yaw / PI.toFloat()) * PI.toFloat()
    }

    /** Only crossing the far seam starts the reveal. */
    fun move(x: Float, y: Float): Boolean {
        if (!holding) return false
        if (tearing) {
            val travel = max(dp * 12f, cx + END * radius - gripX)
            if (cut == 0f && x - gripX < dp * 5f) return false
            val drag = clamp01((x - gripX) / travel)
            cut = max(cut, mix(gripCut, 1f, drag))
            if (cut >= .965f) {
                open()
                return true
            }
        } else if (floating || cut == 0f) {
            square = false
            val size = if (floating) introRadius else radius
            yaw += (x - gripX) * TURN / size
            pitch = max(-MAX_TILT, min(MAX_TILT, pitch + (y - gripY) * TILT / size))
            gripX = x
            gripY = y
        }
        return false
    }

    /** VelocityTracker supplies the finger's release velocity in pixels per second. */
    fun up(vx: Float, vy: Float) {
        if (holding && !tearing && !square && (floating || cut == 0f)) {
            val size = if (floating) introRadius else radius
            val limit = if (floating) 20f else 17f
            spin = max(-limit, min(limit, vx * TURN / size))
            tiltSpeed = max(-7f, min(7f, vy * TILT / size))
            if (floating) {
                val turn = 2f * PI.toFloat()
                face = round((yaw + spin * .5f) / turn) * turn
            } else if (abs(spin) > .4f) {
                direction = sign(spin)
            }
        }
        holding = false
        tearing = false
    }

    /** Keyboard and accessibility activation sweep the remaining seam automatically. */
    fun open() {
        if (opening()) return
        if (!square) align()
        up(0f, 0f)
        gripCut = cut
        sweep = (1f - cut) * 350f
        elapsed = 0f
    }

    fun advance(ms: Float, animate: Boolean) {
        if (floating) {
            advanceIdle(ms, animate)
            return
        }
        if (done()) return
        if (animate) clock += ms
        if (opening()) {
            elapsed = if (animate) min(end(), elapsed + ms) else end()
            cut = mix(gripCut, 1f, ease(0f, 90f + sweep, elapsed))
        }
        if (square) {
            val s = if (animate) ease(0f, SQUARE_MS, clock - squareAt) else 1f
            yaw = mix(squareYaw, face, s)
            pitch = squarePitch * (1f - s)
            roll = squareRoll * (1f - s)
            if (!holding && !opening() && cut == 0f && clock - squareAt > 2200f) square = false
        } else if (!holding && animate) {
            val dt = ms * .001f
            val t = clock * .001f
            // Integrate the slowing spin over the whole frame.
            val target = direction * (.16f + .52f * sq(sin(yaw)))
            val drag = 1.65f
            val lost = (spin - target) * (1f - exp(-drag * dt))
            yaw = (yaw + target * dt + lost / drag) % (2f * PI.toFloat())
            spin -= lost
            level(.12f * cos(t * 1.1f), dt)
            roll = mix(roll, -.043f * cos(t * .81f), min(1f, 3f * dt))
        }
    }

    private fun advanceIdle(ms: Float, animate: Boolean) {
        if (!animate) {
            clock = 0f; spin = 0f; tiltSpeed = 0f; idleTime = 2000f
            if (!holding) {
                yaw = 0f; pitch = 0f; face = 0f
            }
            return
        }
        idleTime += ms // He still breathes and blinks while held.
        if (holding) return
        clock += ms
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
        if (abs(pitch) > MAX_TILT) {
            pitch = if (pitch > 0) MAX_TILT else -MAX_TILT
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
        val bag = ObjectPose()
        val cursor = ObjectPose()
        var focal = 0f
        var floor = 0f
        var dotX = 0f; var dotY = 0f; var dotRadius = 0f
        var pulse = 0f
        var cut = 0f
        var tip = 0f; var side = 0f; var strip = 0f; var mouth = 0f
        var light = 0f
        var glow = 0f
        var contact = 0f
        var squash = 0f; var taper = 0f; var bend = 0f
        var eyes = 0f; var rightEye = 0f
        var lookX = 0f; var lookY = 0f
    }

    fun sample(f: Frame) {
        f.focal = max(1f, 7f * radius)
        if (floating) {
            f.bag.radius = 0f
            f.dotRadius = 0f
            f.light = 1f
            f.floor = introY + introRadius
            idle(f)
            applyVoiceTweaks(f)
            return
        }
        val time = max(0f, elapsed - sweep)
        val pour = time / POUR_MS
        val turn = ease(.16f, .60f, pour)
        val lift = ease(.10f, .52f, pour)
        val away = ease(.68f, FOIL_GONE, pour)
        val bob = .026f * sin(clock * .002f) * (if (square) 1f - ease(0f, SQUARE_MS, clock - squareAt) else 1f)
        val tug = pulse(pour, .505f, .642f, .765f)
        val height = mix(cy, radius * 1.12f, lift) + (bob + .11f * tug) * radius
        val lean = .19f * turn + .58f * away - .16f * sin(PI.toFloat() * turn) - .07f * tug
        val tilt = 2.93f * turn + .12f * sin(2f * PI.toFloat() * turn)
        f.floor = floor
        f.glow = 1f - ease(.42f, .74f, (time - FLIGHT) / FLY_MS)
        f.cut = cut
        f.side = if (cos(if (square) face else yaw) < 0) -1f else 1f
        f.strip = ease(.065f, .39f, pour)
        f.mouth = ease(.04f, .47f, pour) + .09f * tug
        f.bag.place(
            cx - radius * (.15f * turn + .85f * away),
            height - radius * 2.8f * away,
            radius * (1f - .17f * lift),
            yaw + .28f * sin(PI.toFloat() * turn),
            pitch + tilt,
            roll + lean
        )
        val r = f.bag.rotation
        val grip = mix(START, END, cut)
        f.tip = mix(-1f, grip + .055f, ease(0f, .10f, cut)) + .15f * ease(.96f, 1f, cut)
        val u = grip * f.side * ease(0f, .18f, abs(cos(yaw)))
        val x = filmX(u, SEAM)
        val yGrip = filmY(u, SEAM)
        val z = filmZ(u, SEAM, f.side)
        val k = radius / (1f - radius * (r[2] * x + r[5] * yGrip + r[8] * z) / f.focal)
        f.dotX = f.bag.x + k * (r[0] * x + r[3] * yGrip + r[6] * z)
        f.dotY = f.bag.y - k * (r[1] * x + r[4] * yGrip + r[7] * z)
        f.dotRadius = if (opening()) 0f else dp * SIZE_TEAR_DOT * .5f
        f.pulse = (clock % 1420f) / 1420f
        if (away >= 1f) f.bag.radius = 0f
        f.cursor.radius = 0f
        f.contact = 0f
        if (pour < .12f) return

        val free = ease(.62f, .835f, pour)
        val size = radius * mix(.246f, .50f, free)
        f.light = .48f + .52f * free
        if (pour < 1f) {
            fall(f, pour, height, turn, free, size)
        } else if (time < FLIGHT) {
            recover(f, (time - POUR_MS) / STAND_MS, size)
        } else if (time < INTRO) {
            fly(f, (time - FLIGHT) / FLY_MS, size)
        } else {
            introduce(f, introTime())
        }
        applyVoiceTweaks(f)
        val e = f.cursor
        val ground = floor - e.radius * triSupport(e.rotation, f.squash, f.taper)
        e.y = min(ground, e.y)
        f.contact = contact(ground - e.y, e.radius)
    }

    private fun applyVoiceTweaks(f: Frame) {
        when (voiceState) {
            KayaVoiceState.SPEAKING -> f.squash += .05f * voiceLevel.coerceIn(0f, 1f) * abs(sin(clock * .009f))
            KayaVoiceState.THINKING -> f.lookY -= .02f
            else -> Unit
        }
    }

    private fun fall(f: Frame, pour: Float, height: Float, turn: Float, free: Float, size: Float) {
        val t = clamp01((pour - .43f) / .57f)
        val travel = .78f * sq(clamp01(t / .44f))
        val r = f.bag.rotation
        val inside = radius * (-.15f * turn + .83f * r[3] * travel)
        val x = mix(inside, size * (LAND_X + .84f * (1f - t)), free)
        val lip = pulse(pour, .55f, .695f, .78f)
        val falling = ease(.82f, 1f, pour)
        f.squash = 1f + .22f * lip - .105f * pulse(pour, .70f, .78f, .86f) + .23f * falling
        f.taper = .14f * lip + .055f * falling
        f.bend = .055f * falling
        f.eyes = 1f + .19f * free - 1.08f * ease(.93f, .995f, pour)
        f.rightEye = f.eyes
        f.lookX = 0f
        f.lookY = 0f
        val y = mix(height, floor - 1.17f * size, sq(t))
        f.cursor.place(
            cx + x, y, size,
            mix(-2.72f, LAND_YAW, ease(.30f, .90f, pour)),
            LAND_PITCH + .17f * lip,
            mix(-2.5f, LAND_ROLL, t)
        )
        f.cursor.z = radius * (.83f * r[5] * travel - .045f) * (1f - free)
    }

    private fun recover(f: Frame, t: Float, size: Float) {
        val hit = impact(t, 0f, .053f, .128f)
        val bounce = pulse(t, .118f, .227f, .34f)
        val second = impact(t, .34f, .38f, .454f)
        val wind = pulse(t, .487f, .56f, .645f)
        val hop = pulse(t, .621f, .698f, .775f)
        val stand = ease(.57f, .782f, t)
        val catchFeet = impact(t, .775f, .813f, .892f)
        val settle = pulse(t, .82f, .887f, .99f)

        val rebound = 1.82f - 63f * sq(t - .225f)
        val getUp = 1.38f - 63f * sq(t - .694f)
        val y = floor - size * max(0f, max(rebound, getUp))
        val coast = 1f - sq(1f - clamp01(t / .45f))
        val x = size * ((LAND_X - .45f * coast) * (1f - stand) - .10f * wind +
            .09f * pulse(t, .67f, .83f, 1f))
        val lean = (LAND_ROLL + .46f * coast) * (1f - stand) - .12f * bounce + .19f * wind -
            .25f * pulse(t, .66f, .79f, .90f) + HEAD_TILT * ease(.79f, .93f, t)
        val yawL = LAND_YAW * (1f - ease(.405f, .737f, t)) + .14f * hop
        val pitchL = LAND_PITCH * (1f - ease(.473f, .675f, t)) + .22f * hit + .17f * wind -
            .14f * hop + .18f * catchFeet - .055f * settle
        f.cursor.place(cx + x, y, size, yawL, pitchL, lean)

        f.squash = 1f + .23f * sq(1f - clamp01(t / .053f)) - .44f * hit +
            .185f * pulse(t, .066f, .133f, .22f) - .04f * bounce +
            .105f * pulse(t, .237f, .34f, .38f) - .24f * second +
            .065f * pulse(t, .388f, .447f, .516f) - .20f * wind +
            .20f * pulse(t, .57f, .645f, .745f) - .165f * catchFeet + .071f * settle
        f.taper = .055f * (1f - ease(0f, .04f, t)) - .16f * pulse(t, 0f, .07f, .134f) +
            .13f * pulse(t, .076f, .151f, .24f) - .08f * (second + wind) +
            .115f * pulse(t, .607f, .676f, .78f) - .07f * catchFeet + .032f * settle
        f.bend = .055f * (1f - ease(0f, .055f, t)) - .15f * pulse(t, 0f, .084f, .185f) +
            .08f * bounce - .12f * wind + .16f * hop - .08f * catchFeet

        val wide = .16f * pulse(t, .642f, .866f, 1f)
        f.eyes = .11f + .89f * ease(.162f, .28f, t) + wide
        f.rightEye = .11f + .89f * ease(.27f, .363f, t) + wide
        f.lookX = .048f * pulse(t, .40f, .554f, .72f)
        f.lookY = 0f
    }

    private fun fly(f: Frame, t: Float, size: Float) {
        val blink = ease(.012f, .047f, t) - ease(.081f, .13f, t)
        val up = pulse(t, .147f, .244f, .61f)
        val coil = pulse(t, .226f, .355f, .434f)
        val push = pulse(t, .363f, .444f, .607f)
        val bank = pulse(t, .382f, .543f, .824f)
        val brake = pulse(t, .705f, .82f, .896f)
        val bob = pulse(t, .823f, .902f, 1f)
        f.eyes = 1f - .90f * (blink + coil)
        f.rightEye = f.eyes
        f.lookX = .042f * up
        f.lookY = .071f * pulse(t, .122f, .172f, .524f)
        f.squash = 1f + .06f * up - .40f * coil + .36f * push - .152f * brake + .064f * bob
        f.taper = -.12f * coil + .145f * pulse(t, .39f, .473f, .613f) - .07f * brake
        f.bend = -.09f * coil + .26f * push - .11f * bank - .052f * brake
        val pitchF = -.31f * up + .34f * coil - .16f * bank + .14f * brake
        val yawF = .12f * up + .23f * push - .24f * bank
        val leanF = HEAD_TILT * (1f - ease(0f, .2f, t)) - .105f * up + .17f * coil -
            .28f * push + .265f * bank - .13f * bob

        val u = clamp01((t - .43f) / .39f)
        val launch = 1f - sq(1f - u) * (1f + .68f * u)
        val y = if (u == 0f) floor else mix(floor - size, introY, launch) + introRadius * (.095f * bob - .092f * brake)
        val x = radius * (.33f * bank - .077f * coil) - .11f * introRadius * brake
        f.cursor.place(cx + x, y, mix(size, introRadius, ease(.425f, .817f, t)), yawF, pitchF, leanF)
    }

    /** A little nod on "Hi", a breath and blink between thoughts, then a glance at Next. */
    private fun introduce(f: Frame, ms: Float) {
        val t = ms - skipped
        val moving = 1f - ease(BUTTON, READ, ms)
        val nod = pulse(t, HI - 180f, HI + 120f, HI + 470f) * moving
        val lift = pulse(t, HI + 155f, HI + 595f, HI + 1500f) * moving
        val breathe = sin(t * .00215f) * ease(0f, 1400f, t) * moving
        val blink = (pulse(t, 2820f, 2880f, 3010f) + pulse(t, 7080f, 7150f, 7280f)) * moving
        val glance = pulse(ms, BUTTON, BUTTON + 175f, READ)
        val y = .055f * nod - .056f * lift + .032f * breathe - .025f * glance
        f.cursor.place(
            cx, introY + introRadius * y, introRadius,
            .07f * lift - .05f * breathe,
            .15f * nod - .06f * lift + .098f * glance,
            -.115f * lift + .06f * breathe
        )
        f.squash = 1f - .061f * nod + .034f * lift - .019f * breathe
        f.taper = -.035f * nod + .016f * lift
        f.bend = .028f * lift
        f.eyes = 1f - .91f * blink + .095f * lift
        f.rightEye = f.eyes
        f.lookX = 0f
        f.lookY = -.05f * glance
    }

    /** Small, out-of-phase movements keep the face alive between throws. The eyes lead the head. */
    private fun idle(f: Frame) {
        val t = clock * .001f
        val breath = sin(idleTime * .00236f)
        val sway = sin(t * 1.58f)
        val turn = sin(t * 1.19f)
        val glance = pulse(t % 8f, 1.6f, 1.84f, 2.55f) - pulse(t % 8f, 5.1f, 5.32f, 6.15f)
        val beat = idleTime % 12300f
        val blink = pulse(beat, 1020f, 1090f, 1220f) + pulse(beat, 4640f, 4705f, 4840f) +
            pulse(beat, 8760f, 8830f, 8960f) + pulse(beat, 9060f, 9120f, 9230f)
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
        const val SEAM = .79f
        const val START = -.88f
        const val END = .93f
        const val SIZE_UNWRAP = 288f
        const val SIZE_TEAR_DOT = 20f
        const val SIZE_TEAR_TARGET = 56f
        const val SQUARE_MS = 210f
        const val POUR_MS = 1310f
        const val STAND_MS = 1400f
        const val FLY_MS = 1460f
        const val REVEAL_MS = 420f
        const val INTRO_PAUSE_MS = 360f
        const val GREETING_HOLD_MS = 3000f
        const val DESCRIPTION_HOLD_MS = 3500f
        const val FLIGHT = POUR_MS + STAND_MS
        const val INTRO = FLIGHT + FLY_MS
        const val HI = INTRO_PAUSE_MS
        const val DESCRIPTION = HI + REVEAL_MS + GREETING_HOLD_MS
        const val BUTTON = DESCRIPTION + REVEAL_MS + DESCRIPTION_HOLD_MS
        const val READ = BUTTON + REVEAL_MS
        private const val HOLD = INTRO + READ
        private const val FOIL_GONE = 1.14f
        private const val TURN = 1.9f
        private const val TILT = 1.5f
        private const val MAX_TILT = 1.14f
        private const val LAND_X = -.28f
        private const val LAND_ROLL = 1.03f
        private const val LAND_YAW = -.38f
        private const val LAND_PITCH = .26f
        private const val HEAD_TILT = .115f

        private fun contact(gap: Float, size: Float): Float = 1f / (1f + 2.8f * gap / max(1f, size))
        fun clamp01(x: Float): Float = max(0f, min(1f, x))
        fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t
        fun sq(v: Float): Float = v * v
        fun ease(a: Float, b: Float, v: Float): Float = triEase(a, b, v)
        fun pulse(t: Float, start: Float, peak: Float, end: Float): Float =
            triEase(start, peak, t) - triEase(peak, end, t)
        fun impact(t: Float, start: Float, peak: Float, end: Float): Float {
            val u = clamp01((t - start) / (peak - start))
            return u * (2f - u) - triEase(peak, end, t)
        }
    }
}
