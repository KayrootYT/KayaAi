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

/**
 * Starts Android's system-owned screen-capture consent flow.
 * Kaya never starts hidden capture: Android always shows the sharing prompt.
 */
object KayaScreenCapture {
    @Volatile private var activeProjection: MediaProjection? = null

    fun setProjection(projection: MediaProjection?) {
        if (activeProjection !== projection) runCatching { activeProjection?.stop() }
        activeProjection = projection
    }

    fun captureFrame(context: Context): ByteArray? {
        val projection = activeProjection ?: return null
        val display = context.resources.displayMetrics
        val width = display.widthPixels.coerceAtMost(1280)
        val densityScale = width.toFloat() / display.widthPixels
        val height = (display.heightPixels * densityScale).toInt().coerceAtLeast(1)
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        var virtualDisplay: VirtualDisplay? = null
        return try {
            virtualDisplay = projection.createVirtualDisplay(
                "KayaScreenCapture", width, height, display.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, null
            )
            Thread.sleep(120)
            val image = reader.acquireLatestImage() ?: return null
            image.use {
                val plane = it.planes.firstOrNull() ?: return null
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(plane.buffer)
                val out = java.io.ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 72, out)
                bitmap.recycle()
                out.toByteArray()
            }
        } finally {
            runCatching { virtualDisplay?.release() }
            runCatching { reader.close() }
        }
    }

    fun stop() {
        runCatching { activeProjection?.stop() }
        activeProjection = null
    }

    private val blockedTerms = listOf("bank", "pay", "wallet", "upi", "otp", "password", "authenticator")

    fun isSensitivePackage(packageName: String): Boolean =
        blockedTerms.any { it in packageName.lowercase() }

    fun requestIntent(context: Context): Intent {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.createScreenCaptureIntent()
    }
}
