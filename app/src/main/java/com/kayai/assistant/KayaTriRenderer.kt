package com.kayai.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.text.TextPaint
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Ported from the fun.inc Joyride UnwrapRenderer + SetupGl (MIT/Apache-2.0,
 * Copyright 2026 Thomas Dimson and contributors / Fun Limited Liability
 * Company). The GL thread owns the meshes and programs; no bitmap reads,
 * buffer uploads or mesh creation during a drag. KayaAi changes: transparent
 * clear colour, and the satin mark bitmap is drawn with a Kaya "K" instead of
 * Joyride's drawable.
 */
internal class KayaTriRenderer(
    private val motion: KayaTriMotion,
    private val scene: KayaSkyScene,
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
    private var uStamp = 0
    private var uCell = 0
    private var quadProgram = 0
    private var uViewport = 0
    private var uRect = 0
    private var uPulse = 0
    private var uFloorLight = 0
    private var uDotColor = 0
    private var width = 0
    private var height = 0
    private var size = 0f
    private var age = 0f
    private var speed = 0f
    private val frame = KayaTriMotion.Frame()
    val orbit: KayaAppOrbit? = if (scene == KayaSkyScene.ACCESS) KayaAppOrbit() else null
    private val tilePoses: Array<KayaTriMotion.ObjectPose> =
        if (orbit == null) emptyArray() else Array(KayaAppOrbit.COUNT) { KayaTriMotion.ObjectPose() }
    private var bag: TriGeometry? = null
    private var ribbon: TriGeometry? = null
    private var cursorGeo: TriGeometry? = null
    private var knotGeo: TriGeometry? = null
    private var tileGeo: TriGeometry? = null
    @Volatile var live = false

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
            quadProgram = triProgram(TRI_QUAD_SHADER, TRI_OVERLAY_SHADER)
            uViewport = GLES30.glGetUniformLocation(quadProgram, "screen")
            uRect = GLES30.glGetUniformLocation(quadProgram, "rect")
            uPulse = GLES30.glGetUniformLocation(quadProgram, "pulse")
            uFloorLight = GLES30.glGetUniformLocation(quadProgram, "floorLight")
            uDotColor = GLES30.glGetUniformLocation(quadProgram, "dotColor")
            val needsFoil = synchronized(motion) { motion.needsFoil() }
            bag = null
            ribbon = null
            if (needsFoil) {
                bag = TriGeometry(buildTriPouch(false))
                ribbon = TriGeometry(buildTriPouch(true))
                GLES30.glUseProgram(program)
                uStamp = GLES30.glGetUniformLocation(program, "stamp")
                GLES30.glUniform3f(uStamp, TRI_MARK_X, TRI_MARK_Y, TRI_MARK_SIZE)
                uploadPrint(kayaMarkBitmap())
            }
            cursorGeo = TriGeometry(TRI_CURSOR_MESH)
            if (scene == KayaSkyScene.SIGN_IN) {
                knotGeo = TriGeometry(buildTriKnot())
            }
            if (orbit != null) {
                uCell = GLES30.glGetUniformLocation(program, "cell")
                tileGeo = TriGeometry(buildTriTile())
                uploadPrint(KayaAppTiles.atlas())
            }
            // Transparent clear: the avatar sits on KayaAi backgrounds.
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } catch (e: IllegalStateException) {
            program = 0
            failed(e.message)
        }
    }

    /** Only one print per scene: the satin mark or the orbiting-tile atlas. */
    private fun uploadPrint(print: Bitmap) {
        val name = IntArray(1)
        GLES30.glGenTextures(1, name, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, name[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, print, 0)
        print.recycle()
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
    }

    private fun kayaMarkBitmap(): Bitmap {
        val mask = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mask)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 150f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        canvas.drawCircle(128f, 128f, 104f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            color = 0xFFFFFFFF.toInt()
        })
        canvas.drawText("K", 128f, 182f, paint)
        return mask
    }

    override fun onSurfaceChanged(gl: GL10, w: Int, h: Int) {
        width = w
        height = h
        GLES30.glViewport(0, 0, w, h)
        size = min(w, h).toFloat()
        synchronized(motion) {
            motion.resize(w, h)
            when (scene) {
                KayaSkyScene.SIGN_IN -> motion.layout(h * .50f, size * .72f)
                KayaSkyScene.ACCESS -> {
                    motion.layout(h * .5f, size * .342f)
                    orbit?.resize(w, h)
                    orbit?.advance(0f, android.animation.ValueAnimator.areAnimatorsEnabled())
                }
                KayaSkyScene.HOME -> motion.layout(h * .414f, size * .506f)
                KayaSkyScene.WELCOME -> Unit // Layout follows the measured greeting.
            }
        }
    }

    override fun onDrawFrame(gl: GL10) {
        if (program == 0) return
        synchronized(motion) {
            motion.sample(frame)
            orbit?.sample(tilePoses)
            age = motion.age()
            speed = motion.angularSpeed()
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val pouch = frame.bag
        val character = frame.cursor
        if (scene == KayaSkyScene.HOME) {
            overlay(width * .5f, height * .5f, size, size, if (live) -4f else -3f)
        }
        if (frame.glow > 0) {
            val pool = min(width * .54f, height * .41f)
            overlay(width * .5f, frame.floor, pool, pool * .174f, -1f - frame.contact)
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(program)
        GLES30.glUniform3f(uScreen, width.toFloat(), height.toFloat(), frame.focal)
        GLES30.glUniform4f(uTear, frame.tip, frame.side, frame.strip, frame.mouth)
        val bagGeo = bag
        if (pouch.radius > 0 && bagGeo != null) {
            // Only a torn bag can show the uncoated inside of a sheet.
            if (frame.cut == 0f) GLES30.glEnable(GLES30.GL_CULL_FACE)
            draw(bagGeo, pouch, 0)
            if (frame.strip < 1f) {
                ribbon?.let { draw(it, pouch, 1) }
            }
        } else if (bagGeo != null) {
            bagGeo.release()
            ribbon?.release()
            bag = null
            ribbon = null
        }
        if (character.radius > 0) {
            GLES30.glUniform1f(uIllumination, frame.light)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            if (scene == KayaSkyScene.SIGN_IN) {
                val exposure = .68f * (triEase(.26f, .335f, age) - triEase(.335f, .412f, age)) +
                    triEase(.38f, .515f, age) - .21f * (triEase(.50f, .55f, age) - triEase(.55f, .645f, age))
                val spin = 6.283f * triEase(0f, .9f, age) + .115f * sin(age * 1.6f) - .03f * speed
                GLES30.glUniform2f(uScene, exposure, spin)
                frame.lookY += .265f * triEase(.12f, .39f, age)
                frame.lookX -= .055f * triEase(.12f, .39f, age)
            } else if (orbit != null) {
                val tile = tileGeo
                if (tile != null) {
                    for (i in tilePoses.indices) {
                        if (tilePoses[i].radius < 1f) continue
                        GLES30.glUniform2f(uCell, (i % 4).toFloat(), (i / 4).toFloat())
                        draw(tile, tilePoses[i], 4)
                    }
                }
            }
            GLES30.glUniform3f(uBody, frame.squash, frame.taper, frame.bend)
            GLES30.glUniform4f(uFace, frame.eyes, frame.rightEye, frame.lookX, frame.lookY)
            if (scene == KayaSkyScene.SIGN_IN) {
                knotGeo?.let { draw(it, character, 3) }
                GLES30.glEnable(GLES30.GL_BLEND)
                GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            }
            cursorGeo?.let { draw(it, character, 2) }
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        if (frame.dotRadius > 0) {
            val dotSize = frame.dotRadius * 6.6f
            overlay(frame.dotX, frame.dotY, dotSize, dotSize, frame.pulse)
        }
    }

    private fun draw(geo: TriGeometry, pose: KayaTriMotion.ObjectPose, piece: Int) {
        GLES30.glUniform4f(uObject, pose.x, pose.y, pose.radius, pose.z)
        GLES30.glUniformMatrix3fv(uRotation, 1, false, pose.rotation, 0)
        GLES30.glUniform1i(uPart, piece)
        geo.draw()
    }

    private fun overlay(x: Float, y: Float, w: Float, h: Float, phase: Float) {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniform2f(uViewport, width.toFloat(), height.toFloat())
        GLES30.glUniform4f(uRect, x, y, w, h)
        GLES30.glUniform1f(uPulse, phase)
        val c = COLOR_TEAR_DOT
        GLES30.glUniform3f(
            uDotColor,
            ((c shr 16) and 0xff) / 255f,
            ((c shr 8) and 0xff) / 255f,
            (c and 0xff) / 255f
        )
        if (phase < 0) {
            val spread = frame.cursor.radius / sqrt(maxOf(.5f, frame.squash))
            GLES30.glUniform3f(uFloorLight, frame.glow, (frame.cursor.x - x) / w, w / maxOf(1f, spread))
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    companion object {
        private const val COLOR_TEAR_DOT = 0xFF007AFF.toInt()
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

    fun release() {
        GLES30.glDeleteVertexArrays(1, id, 0)
        GLES30.glDeleteBuffers(2, id, 1)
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
