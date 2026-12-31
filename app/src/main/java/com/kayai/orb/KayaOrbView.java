// Adapted from UnwrapMesh / UnwrapMotion / UnwrapRenderer (Copyright 2026 Fun Limited Liability Company).
// SPDX-License-Identifier: Apache-2.0. Modified: standalone view with KayaAi logos and new body shapes.
// KayaAi additions: transparent TextureView rendering (sits cleanly inside Compose
// backgrounds with clipping and proper z-order), tap callback for tap-to-talk,
// and voice level scaling the logo halo shells.
package com.kayai.orb;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.VelocityTracker;
import android.view.View;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;

import static android.opengl.GLES30.*;
import static java.lang.Math.*;

/** Glowing glass body with a KayaAi logo inside. Drag or flick to spin. */
public final class KayaOrbView extends TextureView implements TextureView.SurfaceTextureListener {
    public static final int ORB = 0, SQUIRCLE = 1, DROP = 2;
    public static final int WAVE_K = 0, VOICE = 1, ORBIT = 2;

    private volatile int shape = ORB, logo = WAVE_K;
    private volatile float voiceLevel;
    private volatile Runnable tapCallback;
    private final Mesh[] bodies = new Mesh[3], logos = new Mesh[3];
    private int program, screen, object, rotation, part, tear, body, face, light, scene, glowT, halo;
    private int width, height;
    private volatile float radius = 1;

    // Motion state: touched only on the GL thread.
    private float yaw, pitch, spin, tilt, front, clock, idle;
    private long last;
    private boolean holding;

    private VelocityTracker velocity;
    private float lastX, lastY, downX, downY;

    // Render thread & EGL state.
    private final Object renderLock = new Object();
    private final ArrayDeque<Runnable> eventQueue = new ArrayDeque<>();
    private RenderThread renderThread;
    private boolean paused;
    private int pendingWidth, pendingHeight;
    private boolean sizeChanged;

    public KayaOrbView(Context context) { this(context, null); }

    public KayaOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOpaque(false);
        setSurfaceTextureListener(this);
    }

    public void setShape(int value) { shape = value; }
    public void setLogo(int value) { logo = value; }
    public void setVoiceLevel(float value) { voiceLevel = value; }
    public void setOnTap(Runnable tap) { tapCallback = tap; }

    private void queueEvent(Runnable r) {
        synchronized (eventQueue) {
            eventQueue.addLast(r);
        }
    }

    private void drainEvents() {
        while (true) {
            Runnable r;
            synchronized (eventQueue) {
                r = eventQueue.pollFirst();
            }
            if (r == null) break;
            r.run();
        }
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) {
        stopRenderThread();
        synchronized (renderLock) {
            pendingWidth = w;
            pendingHeight = h;
            sizeChanged = true;
            paused = !isShown();
            renderThread = new RenderThread(surface);
            renderThread.start();
        }
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) {
        synchronized (renderLock) {
            pendingWidth = w;
            pendingHeight = h;
            sizeChanged = true;
            renderLock.notifyAll();
        }
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        stopRenderThread();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updatePaused();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updatePaused();
    }

    private void updatePaused() {
        if (renderLock == null) return;
        synchronized (renderLock) {
            paused = !isShown();
            renderLock.notifyAll();
        }
    }

    private void stopRenderThread() {
        RenderThread thread;
        synchronized (renderLock) {
            thread = renderThread;
            renderThread = null;
            if (thread != null) thread.running = false;
            renderLock.notifyAll();
        }
        if (thread != null) {
            try {
                thread.join(1000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (eventQueue) {
            eventQueue.clear();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        final float r = radius;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                lastX = e.getX(); lastY = e.getY();
                downX = e.getX(); downY = e.getY();
                queueEvent(() -> { holding = true; spin = tilt = 0; yaw %= (float) (2 * PI); });
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (velocity == null) return false;
                velocity.addMovement(e);
                final float dx = e.getX() - lastX, dy = e.getY() - lastY;
                lastX = e.getX(); lastY = e.getY();
                queueEvent(() -> {
                    yaw += dx * 1.9f / r;
                    pitch = clamp(pitch + dy * 1.5f / r, -.85f, .85f);
                });
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (e.getActionMasked() == MotionEvent.ACTION_UP && tapCallback != null
                        && Math.hypot(e.getX() - downX, e.getY() - downY) < 24f) {
                    tapCallback.run();
                }
                if (velocity == null) return false;
                velocity.computeCurrentVelocity(1000);
                final float vx = velocity.getXVelocity(), vy = velocity.getYVelocity();
                velocity.recycle();
                velocity = null;
                queueEvent(() -> {
                    holding = false;
                    spin = clamp(vx * 1.9f / r, -20, 20);
                    tilt = clamp(vy * 1.5f / r, -7, 7);
                    front = (float) (round((yaw + spin * .5f) / (2 * PI)) * 2 * PI);
                });
                return true;
            }
            default:
                return true;
        }
    }

    private final class RenderThread extends Thread {
        private final SurfaceTexture surfaceTexture;
        volatile boolean running = true;
        private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

        RenderThread(SurfaceTexture surfaceTexture) {
            super("KayaOrbGL");
            this.surfaceTexture = surfaceTexture;
        }

        private boolean initEgl() {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                Log.e("KayaOrb", "eglGetDisplay failed");
                return false;
            }
            int[] version = new int[2];
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                Log.e("KayaOrb", "eglInitialize failed: " + EGL14.eglGetError());
                return false;
            }
            EGLConfig config = chooseConfig(EGLExt.EGL_OPENGL_ES3_BIT_KHR);
            if (config == null) config = chooseConfig(EGL14.EGL_OPENGL_ES2_BIT);
            if (config == null) {
                Log.e("KayaOrb", "eglChooseConfig failed");
                return false;
            }
            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE};
            eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                Log.e("KayaOrb", "eglCreateContext failed: " + EGL14.eglGetError());
                return false;
            }
            int[] surfAttribs = {EGL14.EGL_NONE};
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfAttribs, 0);
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                Log.e("KayaOrb", "eglCreateWindowSurface failed: " + EGL14.eglGetError());
                return false;
            }
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                Log.e("KayaOrb", "eglMakeCurrent failed: " + EGL14.eglGetError());
                return false;
            }
            EGL14.eglSwapInterval(eglDisplay, 1);
            return true;
        }

        private EGLConfig chooseConfig(int renderableType) {
            int[] attribs = {
                EGL14.EGL_RENDERABLE_TYPE, renderableType,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] numConfigs = new int[1];
            if (EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0)
                    && numConfigs[0] > 0) {
                return configs[0];
            }
            return null;
        }

        private void releaseEgl() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface);
                    eglSurface = EGL14.EGL_NO_SURFACE;
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext);
                    eglContext = EGL14.EGL_NO_CONTEXT;
                }
                EGL14.eglTerminate(eglDisplay);
                eglDisplay = EGL14.EGL_NO_DISPLAY;
            }
        }

        @Override public void run() {
            if (!initEgl()) {
                releaseEgl();
                return;
            }
            try {
                onSurfaceCreated();
                while (running) {
                    int w = 0, h = 0;
                    boolean changed = false;
                    boolean wasPaused = false;
                    synchronized (renderLock) {
                        while (running && (paused || (!sizeChanged && (width <= 0 || height <= 0)))) {
                            wasPaused = wasPaused || paused;
                            try {
                                renderLock.wait();
                            } catch (InterruptedException e) {
                                running = false;
                                break;
                            }
                        }
                        if (!running) break;
                        if (sizeChanged) {
                            w = pendingWidth;
                            h = pendingHeight;
                            sizeChanged = false;
                            changed = true;
                        }
                    }
                    if (wasPaused) last = 0;
                    if (changed) {
                        if (w > 0 && h > 0) onSurfaceChanged(w, h);
                        else { width = 0; height = 0; }
                    }
                    if (width <= 0 || height <= 0) continue;

                    long frameStart = SystemClock.uptimeMillis();
                    drainEvents();
                    onDrawFrame();
                    if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
                        int err = EGL14.eglGetError();
                        if (err == EGL14.EGL_BAD_SURFACE || err == EGL14.EGL_BAD_CONTEXT) {
                            Log.e("KayaOrb", "eglSwapBuffers lost surface: " + err);
                            break;
                        }
                    }
                    long waitMs = 16L - (SystemClock.uptimeMillis() - frameStart);
                    if (waitMs > 0) {
                        synchronized (renderLock) {
                            if (running && !paused && !sizeChanged) {
                                try {
                                    renderLock.wait(waitMs);
                                } catch (InterruptedException e) {
                                    running = false;
                                }
                            }
                        }
                    }
                }
            } finally {
                program = 0;
                releaseEgl();
            }
        }
    }

    private void onSurfaceCreated() {
        program = glCreateProgram();
        glAttachShader(program, compile(GL_VERTEX_SHADER, KayaShaders.VERTEX));
        glAttachShader(program, compile(GL_FRAGMENT_SHADER, KayaShaders.FRAGMENT));
        glLinkProgram(program);
        int[] ok = new int[1];
        glGetProgramiv(program, GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e("KayaOrb", glGetProgramInfoLog(program));
            program = 0;
            return;
        }
        screen = find("screen"); object = find("object"); rotation = find("rotation");
        part = find("part"); tear = find("tear"); body = find("body"); face = find("face");
        light = find("illumination"); scene = find("scene"); glowT = find("glowT"); halo = find("halo");
        for (int i = 0; i < 3; i++) {
            bodies[i] = makeBody(i).upload();
            logos[i] = makeLogo(i).upload();
        }
        glClearColor(0, 0, 0, 0);
        last = 0;
    }

    private int find(String name) { return glGetUniformLocation(program, name); }

    private static int compile(int type, String source) {
        int handle = glCreateShader(type);
        glShaderSource(handle, source);
        glCompileShader(handle);
        int[] ok = new int[1];
        glGetShaderiv(handle, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e("KayaOrb", glGetShaderInfoLog(handle));
        return handle;
    }

    private void onSurfaceChanged(int w, int h) {
        width = w; height = h;
        radius = computeRadius(w, h, shape);
        glViewport(0, 0, w, h);
    }

    private static float computeRadius(int w, int h, int shape) {
        float maxExtent = shape == ORB ? .82f : (shape == SQUIRCLE ? .904f : .87f);
        // Leave margin around the body so drag rotation, breath and lean never clip.
        return min(w, h) * .38f / maxExtent;
    }

    private void onDrawFrame() {
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        if (program == 0) return;
        long now = SystemClock.uptimeMillis();
        float ms = last == 0 ? 0 : min(64, now - last);
        last = now;
        boolean animate = ValueAnimator.areAnimatorsEnabled();
        float dt = ms * .001f;
        idle += ms;
        if (!holding) {
            clock += ms;
            float offset = yaw - front, drift = (spin + 3.6f * offset) * dt, decay = (float) exp(-3.6f * dt);
            yaw = front + (offset + drift) * decay;
            spin = (spin - 3.6f * drift) * decay;
            drift = (tilt + 5 * pitch) * dt;
            decay = (float) exp(-5 * dt);
            pitch = (pitch + drift) * decay;
            tilt = (tilt - 5 * drift) * decay;
        }
        float t = animate ? clock * .001f : 0, age = animate ? idle * .001f : 2;
        float breath = animate ? (float) sin(idle * .00236f) : 0;
        float sway = (float) sin(t * 1.58f), turn = (float) sin(t * 1.19f);
        float glance = pulse(t % 8, 1.6f, 1.84f, 2.55f) - pulse(t % 8, 5.1f, 5.32f, 6.15f);
        float beat = animate ? idle % 12300 : 0;
        float blink = pulse(beat, 1020, 1090, 1220) + pulse(beat, 4640, 4705, 4840)
            + pulse(beat, 8760, 8830, 8960) + pulse(beat, 9060, 9120, 9230);

        float a = (float) cos(yaw + .15f * turn), b = (float) sin(yaw + .15f * turn);
        float c = (float) cos(pitch - .066f * sway), d = (float) sin(pitch - .066f * sway);
        float e = (float) cos(.095 * sin(t * 1.88f)), f = (float) sin(.095 * sin(t * 1.88f));
        float[] m = {e*a - f*d*b, f*a + e*d*b, -c*b, -f*c, e*c, d, e*b + f*d*a, f*b - e*d*a, c*a};

        float exposure = .68f * (ease(.26f, .335f, age) - ease(.335f, .412f, age))
            + ease(.38f, .515f, age) - .21f * (ease(.5f, .55f, age) - ease(.55f, .645f, age));
        float twist = 6.283f * ease(0, .9f, age) + .115f * (float) sin(age * 1.6f) - .03f * spin;
        float up = ease(.12f, .39f, age), eyes = 1 - .92f * blink;

        int currentShape = shape;
        float drawRadius = computeRadius(width, height, currentShape);
        // makeBody() builds the mesh around (-.17, +.155); the object centre must
        // counterbalance that exact offset or the orb shifts and clips on drag.
        float cxOff = .17f;
        float cyOff = .155f;
        radius = drawRadius;

        glUseProgram(program);
        glEnable(GL_DEPTH_TEST);
        glEnable(GL_CULL_FACE);
        glUniform3f(screen, width, height, 7 * drawRadius);
        glUniform4f(
            object,
            width * .5f + cxOff * drawRadius,
            height * .5f + (cyOff - .015f * breath) * drawRadius,
            drawRadius,
            0
        );
        glUniformMatrix3fv(rotation, 1, false, m, 0);
        glUniform4f(tear, -1, 1, 0, 0);
        glUniform1f(light, 1);
        glUniform2f(scene, exposure, twist);
        glUniform3f(body, 1 + .021f * breath, .012f * breath, .014f * sway);
        glUniform4f(face, eyes, eyes, .034f * glance - .025f * turn - .055f * up, -.021f * sway + .265f * up);
        glUniform1f(glowT, animate ? now % 100000 * .001f : 2);
        glUniform1f(halo, 0);

        Mesh mark = logos[logo];
        mark.draw(part, 3);
        // Glow: two see-through shells around the logo, added as light.
        glDepthMask(false);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE);
        for (float shell : new float[]{.025f, .055f}) {
            glUniform1f(halo, shell * (1f + voiceLevel * .6f));
            mark.draw(part, 3);
        }
        glUniform1f(halo, 0);
        glDepthMask(true);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        bodies[currentShape].draw(part, 2);
        glDisable(GL_BLEND);
        glBindVertexArray(0);
    }

    private static float clamp(float v, float lo, float hi) { return max(lo, min(hi, v)); }
    private static float ease(float a, float b, float v) {
        float t = clamp((v - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
    private static float pulse(float t, float a, float p, float e) { return ease(a, p, t) - ease(p, e, t); }

    // ---------------- Meshes ----------------

    /** 8 floats per vertex: position, normal, pattern. */
    private static final class Mesh {
        final int cols, rows;
        final float[] v;
        final short[] ix;
        private int next, vao, count;

        Mesh(int x, int y, int sheets) {
            cols = x + 1; rows = y + 1;
            v = new float[cols * rows * sheets * 8];
            ix = new short[x * y * sheets * 6];
        }

        int at(int s, int x, int y) { return ((s * rows + y) * cols + x) * 8; }

        void point(int s, int x, int y, double px, double py, double pz, double u, double w) {
            int o = at(s, x, y), i = o / 8;
            v[o] = (float) px; v[o+1] = (float) py; v[o+2] = (float) pz;
            v[o+6] = (float) u; v[o+7] = (float) w;
            if (x == 0 || y == 0) return;
            for (int n : new int[]{i - cols - 1, i - cols, i, i - cols - 1, i, i - 1}) ix[next++] = (short) n;
        }

        void normals(int s) {
            for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
                int i = at(s, x, y);
                if (y == 0 || y == rows - 1) { v[i+5] = y == 0 ? -1 : 1; continue; }
                int l = at(s, x == 0 ? cols - 2 : x - 1, y), r = at(s, x == cols - 1 ? 1 : x + 1, y);
                int b = at(s, x, y - 1), t = at(s, x, y + 1);
                float ax = v[r] - v[l], ay = v[r+1] - v[l+1], az = v[r+2] - v[l+2];
                float bx = v[t] - v[b], by = v[t+1] - v[b+1], bz = v[t+2] - v[b+2];
                float nx = ay*bz - az*by, ny = az*bx - ax*bz, nz = ax*by - ay*bx;
                float len = (float) sqrt(nx*nx + ny*ny + nz*nz);
                v[i+3] = nx / len; v[i+4] = ny / len; v[i+5] = nz / len;
            }
        }

        Mesh upload() {
            int[] id = new int[3];
            glGenVertexArrays(1, id, 0);
            glGenBuffers(2, id, 1);
            vao = id[0]; count = ix.length;
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, id[1]);
            glBufferData(GL_ARRAY_BUFFER, v.length * 4, ByteBuffer.allocateDirect(v.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer().put(v).flip(), GL_STATIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, id[2]);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, count * 2, ByteBuffer.allocateDirect(count * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer().put(ix).flip(), GL_STATIC_DRAW);
            for (int i = 0; i < 3; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i, i == 2 ? 2 : 3, GL_FLOAT, false, 32, i * 12);
            }
            glBindVertexArray(0);
            return this;
        }

        void draw(int partUniform, int piece) {
            glUniform1i(partUniform, piece);
            glBindVertexArray(vao);
            glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, 0);
        }
    }

    /** Glass shell (sheet 0) and two eyes (sheets 1 and 2). */
    private static Mesh makeBody(int kind) {
        Mesh m = new Mesh(128, 40, 3);
        double cx = -.17, cy = .155;
        for (int i = 0; i <= 128; i++) {
            double lon = 2 * PI * i / 128, co = cos(lon), si = sin(lon);
            double edge = kind == ORB ? .82
                : kind == SQUIRCLE ? .76 * pow(pow(co, 4) + pow(si, 4), -.25)
                : .72 + .3 * pow(max(0, si), 6);
            double dx = edge * co, dy = edge * si;
            for (int j = 0; j <= 40; j++) {
                double lat = PI * (j / 40. - .5), z = sin(lat), r = cos(lat);
                double depth = .5 + (.22 - .18 * (dx*dx + dy*dy)) * r*r;
                m.point(0, i, j, cx + dx*r, cy + dy*r, depth * z, 0, 0);
                double x = co * r, y = si * r;
                for (int eye = 1; eye <= 2; eye++) {
                    m.point(eye, i, j, cx + (eye == 1 ? -.185 : .185) + x * .087,
                        cy + y * .137, .49 + z * .06, eye, x);
                }
            }
        }
        for (int s = 0; s < 3; s++) m.normals(s);
        return m;
    }

    /** Each stroke is {type, radius, numbers...}: 0 line, 1 curve, 2 oval. */
    private static final double[][][] LOGOS = {
        {{0,.065, -.24,-.3, -.24,.3}, {1,.065, .2,.3, -.36,0, .2,-.3}, {0,.075, .21,0, .211,0}},
        {{2,.035, .38,.38,0}, {0,.032, -.22,-.06, -.22,.06}, {0,.032, -.11,-.14, -.11,.14},
            {0,.032, 0,-.23, 0,.23}, {0,.032, .11,-.14, .11,.14}, {0,.032, .22,-.06, .22,.06}},
        {{0,.052, -.14,-.21, -.14,.21}, {1,.052, .15,.21, -.23,0, .15,-.21},
            {2,.022, .44,.17,.45}, {0,.055, .396,.191, .397,.191}}
    };

    private static double[] along(double[] s, double t) {
        if (s[0] == 0) return new double[]{s[2] + (s[4] - s[2])*t, s[3] + (s[5] - s[3])*t};
        if (s[0] == 1) {
            double u = 1 - t;
            return new double[]{u*u*s[2] + 2*u*t*s[4] + t*t*s[6], u*u*s[3] + 2*u*t*s[5] + t*t*s[7]};
        }
        double x = s[2] * cos(2*PI*t), y = s[3] * sin(2*PI*t);
        return new double[]{x*cos(s[4]) - y*sin(s[4]), x*sin(s[4]) + y*cos(s[4])};
    }

    /** Rounded tubes swept along each stroke. */
    private static Mesh makeLogo(int which) {
        double[][] strokes = LOGOS[which];
        int n = 48, sides = 16;
        Mesh m = new Mesh(sides, n + 7, strokes.length);
        for (int s = 0; s < strokes.length; s++) for (int j = 0; j < n + 8; j++) {
            int k = max(0, min(n - 1, j - 4));
            double[] p = along(strokes[s], k / (n - 1.));
            double[] before = along(strokes[s], max(0, k - 1) / (n - 1.));
            double[] after = along(strokes[s], min(n - 1, k + 1) / (n - 1.));
            double angle = atan2(after[1] - before[1], after[0] - before[0]);
            double cap = (min(0, j - 4) + max(0, j - n - 3)) / 4. * PI / 2;
            double r = strokes[s][1];
            for (int i = 0; i <= sides; i++) {
                double b = 2 * PI * i / sides, out = cos(b) * cos(cap), al = sin(cap);
                double nx = sin(angle)*out + cos(angle)*al, ny = -cos(angle)*out + sin(angle)*al;
                double nz = -sin(b) * cos(cap);
                m.point(s, i, j, p[0] - .055 + r*nx, p[1] - .42 + r*ny, r*nz, 0, 0);
                int o = m.at(s, i, j);
                m.v[o+3] = (float) nx; m.v[o+4] = (float) ny; m.v[o+5] = (float) nz;
            }
        }
        return m;
    }
}
