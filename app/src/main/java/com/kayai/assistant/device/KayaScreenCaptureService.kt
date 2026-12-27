package com.kayai.assistant.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.content.pm.ServiceInfo

/**
 * Owns the user-approved MediaProjection session.
 * Android 14+ requires a foreground service of type mediaProjection before
 * getMediaProjection() and requires an explicit ongoing notification.
 */
class KayaScreenCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            KayaScreenCapture.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = intent?.let { readResultData(it) }
        if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("KayaAI screen access")
            .setContentText("Screen sharing is active. Stop it from KayaAI settings.")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        return try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                stopSelf(startId)
                START_NOT_STICKY
            } else {
                KayaScreenCapture.setProjection(projection)
                START_NOT_STICKY
            }
        } catch (failure: SecurityException) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            START_NOT_STICKY
        } catch (failure: RuntimeException) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            START_NOT_STICKY
        }
    }

    @Suppress("DEPRECATION")
    private fun readResultData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "KayaAI screen sharing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Visible notification while KayaAI can inspect the shared screen."
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        KayaScreenCapture.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.kayai.assistant.action.START_SCREEN_CAPTURE"
        const val ACTION_STOP = "com.kayai.assistant.action.STOP_SCREEN_CAPTURE"
        const val EXTRA_RESULT_CODE = "kaya_screen_result_code"
        const val EXTRA_RESULT_DATA = "kaya_screen_result_data"
        private const val CHANNEL_ID = "kaya_screen_capture"
        private const val NOTIFICATION_ID = 7402
    }
}
