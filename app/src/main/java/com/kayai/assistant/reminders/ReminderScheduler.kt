package com.kayai.assistant.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

data class LocalReminder(val id:Int,val title:String,val triggerAt:Long)

object ReminderScheduler {
    private const val PREFS = "kayai_local_reminders"
    private const val KEY = "items"
    private const val CHANNEL = "kayai_reminders"

    fun all(context:Context):List<LocalReminder> = read(context).filter { it.triggerAt > System.currentTimeMillis() }

    @Synchronized
    fun schedule(context:Context,title:String,triggerAt:Long):LocalReminder {
        require(title.isNotBlank()) { "Reminder title is required." }
        require(triggerAt > System.currentTimeMillis()) { "Reminder time must be in the future." }
        val prefs = context.getSharedPreferences(PREFS, 0)
        var id = prefs.getInt("next_id", 1).coerceAtLeast(1)
        val used = read(context).map { it.id }.toSet()
        while (id in used || id == 0) id = if (id == Int.MAX_VALUE) 1 else id + 1
        prefs.edit().putInt("next_id", if (id == Int.MAX_VALUE) 1 else id + 1).commit()
        val reminder=LocalReminder(id,title.take(120),triggerAt)
        val items=read(context).filterNot { it.id==id }.toMutableList().apply { add(reminder) }
        write(context,items)
        setAlarm(context,reminder)
        return reminder
    }

    @Synchronized
    fun cancel(context:Context,id:Int) {
        val intent=Intent(context,ReminderReceiver::class.java).putExtra("id",id)
        val pending=PendingIntent.getBroadcast(context,id,intent,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        pending?.let { (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(it);it.cancel() }
        write(context,read(context).filterNot { it.id==id })
    }

    @Synchronized
    fun rescheduleAll(context:Context) {
        read(context).filter { it.triggerAt > System.currentTimeMillis() }.forEach { setAlarm(context,it) }
        write(context,read(context).filter { it.triggerAt > System.currentTimeMillis() })
    }

    private fun setAlarm(context:Context,item:LocalReminder) {
        val intent=Intent(context,ReminderReceiver::class.java).putExtra("id",item.id).putExtra("title",item.title)
        val pending=PendingIntent.getBroadcast(context,item.id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarms=context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val show=PendingIntent.getActivity(context,0,Intent(context,com.kayai.assistant.MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        try {
            // setAlarmClock Doze mein bhi time par bajta hai.
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(item.triggerAt,show),pending)
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, pending)
        }
    }

    @Synchronized
    internal fun removeFired(context:Context,id:Int) = write(context,read(context).filterNot { it.id==id })

    private fun read(context:Context):List<LocalReminder> = runCatching {
        val array=JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]").orEmpty())
        (0 until array.length()).map { i -> array.getJSONObject(i).let { LocalReminder(it.getInt("id"),it.getString("title"),it.getLong("at")) } }
    }.getOrDefault(emptyList())

    private fun write(context:Context,items:List<LocalReminder>) {
        val array=JSONArray()
        items.forEach { array.put(JSONObject().put("id",it.id).put("title",it.title).put("at",it.triggerAt)) }
        context.getSharedPreferences(PREFS,0).edit().putString(KEY,array.toString()).commit()
    }

    internal fun showNotification(context:Context,id:Int,title:String) {
        val manager=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(NotificationChannel(CHANNEL,"KayAI reminders",NotificationManager.IMPORTANCE_HIGH))
        val open=PendingIntent.getActivity(context,0,Intent(context,com.kayai.assistant.MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(context,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("KayAI reminder")
            .setContentText(title).setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setAutoCancel(true).setContentIntent(open).build()
        manager.notify(id,notification)
    }
}

class ReminderReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val id=intent.getIntExtra("id",0)
        val title=intent.getStringExtra("title") ?: "Reminder"
        if(id!=0) {
            ReminderScheduler.removeFired(context,id)
            // Daily digest sirf notification; alarm aur reminder ring karte hain.
            val rang = !title.startsWith(com.kayai.assistant.LocalSkills.DIGEST) && runCatching {
                androidx.core.content.ContextCompat.startForegroundService(context,
                    Intent(context,AlarmRingService::class.java).putExtra(AlarmRingService.EXTRA_TITLE,title))
            }.isSuccess
            if(!rang) ReminderScheduler.showNotification(context,id,title)
            if(title.startsWith(com.kayai.assistant.LocalSkills.DIGEST)) {
                Regex("(\\d{1,2}):00").find(title)?.let { runCatching { com.kayai.assistant.LocalSkills.scheduleDigest(context,it.groupValues[1].toInt()) } }
            }
        }
    }
}

class ReminderBootReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action==Intent.ACTION_BOOT_COMPLETED) ReminderScheduler.rescheduleAll(context)
    }
}
