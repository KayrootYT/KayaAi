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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.kayai.assistant.voice.KayaVoiceState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Real 3D version of the triangular Kaya avatar, rendered with OpenGL ES 3.0.
 *
 * Approach adapted (geometry, blink/squash deformation and fresnel shell shading)
 * from the fun.inc Joyride "Unwrap" artwork. Copyright 2026 Thomas Dimson and
 * contributors / Fun Limited Liability Company; Joyride is MIT/Apache-2.0 licensed.
 * Outline points, sizes, colours, motion timing and the Android/Compose plumbing
 * here are KayaAi's own. If GL cannot start, the Canvas avatar is shown instead.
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
                setRenderer(KayaTriRenderer(motionState) { failed = true })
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

// ---------- Shaders (adapted: blink + volume-preserving squash, fresnel shell) ----------

private const val TRI_VERTEX = """
        #version 300 es
        precision highp float;
        layout(location=0) in vec3 point;
        layout(location=1) in vec3 normal;
        layout(location=2) in vec2 pattern;
        uniform vec3 uScreen;
        uniform vec4 uObject;
        uniform mat3 uRot;
        uniform vec3 uBody;
        uniform vec4 uFace;
        uniform highp int uPart;
        uniform vec2 uScene;
        out vec3 vN, vV, vLocal, vCore;
        out vec2 vUv;

        void blink(inout vec3 p, inout vec3 n) {
            float lid = pattern.x < 1.5 ? uFace.x : uFace.y;
            float arch = .051 * (1. - smoothstep(.1, .63, lid));
            p.y = .14 + (p.y - .14) * lid + arch * (.25 - pattern.y * pattern.y);
            n.y /= lid;
            n.x += 2. * arch * pattern.y / .082 * n.y;
            p.z -= .45 * dot(p.xy - vec2(-.15, .14) + .5 * uFace.zw, uFace.zw);
            p.xy += uFace.zw;
            n.xy += .45 * n.z * uFace.zw;
        }

        void squash(inout vec3 p, inout vec3 n) {
            float width = 1. + uBody.y * p.y;
            float spread = inversesqrt(uBody.x);
            float vertical = uBody.x / (width * width);
            vec2 slope = spread * uBody.y * p.xz + vec2(uBody.z * (.85 + p.y), 0.);
            p.xz *= width * spread;
            p.x += uBody.z * p.y * (.85 + .5 * p.y);
            p.y *= uBody.x / width;
            n.xz /= width * spread;
            n.y = (n.y - dot(n.xz, slope)) / vertical;
        }

        void main() {
            vec3 p = point, n = normal;
            if (uPart == 2 && pattern.x > .5) blink(p, n);
            if (uPart == 3) {
                float c = cos(uScene.y), s = sin(uScene.y);
                mat2 spin = mat2(c, s, -s, c);
                p.xy = spin * p.xy * .635 + vec2(-.135, .014);
                n.xy = spin * n.xy;
            }
            vLocal = p;
            p = uRot * p;
            n = uRot * n;
            if (uPart == 2 || uPart == 3) squash(p, n);
            vec3 camera = p * uObject.z;
            camera.z += uObject.w;
            vV = vec3(0., 0., uScreen.z) - camera;
            vec3 ray = normalize(vV * uRot);
            vCore = vLocal - dot(ray, vLocal) * ray;
            vN = normalize(n);
            vUv = pattern;
            vec2 center = vec2(1., -1.) * (2. * uObject.xy / uScreen.xy - 1.);
            float w = 1. - camera.z / uScreen.z;
            gl_Position = vec4(center * w + camera.xy * 2. / uScreen.xy, -camera.z * 2. / uScreen.z, w);
        }
        """

private const val TRI_FRAGMENT = """
        #version 300 es
        precision highp float;
        in vec3 vN, vV, vLocal, vCore;
        in vec2 vUv;
        uniform highp int uPart;
        uniform vec2 uScene;
        out vec4 outColor;

        vec4 bodyShell(vec3 n, vec3 v) {
            float facing = clamp(dot(n, v), 0., 1.);
            float rim = 1. - facing;
            vec3 blue = vec3(.05, .42, .98);
            vec3 ice = vec3(.55, .93, 1.);
            float glow = exp(-8. * abs(length(vCore) - .26));
            float veil = .29 + .64 * smoothstep(.46, 1., rim);
            float caustic = sin(9. * vLocal.x + 5. * vLocal.z + 2. * sin(vLocal.y * 6.)) * sin(8. * vLocal.y - 3. * vLocal.x);
            float haze = sin(vLocal.y * 17. + caustic * 4.) * sin(17. * vLocal.z + 2. * vLocal.x);
            vec3 lit = vec3(.01, .09, .19) + blue * (.54 * glow + .40 * rim + .07 * caustic + .035 * haze)
                + ice * (1.04 * pow(rim, 2.23) + .51 * pow(max(0., dot(n, normalize(vec3(-.66, .75, .39)))), 12.));
            lit += vec3(.19, .54, .72) * pow(1. - abs(caustic), 10.) * (.26 * glow + .14 * rim);
            if (vUv.x > .5) {
                lit = vec3(.003, .042, .084) + ice * (.89 * pow(rim, 1.52) + .88 * pow(max(0., dot(n, normalize(vec3(-.4, .4, .84)))), 80.));
                veil = 1.;
            }
            float kick = 4. * uScene.x * (1. - uScene.x);
            vec3 col = lit + ice * kick * (.067 + .29 * pow(max(0., dot(n, normalize(vec3(-.6, .65, .49)))), 2.));
            return vec4(col, veil * uScene.x);
        }

        void main() {
            vec3 n = normalize(vN), v = normalize(vV);
            if (uPart == 3) {
                float facing = clamp(dot(n, v), 0., 1.);
                float shine = max(0., dot(n, normalize(vec3(-.39, .69, .7) + v)));
                vec3 pearl = vec3(.07, .34, .70) + vec3(1.25, .95, .80) * pow(1. - facing, .93)
                    + vec3(.22, .32, .38) * max(0., n.y) + .39 * pow(shine, 12.);
                outColor = vec4(pearl, uScene.x);
                return;
            }
            outColor = bodyShell(n, v);
        }
        """

// ---------- GL renderer ----------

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

private class KayaTriRenderer(
    private val motion: KayaTriMotionState,
    private val onFailed: () -> Unit
) : GLSurfaceView.Renderer {

    private var program = 0
    private var uScreen = 0
    private var uObject = 0
    private var uRot = 0
    private var uPart = 0
    private var uBody = 0
    private var uFace = 0
    private var uScene = 0
    private var cursorGeo: TriGeometry? = null
    private var knotGeo: TriGeometry? = null
    private var width = 1
    private var height = 1
    private var startNanos = 0L

    override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
        startNanos = System.nanoTime()
        try {
            program = compileProgram(TRI_VERTEX, TRI_FRAGMENT)
            uScreen = GLES30.glGetUniformLocation(program, "uScreen")
            uObject = GLES30.glGetUniformLocation(program, "uObject")
            uRot = GLES30.glGetUniformLocation(program, "uRot")
            uPart = GLES30.glGetUniformLocation(program, "uPart")
            uBody = GLES30.glGetUniformLocation(program, "uBody")
            uFace = GLES30.glGetUniformLocation(program, "uFace")
            uScene = GLES30.glGetUniformLocation(program, "uScene")
            cursorGeo = TriGeometry(buildTriCursor())
            knotGeo = TriGeometry(buildTriKnot())
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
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
        val t = (System.nanoTime() - startNanos) / 1e9f
        val state = motion.state
        val lvl = motion.level.coerceIn(0f, 1f)

        val breathePeriod = when (state) {
            KayaVoiceState.THINKING -> 1.05f
            KayaVoiceState.LISTENING -> 1.6f
            KayaVoiceState.SPEAKING -> 0.95f
            else -> 2.1f
        }
        val breath = sin(2f * PI.toFloat() * t / breathePeriod)
        var squash = 1f + .028f * breath
        var taper = .014f * breath
        var bend = .018f * sin(t * 1.58f)
        when (state) {
            KayaVoiceState.SPEAKING -> {
                squash += .05f * lvl * abs(sin(t * 9f))
                bend += .02f * lvl * sin(t * 11f)
            }
            KayaVoiceState.LISTENING -> {
                bend += .03f * sin(t * 2.03f)
                taper += .01f * sin(t * 2.2f)
            }
            KayaVoiceState.THINKING -> squash += .012f * sin(t * 6.28f)
            else -> Unit
        }

        val blinkCycle = t % 3.9f
        val blink = triPulse(blinkCycle, 0f, .07f, .22f) +
            0.6f * triPulse(t % 7.7f, .1f, .16f, .3f)
        val eyes = (1f - .92f * blink).coerceIn(0.08f, 1f)
        val lookX = .03f * sin(t * .7f) + if (state == KayaVoiceState.LISTENING) .015f else 0f
        val lookY = .02f * sin(t * .9f + 1f) + if (state == KayaVoiceState.THINKING) -.035f else 0f

        val yaw = t * (2f * PI.toFloat() / 12f) + .12f * sin(t * .8f)
        val pitch = .14f * sin(t * .55f) + if (state == KayaVoiceState.THINKING) -.05f else 0f
        val roll = .05f * sin(t * .8f + 1f)
        val rotation = rotationMatrix(yaw, pitch, roll)
        val radius = min(width, height) * .36f
        val exposure = triEase(0f, .8f, t)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glUseProgram(program)
        GLES30.glUniform3f(uScreen, width.toFloat(), height.toFloat(), 7f * radius)
        GLES30.glUniform4f(uObject, width * .5f, height * .52f, radius, 0f)
        GLES30.glUniformMatrix3fv(uRot, 1, false, rotation, 0)
        GLES30.glUniform3f(uBody, squash, taper, bend)
        GLES30.glUniform4f(uFace, eyes, eyes, lookX, lookY)
        GLES30.glUniform2f(uScene, exposure, yaw * .6f)
        GLES30.glUniform1i(uPart, 3)
        knot.draw()
        GLES30.glUniform1i(uPart, 2)
        cursor.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindVertexArray(0)
    }

    private fun triPulse(t: Float, start: Float, peak: Float, end: Float): Float =
        triEase(start, peak, t) - triEase(peak, end, t)

    private fun rotationMatrix(turn: Float, tilt: Float, lean: Float): FloatArray {
        val a = cos(turn); val b = sin(turn)
        val c = cos(tilt); val d = sin(tilt)
        val e = cos(lean); val f = sin(lean)
        return floatArrayOf(
            e * a - f * d * b, f * a + e * d * b, -c * b,
            -f * c, e * c, d,
            e * b + f * d * a, f * b - e * d * a, c * a
        )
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
