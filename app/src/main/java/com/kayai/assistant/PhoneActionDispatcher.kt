package com.kayai.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class PhoneCommandResult(
    val handled: Boolean,
    val message: String,
    val opened: Boolean = false
)

/** Routes explicit spoken/text commands (Hindi, Hinglish, English) to safe Android actions. */
internal object PhoneActionDispatcher {
    private fun normalizeDigits(text: String): String =
        text.map { ch -> if (ch in '०'..'९') ('0' + (ch - '०')) else ch }.joinToString("")

    private fun parseNaturalAlarm(normalized: String): Pair<Int, Int>? {
        val text = normalizeDigits(normalized)
        val hasAlarmWord = listOf(
            "alarm", "अलार्म", "utha dena", "utha do", "उठा देना", "उठा दो", "jagana", "जगाना"
        ).any { it in text }
        if (!hasAlarmWord) return null
        // Match 07:30, 7.30, 7 30, or "7 baje" / "7 am" / "7 pm"
        val match = Regex("(\\d{1,2})[:.](\\d{2})|(\\d{1,2})\\s*(?:baje|बजे|baj|am|pm|o'?clock)?").find(text)
            ?: return null
        val hasBajeOrClock = match.groupValues[2].isNotBlank() ||
            listOf("baje", "बजे", "baj", "am", "pm", "for ", "at ", "ka ", "subah", "सुबह", "shaam", "शाम", "raat", "रात", "savere", "सवेरे").any { it in text }
        if (!hasBajeOrClock) return null
        var hour = (match.groupValues[1].ifBlank { match.groupValues[3] }).toIntOrNull() ?: return null
        val minute = match.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: return null
        if (minute !in 0..59) return null
        val isPm = listOf("pm", "shaam", "sham", "raat", "शाम", "रात", "dopahar", "दोपहर").any { it in text }
        val isAm = listOf("am", "subah", "सुबह", "savere", "सवेरे").any { it in text }
        if (isPm && hour in 1..11) hour += 12
        else if (isAm && hour == 12) hour = 0
        if (hour !in 0..23) return null
        return hour to minute
    }

    private fun parseRelativeAlarmMinutes(normalized: String): Long? {
        val text = normalizeDigits(normalized)
        if (!listOf("alarm", "अलार्म").any { it in text }) return null
        if ("aadhe ghante" in text || "आधे घंटे" in text) return 30L
        val m = Regex("(\\d{1,4})\\s*(minutes?|mins?|min|मिनट|ghante|ghanta|hours?|hrs?|hr|घंटे|घंटा)\\s*(?:baad|ke baad|mein|me|ka|बाद|में|का)?").find(text)
            ?: return null
        val amount = m.groupValues[1].toLongOrNull() ?: return null
        val unit = m.groupValues[2].lowercase()
        val mins = if (unit.startsWith("h") || unit.startsWith("ghant") || unit.startsWith("घंट")) amount * 60L else amount
        return if (mins in 1..1440) mins else null
    }

    private fun toggleTorch(context: Context, on: Boolean): PhoneCommandResult {
        return runCatching {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return PhoneCommandResult(true, "Is phone mein flashlight available nahi mili.")
            manager.setTorchMode(cameraId, on)
            PhoneCommandResult(true, if (on) "Torch on kar di." else "Torch band kar di.", true)
        }.getOrElse {
            PhoneCommandResult(true, "Torch control nahi ho paya: ${it.message ?: "unavailable"}")
        }
    }

    private fun adjustVolume(context: Context, direction: String): PhoneCommandResult {
        return runCatching {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            when (direction) {
                "up" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    PhoneCommandResult(true, "Volume badha diya.")
                }
                "down" -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    PhoneCommandResult(true, "Volume kam kar diya.")
                }
                else -> {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    PhoneCommandResult(true, "Sound mute kar diya.")
                }
            }
        }.getOrElse { PhoneCommandResult(true, "Volume adjust nahi ho paya.") }
    }

    private fun setSystemOrFallbackAlarm(context: Context, hour: Int, minute: Int): PhoneCommandResult {
        val formatted = String.format(Locale.US, "%02d:%02d", hour, minute)
        val systemOk = runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Kaya Alarm")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
        if (systemOk) {
            return PhoneCommandResult(true, "$formatted ka alarm set kar diya hai!", true)
        }
        // Fallback: schedule a local exact reminder if the device's Clock app blocks ACTION_SET_ALARM.
        return runCatching {
            val now = java.time.ZonedDateTime.now()
            var target = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
            if (!target.isAfter(now)) target = target.plusDays(1)
            com.kayai.assistant.reminders.ReminderScheduler.schedule(
                context,
                "Alarm ($formatted)",
                target.toInstant().toEpochMilli()
            )
            PhoneCommandResult(true, "Clock app ne allow nahi kiya, isliye $formatted ka Kaya alarm reminder set kar diya hai!")
        }.getOrElse {
            PhoneCommandResult(true, "Alarm set nahi ho paya.")
        }
    }

    private fun performNav(action: Int, doneMsg: String): PhoneCommandResult {
        val service = KayAiAccessibilityService.instance
            ?: return PhoneCommandResult(true, "Iske liye Android Accessibility Settings mein KayAI ko ON karo.")
        return if (service.performGlobalAction(action)) PhoneCommandResult(true, doneMsg, true)
        else PhoneCommandResult(true, "Ye action abhi perform nahi ho paya.")
    }

    fun execute(context: Context, command: String): PhoneCommandResult {
        LocalSkills.run(context, command)?.let { return PhoneCommandResult(true, it) }
        // Direct phone/media controls (calls, SMS, WhatsApp, YouTube play) with confirmation safety.
        PhoneControl.run(context, command)?.let { return PhoneCommandResult(true, it, opened = true) }
        val normalized = normalizeDigits(command.lowercase().trim())
            .replace(Regex("[.!?।,]+$"), "")
            .replace(Regex("\\s+"), " ")

        // Strip common wake/polite prefixes for direct command parsing.
        var clean = normalized
        listOf("hey kaya ", "ok kaya ", "hi kaya ", "kaya ", "zara ", "jara ", "please ", "bhai ", "yaar ")
            .forEach { prefix -> if (clean.startsWith(prefix)) clean = clean.removePrefix(prefix).trim() }

        // Relative reminders in English & Hindi.
        val relativeReminder = Regex(
            "^(?:remind me in|reminder in)\\s+(\\d{1,4})\\s+(minutes?|mins?|hours?|hrs?)\\s+(?:to\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(clean)
        if (relativeReminder != null) {
            val amount = relativeReminder.groupValues[1].toLongOrNull() ?: 0L
            val unit = relativeReminder.groupValues[2].lowercase()
            val title = relativeReminder.groupValues[3].trim()
            val millis = if (unit.startsWith("h")) amount * 3_600_000L else amount * 60_000L
            if (amount !in 1..10080 || title.isBlank()) {
                return PhoneCommandResult(true, "1 minute se 7 din ke beech ka reminder time batao.")
            }
            return runCatching {
                com.kayai.assistant.reminders.ReminderScheduler.schedule(context, title, System.currentTimeMillis() + millis)
                PhoneCommandResult(true, "Reminder set kar diya: $title.")
            }.getOrElse { PhoneCommandResult(true, it.message ?: "Reminder save nahi hua.") }
        }

        // Relative alarms (e.g. "10 minute baad alarm laga do", "aadhe ghante ka alarm")
        val relAlarmMins = parseRelativeAlarmMinutes(clean)
        if (relAlarmMins != null) {
            val target = LocalTime.now().plusMinutes(relAlarmMins)
            return setSystemOrFallbackAlarm(context, target.hour, target.minute)
        }

        // Natural Hindi/Hinglish/English alarms (e.g. "subah 7 baje ka alarm laga do", "set alarm for 07:30", "6.30 ka alarm").
        val alarmPair = parseNaturalAlarm(clean)
        if (alarmPair != null) {
            return setSystemOrFallbackAlarm(context, alarmPair.first, alarmPair.second)
        }

        // Flashlight / Torch.
        if (clean in setOf("torch on", "torch on karo", "flashlight on", "flashlight on karo", "torch jala do", "torch jalao", "light on karo", "टॉर्च ऑन करो", "टॉर्च चालू करो", "टॉर्च जलाओ", "फ्लैशलाइट ऑन करो")) {
            return toggleTorch(context, true)
        }
        if (clean in setOf("torch off", "torch off karo", "torch band karo", "torch band", "flashlight off", "flashlight band karo", "light band karo", "टॉर्च बंद करो", "टॉर्च ऑफ करो", "फ्लैशलाइट बंद करो")) {
            return toggleTorch(context, false)
        }

        // Volume.
        if (clean in setOf("volume up", "volume badhao", "volume badha do", "awaz badhao", "awaz badha do", "sound badhao", "आवाज बढ़ाओ", "आवाज़ बढ़ाओ", "वॉल्यूम बढ़ाओ")) {
            return adjustVolume(context, "up")
        }
        if (clean in setOf("volume down", "volume kam karo", "volume kam", "awaz kam karo", "awaz kam", "sound kam karo", "आवाज कम करो", "आवाज़ कम करो", "वॉल्यूम कम करो")) {
            return adjustVolume(context, "down")
        }
        if (clean in setOf("mute", "mute karo", "sound mute", "awaz band karo", "silent karo", "म्यूट करो")) {
            return adjustVolume(context, "mute")
        }

        // Battery, Time, Date (instant local answers).
        if (listOf("battery kitni", "charge kitna", "battery percentage", "बैटरी कितनी", "चार्ज कितना").any { it in clean }) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return PhoneCommandResult(true, if (pct in 0..100) "Abhi phone mein $pct percent battery hai." else "Battery level check nahi ho paya.")
        }
        if (clean in setOf("time kya hua", "kitne baje hain", "kitna time hua", "time batao", "what time is it", "टाइम क्या हुआ", "कितने बजे हैं", "समय क्या हुआ")) {
            val now = LocalTime.now().format(DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH))
            return PhoneCommandResult(true, "Abhi $now ho rahe hain.")
        }
        if (clean in setOf("aaj date kya hai", "aaj kya tarikh hai", "date batao", "today date", "आज तारीख क्या है", "आज डेट क्या है")) {
            val today = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale("en", "IN")))
            return PhoneCommandResult(true, "Aaj $today hai.")
        }

        // Accessibility global navigation.
        when (clean) {
            "back jao", "go back", "piche jao", "बैक जाओ", "पीछे जाओ" ->
                return performNav(AccessibilityService.GLOBAL_ACTION_BACK, "Back kar diya.")
            "home jao", "go home", "home screen", "होम जाओ", "होम स्क्रीन" ->
                return performNav(AccessibilityService.GLOBAL_ACTION_HOME, "Home screen par aa gaye.")
            "recent apps", "recents kholo", "रीसेंट ऐप्स" ->
                return performNav(AccessibilityService.GLOBAL_ACTION_RECENTS, "Recent apps khol diye.")
            "notification panel kholo", "notifications dikhao", "नोटिफिकेशन खोलो" ->
                return performNav(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "Notification panel khol diya.")
            "scroll down", "neeche scroll karo", "niche scroll karo", "नीचे स्क्रॉल करो" -> {
                val svc = KayAiAccessibilityService.instance
                    ?: return PhoneCommandResult(true, "Scroll karne ke liye Accessibility Settings mein KayAI ON karo.")
                return PhoneCommandResult(true, if (svc.scrollScreen(true)) "Neeche scroll kar diya." else "Scroll nahi ho paya.")
            }
            "scroll up", "upar scroll karo", "ऊपर स्क्रॉल करो" -> {
                val svc = KayAiAccessibilityService.instance
                    ?: return PhoneCommandResult(true, "Scroll karne ke liye Accessibility Settings mein KayAI ON karo.")
                return PhoneCommandResult(true, if (svc.scrollScreen(false)) "Upar scroll kar diya." else "Scroll nahi ho paya.")
            }
        }

        // Camera shortcut.
        if (clean in setOf("camera kholo", "open camera", "camera chalu karo", "photo khicho", "कैमरा खोलो")) {
            return runCatching {
                context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "Camera khol rahi hoon.", true)
            }.getOrElse { PhoneCommandResult(true, "Camera nahi khul paya.") }
        }

        // Direct contact calling fallback.
        val callTarget = Regex("^(?:call|phone|dial)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)?.groupValues?.get(1)
        if (callTarget != null) {
            if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return PhoneCommandResult(true, "Call karne ke liye Contacts permission chahiye. App settings mein allow karo.")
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
            if (matches.isEmpty()) return PhoneCommandResult(true, "$callTarget naam ka number contacts mein nahi mila.")
            val chosen = matches.first()
            return runCatching {
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", chosen.second, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "${chosen.first} ka number dialler mein khol diya hai.", true)
            }.getOrElse { PhoneCommandResult(true, "Dialler nahi khul paya.") }
        }

        // System intents.
        val systemIntent = when {
            clean in listOf("call", "dialer kholo", "dialer khol do", "phone kholo", "phone khol do", "कॉल खोलो", "फोन खोलो") ->
                Intent(Intent.ACTION_DIAL)
            clean in listOf("alarm kholo", "alarm khol do", "show alarms", "alarms kholo", "अलार्म खोलो") ->
                Intent(AlarmClock.ACTION_SHOW_ALARMS)
            clean in listOf("open settings", "settings kholo", "settings khol do", "phone settings kholo", "फोन की सेटिंग खोलो") ->
                Intent(Settings.ACTION_SETTINGS)
            clean in listOf("open wifi settings", "wifi settings kholo", "wifi kholo", "वाईफाई सेटिंग खोलो") ->
                Intent(Settings.ACTION_WIFI_SETTINGS)
            clean in listOf("open bluetooth settings", "bluetooth settings kholo", "bluetooth kholo", "ब्लूटूथ सेटिंग खोलो") ->
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            clean in listOf("accessibility settings", "accessibility kholo", "एक्सेसिबिलिटी सेटिंग खोलो") ->
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            else -> null
        }
        if (systemIntent != null) {
            return runCatching {
                systemIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(systemIntent)
                val description = when (systemIntent.action) {
                    Intent.ACTION_DIAL -> "Phone dialler khol rahi hoon."
                    AlarmClock.ACTION_SHOW_ALARMS -> "Alarms khol rahi hoon."
                    Settings.ACTION_WIFI_SETTINGS -> "Wi-Fi settings khol rahi hoon."
                    Settings.ACTION_BLUETOOTH_SETTINGS -> "Bluetooth settings khol rahi hoon."
                    Settings.ACTION_ACCESSIBILITY_SETTINGS -> "Accessibility settings khol rahi hoon."
                    else -> "Android Settings khol rahi hoon."
                }
                PhoneCommandResult(true, description, true)
            }.getOrElse { PhoneCommandResult(true, "Settings nahi khul payi: " + (it.message ?: "unavailable")) }
        }

        // Installed app launcher matching.
        val apps = runCatching {
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.packageManager.queryIntentActivities(
                    query,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(query, PackageManager.MATCH_ALL)
            }
            resolved.mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                val label = info.loadLabel(context.packageManager).toString()
                    .replace('\u00A0', ' ')
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (label.isBlank()) return@mapNotNull null
                InstalledAppTarget(label, activity.packageName)
            }.distinctBy { it.packageName }
        }.getOrDefault(emptyList())
        val match = PhoneActionCommandRouter.resolve(clean, apps).let {
            if (it.recognized) it else PhoneActionCommandRouter.resolve(command, apps)
        }
        if (!match.recognized) return PhoneCommandResult(false, match.message)
        if (match.targets.isEmpty()) return PhoneCommandResult(true, match.message)
        if (match.targets.size > 1) {
            return PhoneCommandResult(
                true,
                "Ek se zyada apps mil gaye: " + match.targets.joinToString(", ") { it.label } + ". Poora naam bolo."
            )
        }
        val target = match.targets.single()
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(target.packageName)
                ?: throw IllegalStateException("Launch action unavailable for " + target.label)
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            PhoneCommandResult(true, "${target.label} khol rahi hoon.", true)
        }.getOrElse { PhoneCommandResult(true, "${target.label} nahi khul paya: " + (it.message ?: "app unavailable")) }
    }
}
