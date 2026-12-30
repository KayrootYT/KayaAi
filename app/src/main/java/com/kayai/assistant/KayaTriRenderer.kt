package com.kayai.assistant

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.min
import kotlin.math.sin

/**
 * Ported from the fun.inc Joyride UnwrapRenderer character path (SIGN_IN scene)
 * and SetupGl geometry upload. Copyright 2026 Thomas Dimson and contributors /
 * Fun Limited Liability Company; Joyride is MIT/Apache-2.0 licensed.
 * The GL thread owns the meshes and program; the UI advances the motion under
 * the same lock and GL draws a snapshot.
 */
internal class KayaTriRenderer(
    private val motion: KayaTriMotion,
    private val failed: (String?) -> Unit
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
    private var width = 0
    private var height = 0
    private var cursorGeo: TriGeometry? = null
    private var knotGeo: TriGeometry? = null
    private val frame = KayaTriMotion.Frame()

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        try {
            program = triProgram(TRI_VERTEX_SHADER, TRI_FRAGMENT_SHADER)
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
            // Transparent clear: KayaAi's avatar sits on the app background.
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } catch (e: IllegalStateException) {
            program = 0
            failed(e.message)
        }
    }

    override fun onSurfaceChanged(gl: GL10, w: Int, h: Int) {
        width = w
        height = h
        GLES30.glViewport(0, 0, w, h)
        val size = min(w, h)
        synchronized(motion) {
            motion.resize(w, h)
            // SIGN_IN layout from UnwrapRenderer.
            motion.layout(h * .50f, size * .72f)
        }
    }

    override fun onDrawFrame(gl: GL10) {
        if (program == 0) return
        val cursor = cursorGeo ?: return
        val knot = knotGeo ?: return
        val age: Float
        val speed: Float
        synchronized(motion) {
            motion.sample(frame)
            age = motion.age()
            speed = motion.angularSpeed()
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val character = frame.cursor
        if (character.radius > 0) {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glUseProgram(program)
            GLES30.glUniform3f(uScreen, width.toFloat(), height.toFloat(), frame.focal)
            // No pouch in KayaAi: tear rests at -1 so the foil bend never runs.
            GLES30.glUniform4f(uTear, -1f, 1f, 0f, 0f)
            GLES30.glUniform1f(uIllumination, frame.light)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            // SIGN_IN exposure and knot twist, verbatim formulas.
            val exposure = .68f * (triEase(.26f, .335f, age) - triEase(.335f, .412f, age)) +
                triEase(.38f, .515f, age) - .21f * (triEase(.50f, .55f, age) - triEase(.55f, .645f, age))
            val spin = 6.283f * triEase(0f, .9f, age) + .115f * sin(age * 1.6f) - .03f * speed
            GLES30.glUniform2f(uScene, exposure, spin)
            frame.lookY += .265f * triEase(.12f, .39f, age)
            frame.lookX -= .055f * triEase(.12f, .39f, age)
            GLES30.glUniform3f(uBody, frame.squash, frame.taper, frame.bend)
            GLES30.glUniform4f(uFace, frame.eyes, frame.rightEye, frame.lookX, frame.lookY)
            draw(knot, character, 3)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            draw(cursor, character, 2)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
    }

    private fun draw(geo: TriGeometry, pose: KayaTriMotion.ObjectPose, piece: Int) {
        GLES30.glUniform4f(uObject, pose.x, pose.y, pose.radius, pose.z)
        GLES30.glUniformMatrix3fv(uRotation, 1, false, pose.rotation, 0)
        GLES30.glUniform1i(uPart, piece)
        geo.draw()
    }
}

/** Shared indexed geometry upload (SetupGl.Geometry port). */
internal class TriGeometry(mesh: TriMesh) {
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

private fun triProgram(vertex: String, fragment: String): Int {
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
