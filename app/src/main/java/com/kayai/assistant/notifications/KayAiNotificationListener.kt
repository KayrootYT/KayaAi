package com.kayai.assistant.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.content.Context
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

data class NotificationEvent(val appLabel: String, val packageName: String, val postedAt: Long, val category: String)

object NotificationEventStore {
    private const val PREFS = "kayai_notification_activity"
    private const val KEY = "events"
    private const val KEY_MONITORING = "monitoring_enabled"
    private const val KEY_DISABLED_CATEGORIES = "disabled_categories"
    private const val KEY_DISABLED_APPS = "disabled_apps"
    private const val MAX_EVENTS = 50
    private const val RETENTION_MS = 7L * 24L * 60L * 60L * 1_000L

    fun isMonitoringEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MONITORING, false)

    fun setMonitoringEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_MONITORING, enabled).commit()
    }

    fun isCategoryEnabled(context: Context, category: String): Boolean =
        category !in context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_DISABLED_CATEGORIES, emptySet()).orEmpty()

    fun setCategoryEnabled(context: Context, category: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val disabled = prefs.getStringSet(KEY_DISABLED_CATEGORIES, emptySet()).orEmpty().toMutableSet()
        if (enabled) disabled.remove(category) else disabled.add(category)
        prefs.edit().putStringSet(KEY_DISABLED_CATEGORIES, disabled).commit()
    }

    fun isAppEnabled(context: Context, packageName: String): Boolean =
        packageName !in context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_DISABLED_APPS, emptySet()).orEmpty()

    fun setAppEnabled(context: Context, packageName: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val disabled = prefs.getStringSet(KEY_DISABLED_APPS, emptySet()).orEmpty().toMutableSet()
        if (enabled) disabled.remove(packageName) else disabled.add(packageName)
        prefs.edit().putStringSet(KEY_DISABLED_APPS, disabled).commit()
    }

    @Synchronized
    fun record(context: Context, packageName: String, category: String, postedAt: Long) {
        if (packageName.isBlank() || category.isBlank()) return
        if (!KayaNotificationTrackingPolicy.shouldRecord(
                monitoringEnabled = isMonitoringEnabled(context),
                notificationAccessEnabled = isAccessEnabled(context),
                categoryEnabled = isCategoryEnabled(context, category),
                appEnabled = isAppEnabled(context, packageName),
            )) return

        val current = allRaw(context).toMutableList()
        current.removeAll { it.optLong("at", 0L) < postedAt - RETENTION_MS }
        current.add(0, JSONObject().put("package", packageName.take(180))
            .put("category", category.take(40)).put("at", postedAt))
        val array = JSONArray()
        current.take(MAX_EVENTS).forEach(array::put)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).commit()
    }

    fun all(context: Context): List<NotificationEvent> = allRaw(context).mapNotNull { item ->
        val packageName = item.optString("package").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val label = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
        NotificationEvent(label, packageName, item.optLong("at"), item.optString("category", "notification"))
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).commit()
    }

    fun isAccessEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val expected = context.packageName + "/" + KayAiNotificationListener::class.java.name
        return enabled.split(':').any { it.equals(expected, true) }
    }

    private fun allRaw(context: Context): List<JSONObject> = runCatching {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }.getOrDefault(emptyList())
}

/**
 * Privacy-first notification observer. Only package, category and post time
 * are stored; notification text, OTPs, images and action payloads are ignored.
 */
class KayAiNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        val category = when (notification.category) {
            Notification.CATEGORY_CALL -> "call"
            Notification.CATEGORY_MESSAGE -> "message"
            Notification.CATEGORY_EMAIL -> "email"
            Notification.CATEGORY_ALARM -> "alarm"
            Notification.CATEGORY_EVENT -> "event"
            else -> "notification"
        }
        NotificationEventStore.record(applicationContext, sbn.packageName, category, sbn.postTime)
    }
}
