package com.kayai.assistant

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.net.Uri
import android.content.pm.PackageManager
internal data class PhoneCommandResult(
    val handled: Boolean,
    val message: String,
    val opened: Boolean = false
)

/** Routes explicit spoken/text commands to safe Android launch intents only. */
internal object PhoneActionDispatcher {
    fun execute(context: Context, command: String): PhoneCommandResult {
        LocalSkills.run(context, command)?.let { return PhoneCommandResult(true, it) }
        val normalized = command.lowercase().trim().replace(Regex("[.!?,]+$"), "").replace(Regex("\\s+"), " ")
        val relativeReminder = Regex("^(?:remind me in|reminder in)\\s+(\\d{1,4})\\s+(minutes?|mins?|hours?|hrs?)\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE).matchEntire(normalized)
        if (relativeReminder != null) {
            val amount = relativeReminder.groupValues[1].toLongOrNull() ?: 0L
            val unit = relativeReminder.groupValues[2].lowercase()
            val title = relativeReminder.groupValues[3].trim()
            val millis = if (unit.startsWith("h")) amount * 3_600_000L else amount * 60_000L
            if (amount !in 1..10080 || title.isBlank()) return PhoneCommandResult(true, "Tell me a reminder time between 1 minute and 7 days, and what I should remind you about.")
            return runCatching {
                com.kayai.assistant.reminders.ReminderScheduler.schedule(context, title, System.currentTimeMillis() + millis)
                PhoneCommandResult(true, "Reminder saved: $title.")
            }.getOrElse { PhoneCommandResult(true, it.message ?: "Could not save reminder.") }
        }

        val alarmTime = Regex("^(?:set )?alarm (?:for|at) (\\d{1,2}):(\\d{2})$", RegexOption.IGNORE_CASE).matchEntire(normalized)
        if (alarmTime != null) {
            val hour = alarmTime.groupValues[1].toIntOrNull() ?: -1
            val minute = alarmTime.groupValues[2].toIntOrNull() ?: -1
            if (hour !in 0..23 || minute !in 0..59) return PhoneCommandResult(true, "Please say the alarm time in 24-hour HH:mm format.")
            return runCatching {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "KayAI alarm")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                PhoneCommandResult(true, "Opening the alarm app to confirm your alarm.")
            }.getOrElse { PhoneCommandResult(true, "Could not open the alarm app.") }
        }

        val callTarget = Regex("^(?:call|phone|dial)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(normalized)?.groupValues?.get(1)
        if (callTarget != null) {
            if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return PhoneCommandResult(true, "Contacts permission is required to find that person. Enable it in KayAI app permissions.")
            }
            val matches = runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    arrayOf("%$callTarget%"),
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
                )?.use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            val name = cursor.getString(0).orEmpty()
                            val number = cursor.getString(1).orEmpty()
                            if (number.isNotBlank()) add(name to number)
                        }
                    }
                }.orEmpty()
            }.getOrDefault(emptyList())
            if (matches.isEmpty()) return PhoneCommandResult(true, "I couldn't find a phone number for $callTarget in your contacts.")
            val chosen = matches.first()
            return runCatching {
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", chosen.second, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "I found ${chosen.first}. Review the number in your dialler and tap Call when ready.")
            }.getOrElse { PhoneCommandResult(true, "Could not open the phone dialler.") }
        }

        val systemIntent = when {
            normalized in listOf("call", "dialer kholo", "dialer khol do", "phone kholo", "phone khol do", "कॉल खोलो", "फोन खोलो") ->
                Intent(Intent.ACTION_DIAL)
            normalized in listOf("alarm kholo", "alarm khol do", "show alarms", "alarms kholo", "अलार्म खोलो") ->
                Intent(AlarmClock.ACTION_SHOW_ALARMS)
            normalized in listOf("open settings", "settings kholo", "settings khol do", "phone settings kholo", "फोन की सेटिंग खोलो") ->
                Intent(Settings.ACTION_SETTINGS)
            normalized in listOf("open wifi settings", "wifi settings kholo", "वाईफाई सेटिंग खोलो") ->
                Intent(Settings.ACTION_WIFI_SETTINGS)
            normalized in listOf("open bluetooth settings", "bluetooth settings kholo", "ब्लूटूथ सेटिंग खोलो") ->
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            else -> null
        }
        if (systemIntent != null) {
            return runCatching {
                systemIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(systemIntent)
                val description = when (systemIntent.action) {
                    Intent.ACTION_DIAL -> "Opening the phone dialler."
                    AlarmClock.ACTION_SHOW_ALARMS -> "Opening your alarms."
                    Settings.ACTION_WIFI_SETTINGS -> "Opening Wi-Fi settings."
                    Settings.ACTION_BLUETOOTH_SETTINGS -> "Opening Bluetooth settings."
                    else -> "Opening Android Settings."
                }
                PhoneCommandResult(true, description, true)
            }.getOrElse { PhoneCommandResult(true, "I couldn't open Android Settings: " + (it.message ?: "unavailable")) }
        }

        val apps = runCatching {
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(query, PackageManager.MATCH_ALL)
                .mapNotNull { info ->
                    val activity = info.activityInfo ?: return@mapNotNull null
                    InstalledAppTarget(info.loadLabel(context.packageManager).toString(), activity.packageName)
                }
                .distinctBy { it.packageName }
        }.getOrDefault(emptyList())
        val match = PhoneActionCommandRouter.resolve(command, apps)
        if (!match.recognized) return PhoneCommandResult(false, match.message)
        if (match.targets.isEmpty()) return PhoneCommandResult(true, match.message)
        if (match.targets.size > 1) {
            return PhoneCommandResult(true, "I found more than one matching app: " +
                match.targets.joinToString(", ") { it.label } + ". Please say the full app name.")
        }
        val target = match.targets.single()
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(target.packageName)
                ?: throw IllegalStateException("Android did not provide a launch action for " + target.label)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            PhoneCommandResult(true, "Opening " + target.label + ".", true)
        }.getOrElse { PhoneCommandResult(true, "I couldn't open " + target.label + ": " + (it.message ?: "app unavailable")) }
    }
}
