package com.kayai.assistant.device

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper

/**
 * User-consented screen capture.
 *
 * One MediaProjection consent session owns one persistent VirtualDisplay. This is
 * required on Android 14+; creating a new VirtualDisplay for every screenshot
 * invalidates the projection token and throws SecurityException.
 */
object KayaScreenCapture {
    private val lock = Any()

    @Volatile private var activeProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureWidth = 0
    private var captureHeight = 0

    fun setProjection(projection: MediaProjection?) {
        stop()
        if (projection == null) return

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                synchronized(lock) {
                    releaseDisplayLocked()
                    activeProjection = null
                    projectionCallback = null
                }
            }
        }
        synchronized(lock) {
            activeProjection = projection
            projectionCallback = callback
            // Android 14+ requires this callback before createVirtualDisplay().
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        }
    }

    /**
     * Captures a fresh frame from the existing virtual display. This method is
     * synchronous for compatibility with the action engine; callers should run it
     * off the main thread.
     */
    fun captureFrame(context: Context): ByteArray? {
        val reader = synchronized(lock) {
            val projection = activeProjection ?: return null
            if (virtualDisplay == null || imageReader == null) {
                val metrics = context.resources.displayMetrics
                val width = metrics.widthPixels.coerceAtMost(1280).coerceAtLeast(1)
                val scale = width.toFloat() / metrics.widthPixels.coerceAtLeast(1)
                val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
                val newReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
                val newDisplay = try {
                    projection.createVirtualDisplay(
                        "KayaScreenCapture",
                        width,
                        height,
                        metrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        newReader.surface,
                        null,
                        null
                    )
                } catch (failure: RuntimeException) {
                    newReader.close()
                    return null
                }
                if (newDisplay == null) {
                    newReader.close()
                    return null
                }
                imageReader = newReader
                virtualDisplay = newDisplay
                captureWidth = width
                captureHeight = height
            }
            imageReader
        } ?: return null

        // Let the persistent virtual display deliver a new frame. Do not create
        // another display or consume the projection token a second time.
        try {
            Thread.sleep(120)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }

        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return null
        return image.use {
            val plane = it.planes.firstOrNull() ?: return null
            val pixelStride = plane.pixelStride.coerceAtLeast(1)
            val paddedWidth = (plane.rowStride / pixelStride).coerceAtLeast(captureWidth)
            val paddedBitmap = Bitmap.createBitmap(paddedWidth, captureHeight, Bitmap.Config.ARGB_8888)
            try {
                paddedBitmap.copyPixelsFromBuffer(plane.buffer)
                val bitmap = if (paddedWidth == captureWidth) {
                    paddedBitmap
                } else {
                    Bitmap.createBitmap(paddedBitmap, 0, 0, captureWidth, captureHeight).also {
                        paddedBitmap.recycle()
                    }
                }
                try {
                    val output = java.io.ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 72, output)
                    output.toByteArray()
                } finally {
                    bitmap.recycle()
                }
            } catch (failure: RuntimeException) {
                if (!paddedBitmap.isRecycled) paddedBitmap.recycle()
                null
            }
        }
    }

    private fun releaseDisplayLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        captureWidth = 0
        captureHeight = 0
    }

    fun stop() {
        val projection = synchronized(lock) {
            val current = activeProjection
            val callback = projectionCallback
            releaseDisplayLocked()
            activeProjection = null
            projectionCallback = null
            if (current != null && callback != null) {
                runCatching { current.unregisterCallback(callback) }
            }
            current
        }
        runCatching { projection?.stop() }
    }

    /**
     * Captures a single privacy-safe frame using the best available consented source:
     * 1) Active MediaProjection virtual display, if running.
     * 2) Android 11+ AccessibilityService.takeScreenshot fallback (no extra prompt).
     */
    /** True while the user's consented MediaProjection session is live. */
    fun isSessionActive(): Boolean = synchronized(lock) { activeProjection != null }

    fun captureBestFrame(context: Context): ByteArray? {
        // Session-scoped: only capture during an active user-approved task or an
        // explicitly consented MediaProjection session (e.g. Agent Dashboard preview).
        val taskActive = com.kayai.assistant.ai.KayaScreenTaskState.snapshot().isActive
        if (!taskActive && !isSessionActive()) return null
        val svc = com.kayai.assistant.KayAiAccessibilityService.instance
        val pkg = svc?.currentPackageName.orEmpty()
        if (pkg.isNotBlank() && isSensitivePackage(pkg)) return null
        captureFrame(context)?.let { return it }
        return runCatching { svc?.captureScreenshotJpeg() }.getOrNull()
    }

    private val blockedTerms = listOf("bank", "pay", "wallet", "upi", "otp", "password", "authenticator")

    fun isSensitivePackage(packageName: String): Boolean =
        blockedTerms.any { it in packageName.lowercase() }

    fun requestIntent(context: Context): Intent {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.createScreenCaptureIntent()
    }
}
