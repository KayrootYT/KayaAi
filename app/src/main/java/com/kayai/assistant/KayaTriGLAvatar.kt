package com.kayai.assistant

import android.graphics.PixelFormat
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kayai.assistant.voice.KayaVoiceState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Real 3D triangular Kaya avatar rendered with OpenGL ES 3.0, using the same code
 * approach as the fun.inc Joyride "Unwrap" artwork: procedural cursor/knot meshes
 * (KayaTriMesh.kt), their vertex/fragment shaders (KayaTriShaders.kt), this
 * renderer, and the spin/idle motion formulas from UnwrapMotion. Copyright 2026
 * Thomas Dimson and contributors / Fun Limited Liability Company; Joyride is
 * MIT/Apache-2.0 licensed. KayaAi additions: voice-state squash/gaze tweaks on
 * top of the idle formulas, transparent clear colour, Canvas fallback on GL error.
 */
@Composable
internal fun KayaTriAvatar(
    modifier: Modifier = Modifier,
    state: KayaVoiceState = KayaVoiceState.IDLE,
    level: Float = 0.12f,
    accent: Color = Color(0xFF6FE7FF),
) {
    var failed by remember { mutableStateOf(false) }
    val motionState = remember { KayaTriMotionState() }
    SideEffect {
        motionState.state = state
        motionState.level = level
    }
    if (failed) {
        KayaTriCanvasAvatar(modifier = modifier, state = state, level = level, accent = accent)
        return
    }
    var glView by remember { mutableStateOf<GLSurfaceView?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, glView) {
        val view = glView
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view?.onPause()
        }
    }
    AndroidView(
        factory = { ctx ->
            GLSurfaceView(ctx).apply {
                setEGLContextClientVersion(3)
                setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                holder.setFormat(PixelFormat.TRANSLUCENT)
                setRenderer(TriRenderer(motionState) { failed = true })
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                glView = this
            }
        },
        modifier = modifier.background(Color.Transparent)
    )
}

/** Voice state shared with the GL thread; written from composition, read per frame. */
private class KayaTriMotionState {
    @Volatile var state: KayaVoiceState = KayaVoiceState.IDLE
    @Volatile var level: Float = 0.12f
}

private fun triSq(v: Float) = v * v

private fun triPulse(t: Float, start: Float, peak: Float, end: Float): Float =
    triEase(start, peak, t) - triEase(peak, end, t)

/**
 * Motion port: the free-spin integration and damped tilt spring from
 * UnwrapMotion.advance()/level(), plus the idle() breath/blink/gaze formulas.
 */
private class TriMotion {
    var yaw = -.38f
    var pitch = .09f
    var roll = -.048f
    private var spin = 0f
    private var tiltSpeed = 0f
    private var direction = 1f
    var clockMs = 0f
    var idleMs = 0f

    val angularSpeed: Float get() = spin
    val age: Float get() = idleMs * .001f

    fun advance(ms: Float) {
        idleMs += ms
        clockMs += ms
        val dt = ms * .001f
        val t = clockMs * .001f
        // Integrate the slowing spin over the whole frame, coasting in one direction.
        val target = direction * (.16f + .52f * triSq(sin(yaw)))
        val drag = 1.65f
        val lost = (spin - target) * (1f - exp(-drag * dt))
        yaw = (yaw + target * dt + lost / drag) % (2f * PI.toFloat())
        spin -= lost
        level(.12f * cos(t * 1.1f), dt)
        roll = roll + (-.043f * cos(t * .81f) - roll) * min(1f, 3f * dt)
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

    data class Pose(
        val rotation: FloatArray,
        val squash: Float,
        val taper: Float,
        val bend: Float,
        val eyes: Float,
        val rightEye: Float,
        val lookX: Float,
        val lookY: Float,
        val yaw: Float,
        val pitch: Float,
        val roll: Float
    )

    /** idle() from UnwrapMotion, with Kaya voice-state squash/gaze additions. */
    fun idlePose(centerX: Float, centerY: Float, radius: Float, state: KayaVoiceState, levelIn: Float): Pose {
        val t = clockMs * .001f
        val breath = sin(idleMs * .00236f)
        val sway = sin(t * 1.58f)
        val turn = sin(t * 1.19f)
        val glance = triPulse(t % 8f, 1.6f, 1.84f, 2.55f) - triPulse(t % 8f, 5.1f, 5.32f, 6.15f)
        val beat = idleMs % 12300f
        val blink = triPulse(beat, 1020f, 1090f, 1220f) + triPulse(beat, 4640f, 4705f, 4840f) +
            triPulse(beat, 8760f, 8830f, 8960f) + triPulse(beat, 9060f, 9120f, 9230f)
        val poseYaw = yaw + .15f * turn
        val posePitch = pitch - .066f * sway
        val poseRoll = .095f * sin(t * 1.88f)
        var squash = 1f + .021f * breath
        var lookY = -.021f * sway
        when (state) {
            KayaVoiceState.SPEAKING -> squash += .05f * levelIn.coerceIn(0f, 1f) * abs(sin(t * 9f))
            KayaVoiceState.THINKING -> lookY -= .02f
            else -> Unit
        }
        return Pose(
            rotation = triRotation(poseYaw, posePitch, poseRoll),
            squash = squash,
            taper = .012f * breath,
            bend = .014f * sway,
            eyes = 1f - .92f * blink,
            rightEye = 1f - .92f * blink,
            lookX = .034f * glance - .025f * turn,
            lookY = lookY,
            yaw = poseYaw,
            pitch = posePitch,
            roll = poseRoll
        )
    }
}

/** Rz Rx Ry rotation, columns in GL order (ObjectPose.place). */
private fun triRotation(turn: Float, tilt: Float, lean: Float): FloatArray {
    val a = cos(turn); val b = sin(turn)
    val c = cos(tilt); val d = sin(tilt)
    val e = cos(lean); val f = sin(lean)
    return floatArrayOf(
        e * a - f * d * b, f * a + e * d * b, -c * b,
        -f * c, e * c, d,
        e * b + f * d * a, f * b - e * d * a, c * a
    )
}

// ---------- Geometry upload (SetupGl port) ----------

private class TriGeometry(mesh: TriMesh) {
    val vao: Int
    val count: Int = mesh.indices.size
    private val id = IntArray(3)

    init {
        GLES30.glGenVertexArrays(1, id, 0)
        GLES30.glGenBuffers(2, id, 1)
        vao = id[0]
        GLES30.glBindVertexArray(vao)
        var size = mesh.vertices.size * 4
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, id[1])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, size,
            ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(mesh.vertices).flip(), GLES30.GL_STATIC_DRAW
        )
        size = count * 2
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, id[2])
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER, size,
            ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).asShortBuffer()
                .put(mesh.indices).flip(), GLES30.GL_STATIC_DRAW
        )
        val stride = TriMeshBuilder.STRIDE * 4
        for (i in 0..2) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, if (i == 2) 2 else 3, GLES30.GL_FLOAT, false, stride, i * 12)
        }
        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_SHORT, 0)
    }
}

// ---------- Renderer (UnwrapRenderer character path, SIGN_IN scene) ----------

private class TriRenderer(
    private val motionState: KayaTriMotionState,
    private val onFailed: () -> Unit
) : GLSurfaceView.Renderer {

    private var program = 0
    private var uScreen = 0
    private var uObject = 0
    private var uRotation = 0
    private var uPart = 0
    private var uTear = 0
    private var uBody = 0
    private var uFace = 0
    private var uIllumination = 0
    private var uScene = 0
    private var cursorGeo: TriGeometry? = null
    private var knotGeo: TriGeometry? = null
    private var width = 1
    private var height = 1
    private val motion = TriMotion()
    private var lastNanos = 0L

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        lastNanos = System.nanoTime()
        try {
            program = compileProgram(TRI_VERTEX_SHADER, TRI_FRAGMENT_SHADER)
            uScreen = GLES30.glGetUniformLocation(program, "screen")
            uObject = GLES30.glGetUniformLocation(program, "object")
            uRotation = GLES30.glGetUniformLocation(program, "rotation")
            uPart = GLES30.glGetUniformLocation(program, "part")
            uTear = GLES30.glGetUniformLocation(program, "tear")
            uBody = GLES30.glGetUniformLocation(program, "body")
            uFace = GLES30.glGetUniformLocation(program, "face")
            uIllumination = GLES30.glGetUniformLocation(program, "illumination")
            uScene = GLES30.glGetUniformLocation(program, "scene")
            cursorGeo = TriGeometry(buildTriCursor())
            knotGeo = TriGeometry(buildTriKnot())
            // Transparent clear (KayaAi avatar sits on any background).
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } catch (t: Throwable) {
            Log.w("KayaTriGL", "init failed", t)
            program = 0
            onFailed()
        }
    }

    override fun onSurfaceChanged(gl: GL10, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES30.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(gl: GL10) {
        if (program == 0) return
        val cursor = cursorGeo ?: return
        val knot = knotGeo ?: return
        val now = System.nanoTime()
        val dtMs = ((now - lastNanos) / 1e6f).coerceIn(0f, 50f)
        lastNanos = now
        motion.advance(dtMs)

        val radius = min(width, height) * .36f
        val focal = max(1f, 7f * radius)
        val centerX = width * .5f
        val centerY = height * .52f
        val pose = motion.idlePose(centerX, centerY, radius, motionState.state, motionState.level)
        val age = motion.age
        val speed = motion.angularSpeed

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(program)
        GLES30.glUniform3f(uScreen, width.toFloat(), height.toFloat(), focal)
        // No pouch in KayaAi: tear stays at rest so the vertex bend never runs.
        GLES30.glUniform4f(uTear, -1f, 1f, 0f, 0f)
        GLES30.glUniform1f(uIllumination, 1f)
        GLES30.glEnable(GLES30.GL_CULL_FACE)

        // SIGN_IN character lighting: exposure ramp + knot twist, verbatim formulas.
        val exposure = .68f * (triEase(.26f, .335f, age) - triEase(.335f, .412f, age)) +
            triEase(.38f, .515f, age) - .21f * (triEase(.50f, .55f, age) - triEase(.55f, .645f, age))
        val spin = 6.283f * triEase(0f, .9f, age) + .115f * sin(age * 1.6f) - .03f * speed
        GLES30.glUniform2f(uScene, exposure, spin)
        val lookX = pose.lookX - .055f * triEase(.12f, .39f, age)
        val lookY = pose.lookY + .265f * triEase(.12f, .39f, age)

        GLES30.glUniform4f(uObject, centerX, centerY, radius, 0f)
        GLES30.glUniformMatrix3fv(uRotation, 1, false, pose.rotation, 0)
        GLES30.glUniform3f(uBody, pose.squash, pose.taper, pose.bend)
        GLES30.glUniform4f(uFace, pose.eyes, pose.rightEye, lookX, lookY)
        GLES30.glUniform1i(uPart, 3)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        knot.draw()
        GLES30.glUniform1i(uPart, 2)
        cursor.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindVertexArray(0)
    }

    private fun compileProgram(vertex: String, fragment: String): Int {
        fun shader(type: Int, source: String): Int {
            val handle = GLES30.glCreateShader(type)
            GLES30.glShaderSource(handle, source)
            GLES30.glCompileShader(handle)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(handle, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw IllegalStateException(GLES30.glGetShaderInfoLog(handle))
            return handle
        }
        val handle = GLES30.glCreateProgram()
        val vs = shader(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = shader(GLES30.GL_FRAGMENT_SHADER, fragment)
        GLES30.glAttachShader(handle, vs)
        GLES30.glAttachShader(handle, fs)
        GLES30.glLinkProgram(handle)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(handle, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException(GLES30.glGetProgramInfoLog(handle))
        return handle
    }
}
