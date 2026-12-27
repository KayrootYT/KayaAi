package com.kayai.assistant.device

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager

/**
 * Starts Android's system-owned screen-capture consent flow.
 * Kaya never starts hidden capture: Android always shows the sharing prompt.
 */
object KayaScreenCapture {
    private val blockedTerms = listOf("bank", "pay", "wallet", "upi", "otp", "password", "authenticator")

    fun isSensitivePackage(packageName: String): Boolean =
        blockedTerms.any { it in packageName.lowercase() }

    fun requestIntent(context: Context): Intent {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.createScreenCaptureIntent()
    }
}
