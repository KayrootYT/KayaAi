package com.kayai.assistant.reminders

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.io.File

/** Alarm ki ringtone aur vibration settings. Custom tone app ke andar copy hoti hai. */
object AlarmSettings {
    private const val PREFS = "kayai_alarm_settings"
    private const val MAX_BYTES = 15L * 1024 * 1024

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun toneFile(context: Context) = File(context.filesDir, "alarm_tone")

    fun soundOn(context: Context) = prefs(context).getBoolean("sound", true)
    fun vibrateOn(context: Context) = prefs(context).getBoolean("vibrate", true)
    fun setSound(context: Context, on: Boolean) = prefs(context).edit().putBoolean("sound", on).apply()
    fun setVibrate(context: Context, on: Boolean) = prefs(context).edit().putBoolean("vibrate", on).apply()

    fun customTone(context: Context): File? = toneFile(context).takeIf { it.exists() }
    fun toneName(context: Context): String =
        if (customTone(context) == null) "Default alarm tone" else prefs(context).getString("name", "Meri ringtone")!!

    fun useDefault(context: Context) {
        toneFile(context).delete()
        prefs(context).edit().remove("name").apply()
    }

    /** IO thread par call karein. File play na ho sake ya badi ho to false. */
    fun importTone(context: Context, uri: Uri, name: String): Boolean {
        val temp = File(context.filesDir, "alarm_tone.tmp")
        return runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= MAX_BYTES)
                        output.write(buffer, 0, n)
                    }
                }
            }
            MediaPlayer().apply { try { setDataSource(temp.path); prepare() } finally { release() } }
            check(temp.renameTo(toneFile(context)))
            prefs(context).edit().putString("name", name.take(60)).apply()
        }.onFailure { temp.delete() }.isSuccess
    }
}

/** Alarm bajne par sound + vibration chalata hai, jab tak Stop/Snooze na dabe (max 2 minute). */
class AlarmRingService : Service() {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Alarm"
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_SNOOZE -> {
                runCatching { ReminderScheduler.schedule(this, title, System.currentTimeMillis() + 5 * 60_000L) }
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startInForeground(title)
        stopRinging()
        if (AlarmSettings.soundOn(this)) startSound()
        if (AlarmSettings.vibrateOn(this)) {
            @Suppress("DEPRECATION")
            vibrator = (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).also {
                val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0)
                it.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
        }
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            // Koi na uthe to missed-alarm notification chhod dete hain.
            ReminderScheduler.showNotification(this, MISSED_ID, "Missed: $title")
            stopSelf()
        }, 2 * 60_000L)
        return START_NOT_STICKY
    }

    private fun startSound() {
        val fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        fun play(source: Uri): MediaPlayer? {
            val mp = MediaPlayer()
            return runCatching {
                mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                mp.setDataSource(this, source)
                mp.isLooping = true
                mp.prepare()
                mp.start()
                mp
            }.onFailure { mp.release() }.getOrNull()
        }
        player = AlarmSettings.customTone(this)?.let { play(Uri.fromFile(it)) } ?: fallback?.let { play(it) }
    }

    private fun startInForeground(title: String) {
        val manager = getSystemService(NotificationManager::class.java)
        // Channel silent hai, awaaz service khud bajati hai.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "KayaAi alarm", NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null) }
        )
        fun action(name: String, code: Int) = PendingIntent.getService(
            this, code,
            Intent(this, AlarmRingService::class.java).setAction(name).putExtra(EXTRA_TITLE, title),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val screen = PendingIntent.getActivity(
            this, 3,
            Intent(this, AlarmRingActivity::class.java).putExtra(EXTRA_TITLE, title),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("KayaAi alarm")
            .setContentText(title)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .addAction(0, "Stop", action(ACTION_STOP, 1))
            .addAction(0, "Snooze 5 min", action(ACTION_SNOOZE, 2))
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun stopRinging() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        vibrator?.cancel()
        vibrator = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopRinging()
        sendBroadcast(Intent(ACTION_DONE).setPackage(packageName))
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val ACTION_STOP = "com.kayai.assistant.ALARM_STOP"
        const val ACTION_SNOOZE = "com.kayai.assistant.ALARM_SNOOZE"
        const val ACTION_DONE = "com.kayai.assistant.ALARM_DONE"
        private const val CHANNEL = "kayai_alarm_ring"
        private const val NOTIFICATION_ID = 7421
        private const val MISSED_ID = 7422
    }
}

/** Lock screen par sirf Stop aur Snooze dikhata hai. */
class AlarmRingActivity : Activity() {
    private val done = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        androidx.core.content.ContextCompat.registerReceiver(
            this, done, android.content.IntentFilter(AlarmRingService.ACTION_DONE),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val title = intent.getStringExtra(AlarmRingService.EXTRA_TITLE) ?: "Alarm"
        fun button(label: String, action: String) = Button(this).apply {
            text = label
            textSize = 20f
            setOnClickListener {
                startService(
                    Intent(context, AlarmRingService::class.java).setAction(action)
                        .putExtra(AlarmRingService.EXTRA_TITLE, title)
                )
                finish()
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            setBackgroundColor(0xFF0C0B10.toInt())
            addView(TextView(context).apply {
                text = "⏰\n$title"
                textSize = 30f
                gravity = Gravity.CENTER
                setTextColor(0xFFE6C76E.toInt())
                setPadding(0, 0, 0, 64)
            })
            addView(button("Stop", AlarmRingService.ACTION_STOP))
            addView(button("Snooze 5 min", AlarmRingService.ACTION_SNOOZE))
        })
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(done) }
        super.onDestroy()
    }
}
