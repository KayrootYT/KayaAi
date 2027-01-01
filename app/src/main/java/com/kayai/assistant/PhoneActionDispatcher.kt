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
import com.kayai.assistant.camera.KayaCameraActivity
import com.kayai.assistant.camera.KayaLiveVideoActivity
import com.kayai.assistant.device.KayaBankingApps
import com.kayai.assistant.device.KayaDeviceCommands
import com.kayai.assistant.device.KayaDeviceController
import com.kayai.assistant.device.KayaInstalledAppsScanner
import com.kayai.assistant.device.KayaPaymentConfirmActivity

internal data class PhoneCommandResult(
    val handled: Boolean,
    val message: String,
    val opened: Boolean = false,
    /** False when the opened screen (Agent Room) speaks the answer itself. */
    val speakReply: Boolean = true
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

    /** Extracts payload for "share <text>" / "share kar <text>" / "शेयर <text>". */
    internal fun parseShareText(command: String): String? {
        val m = Regex("""^(?:share|शेयर)\s*(?:kar|karo|kar do|this|text)?\s*(.*)$""", RegexOption.IGNORE_CASE)
            .matchEntire(command.trim()) ?: return null
        return m.groupValues[1].trim()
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
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
        if (systemOk) {
            // Some Clock apps still bring their UI forward despite EXTRA_SKIP_UI.
            // Return to the previous screen so Kaya never "opens the phone and leaves it there".
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val pkg = com.kayai.assistant.KayAiAccessibilityService.instance?.currentPackageName.orEmpty()
                if (pkg.contains("deskclock", true) || pkg.contains("clock", true)) {
                    runCatching {
                        com.kayai.assistant.KayAiAccessibilityService.instance?.runGlobalAction(
                            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                        )
                    }
                }
            }, 900L)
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
        return if (service.runGlobalAction(action)) PhoneCommandResult(true, doneMsg, true)
        else PhoneCommandResult(true, "Ye action abhi perform nahi ho paya.")
    }

    fun execute(context: Context, command: String): PhoneCommandResult {
        // Process pending phone confirmations before any other command router.
        // Otherwise LocalSkills could consume a new command and leave an old SMS/WhatsApp
        // approval alive, allowing a later unrelated "haan" to send the stale message.
        PhoneControl.run(context, command)?.let { return PhoneCommandResult(true, it, opened = true) }
        LocalSkills.run(context, command)?.let { return PhoneCommandResult(true, it) }
        val normalized = normalizeDigits(command.lowercase().trim())
            .replace(Regex("[.!?।,]+$"), "")
            .replace(Regex("\\s+"), " ")

        // Strip common wake/polite prefixes for direct command parsing.
        var clean = normalized
        listOf("hey kaya ", "ok kaya ", "hi kaya ", "kaya ", "zara ", "jara ", "please ", "bhai ", "yaar ")
            .forEach { prefix -> if (clean.startsWith(prefix)) clean = clean.removePrefix(prefix).trim() }

        // Deterministic video-style food ordering director (screen-driven, no LLM per step).
        if (com.kayai.assistant.ai.KayaTaskDirector.isFoodOrder(clean)) {
            com.kayai.assistant.ai.KayaTaskDirector.runFoodOrder(context, clean)?.let { return it }
        }

        // ---- Instant conversational self-check (no network/AI call) ----
        if (listOf("sun pa rahi ho", "sun rahi ho", "kya sun pa rahi", "can you hear me", "hello kaya", "namaste kaya").any { it in clean }) {
            return PhoneCommandResult(true, "Haan, main sun rahi hoon. Bolo, kya karna hai?")
        }

        // ---- Payment safety guard (Module 19): never ask for or handle secrets/payments ----
        if (KayaDeviceCommands.isPaymentSecretRequest(clean)) {
            return PhoneCommandResult(
                true,
                "Ruko — PIN, OTP, CVV ya password main kabhi nahi maangungi, aur paise bhi main khud nahi bhejungi. " +
                    "Payment sirf official bank/UPI app mein tum khud confirm karo. Kisi ko bhi PIN/OTP mat batao."
            )
        }
        KayaDeviceCommands.parseUpiPayment(clean)?.let { payment ->
            return runCatching {
                val intent = Intent(context, KayaPaymentConfirmActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(KayaPaymentConfirmActivity.EXTRA_UPI_ID, payment.upiId)
                    putExtra(KayaPaymentConfirmActivity.EXTRA_AMOUNT, payment.amountRupees)
                    putExtra(KayaPaymentConfirmActivity.EXTRA_PAYEE, payment.payeeName.orEmpty())
                }
                context.startActivity(intent)
                PhoneCommandResult(
                    true,
                    "Payment summary khol di hai: ${payment.payeeName ?: "paane wala"} ko ₹${payment.amountRupees}. " +
                        "Official app mein naam, UPI ID aur amount khud check karke hi confirm karna — main khud payment nahi bhejungi.",
                    opened = true,
                )
            }.getOrElse { PhoneCommandResult(true, "Payment summary nahi khul payi: ${it.message}") }
        }

        // ---- Agent Room: multi-agent task room ----
        if ("agent room" in clean || "agents chalao" in clean || "multi agent" in clean) {
            return runCatching {
                context.startActivity(Intent(context, com.kayai.assistant.agent.KayaAgentRoomActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "Agent Room khol rahi hoon — wahan har agent ka kaam live dikhega.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Agent Room nahi khul paya: ${it.message}") }
        }

        // ---- Camera / live video (explicit user session only, visible indicator in screen) ----
        if ("live video" in clean || "video baat karo" in clean || "video call" in clean || "mujhe dekho" in clean) {
            return runCatching {
                context.startActivity(Intent(context, KayaLiveVideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "Live video khol rahi hoon — camera sirf is session mein chalega.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Live video nahi khul paya: ${it.message}") }
        }
        if ("selfie" in clean) {
            return runCatching {
                context.startActivity(Intent(context, KayaCameraActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(KayaCameraActivity.EXTRA_FRONT, true)
                })
                PhoneCommandResult(true, "Selfie camera khol rahi hoon.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Camera nahi khul paya: ${it.message}") }
        }
        if ("video recording" in clean || "recording start" in clean) {
            return runCatching {
                context.startActivity(Intent(context, KayaCameraActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(KayaCameraActivity.EXTRA_FRONT, false)
                    putExtra(KayaCameraActivity.EXTRA_RECORD, true)
                })
                PhoneCommandResult(true, "Video recording screen khol rahi hoon — recording wahan se shuru hogi.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Camera nahi khul paya: ${it.message}") }
        }
        if ("camera kholo" in clean || "back camera" in clean || "front camera" in clean) {
            val front = "front" in clean || "selfie" in clean
            return runCatching {
                context.startActivity(Intent(context, KayaCameraActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(KayaCameraActivity.EXTRA_FRONT, front)
                })
                PhoneCommandResult(true, "Camera khol rahi hoon.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Camera nahi khul paya: ${it.message}") }
        }

        // ---- Device dashboard / health / storage ----
        if (listOf("device health", "phone ki jaankari", "phone ki jankari", "device dashboard", "health dikhao", "phone health").any { it in clean }) {
            return runCatching {
                context.startActivity(Intent(context, com.kayai.assistant.device.KayaDeviceDashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "Device health dashboard khol rahi hoon — battery, storage, RAM sab wahin dikhega.", opened = true)
            }.getOrElse { PhoneCommandResult(true, "Dashboard nahi khul paya: ${it.message}") }
        }
        if ("storage" in clean && listOf("kitna", "bacha", "available", "free", "batao").any { it in clean }) {
            return runCatching {
                val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
                val freeMb = stat.availableBlocksLong * stat.blockSizeLong / (1024 * 1024)
                val totalMb = stat.blockSizeLong * stat.blockCountLong / (1024 * 1024)
                PhoneCommandResult(true, "Phone mein takreeban $freeMb MB jagah bachi hai (kul $totalMb MB internal storage).")
            }.getOrElse { PhoneCommandResult(true, "Storage jaankari nahi mil payi.") }
        }

        // ---- Banking / payment apps (open only — never transact) ----
        val bankingQuery = KayaDeviceCommands.bankingOpenQuery(clean)
        val namedBankingApp = listOf("phonepe", "paytm", "google pay", "gpay", "bhim", "amazon pay").firstOrNull { it in clean }
        if (bankingQuery != null || namedBankingApp != null) {
            val banking = runCatching { KayaInstalledAppsScanner.scan(context, bankOnly = true) }.getOrDefault(emptyList())
            val wanted = namedBankingApp
            val match = if (wanted != null) {
                banking.firstOrNull { app ->
                    val hay = (app.label + " " + app.packageName).lowercase(Locale.ROOT)
                    wanted.split(" ").all { it in hay } || wanted in hay
                }
            } else null
            return when {
                match != null -> {
                    val opened = KayaInstalledAppsScanner.launchApp(context, match.packageName)
                    PhoneCommandResult(
                        true,
                        if (opened) "${match.label} khol diya hai. Payment ho to app mein khud check karke confirm karna — PIN/OTP kabhi mat dena." else "${match.label} khul nahi paya.",
                        opened = opened,
                    )
                }
                banking.isEmpty() -> PhoneCommandResult(true, "Installed banking/UPI apps nahi mile (Android visibility se kuch chhup sakte hain). Banking section Device Dashboard mein dekho.")
                wanted != null -> PhoneCommandResult(true, "$wanted install nahi mila. Dashboard ke Banking section mein saare mile apps dekho.")
                else -> {
                    val names = banking.take(5).joinToString(", ") { it.label }
                    runCatching {
                        context.startActivity(Intent(context, com.kayai.assistant.device.KayaDeviceDashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    PhoneCommandResult(true, "Tumhare banking/UPI apps: $names. Dashboard khol diya hai — wahan se apna app chuno. Payment app mein khud hi confirm karna.", opened = true)
                }
            }
        }

        // ---- Brightness / screen timeout / volume percent / ringer ----
        KayaDeviceCommands.brightnessPercent(clean)?.let { pct ->
            return PhoneCommandResult(true, KayaDeviceController.setBrightnessPercent(context, pct), opened = KayaDeviceController.canWriteSettings(context).not())
        }
        KayaDeviceCommands.screenTimeoutMs(clean)?.let { ms ->
            return PhoneCommandResult(true, KayaDeviceController.setScreenTimeoutMs(context, ms), opened = KayaDeviceController.canWriteSettings(context).not())
        }
        KayaDeviceCommands.volumeCommand(clean)?.let { (stream, pct) ->
            return PhoneCommandResult(true, KayaDeviceController.setVolumePercent(context, stream, pct))
        }
        if (KayaDeviceCommands.isSilentCommand(clean)) {
            return PhoneCommandResult(true, KayaDeviceController.setSilent(context, true))
        }
        if (KayaDeviceCommands.isUnmuteCommand(clean)) {
            return PhoneCommandResult(true, KayaDeviceController.setSilent(context, false))
        }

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
        // Alarm requested without a time: handle directly instead of falling through
        // to the LLM (which may invent screen-permission or settings complaints).
        val alarmWord = listOf("alarm", "अलार्म").any { it in clean.lowercase() }
        val listingAlarm = listOf("kholo", "khol do", "show", "dikhao", "list", "band", "off", "delete", "hatao", "सूची").any { it in clean.lowercase() }
        if (alarmWord && !listingAlarm && !clean.contains(Regex("\\d"))) {
            return PhoneCommandResult(true, "Kitne baje ka alarm set karun?", true)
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
        if (
            listOf("phone temperature", "mobile temperature", "battery temperature", "temperature kitna", "aaj temperature", "तापमान कितना", "कितना तापमान",
                "फोन का तापमान", "मोबाइल का तापमान", "बैटरी का तापमान").any { it in clean }
        ) {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?: Int.MIN_VALUE
            return PhoneCommandResult(
                true,
                if (raw != Int.MIN_VALUE) "Phone battery temperature abhi ${raw / 10f} degree Celsius hai."
                else "Phone battery temperature abhi nahi mil paya."
            )
        }
        if (listOf("battery kitni", "charge kitna", "battery percentage", "बैटरी कितनी", "चार्ज कितना").any { it in clean }) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return PhoneCommandResult(true, if (pct in 0..100) "Abhi phone mein $pct percent battery hai." else "Battery level check nahi ho paya.")
        }
        if (
            clean in setOf("time kya hua", "kitne baje hain", "kitna time hua", "time batao", "what time is it", "टाइम क्या हुआ", "कितने बजे हैं", "समय क्या हुआ") ||
            Regex("(?:abhi|currently)?\\s*(?:time|samay|समय|बजे).*?(?:bata|batao|kitna|kya)").containsMatchIn(clean)
        ) {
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

        // Share sheet: user picks the target app/contact and confirms sending themselves.
        val shareText = parseShareText(clean)
        if (shareText != null) {
            if (shareText.isBlank()) return PhoneCommandResult(true, "Kya share karun? Text batao, jaise 'share Hello from Kaya'.")
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            return runCatching {
                context.startActivity(Intent.createChooser(intent, "Kaya — Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                PhoneCommandResult(true, "Share sheet khol di — target chun kar bhejo.", true)
            }.getOrElse { PhoneCommandResult(true, "Share sheet nahi khul paya.") }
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

        // ---- Named agent / all-agents voice or text address ----
        // "Aarav, aaj ka plan batao" -> only Aarav performs & replies.
        // "Sab bolo" -> all 15 agents reply together in Agent Room.
        val addressed = com.kayai.assistant.agent.KayaAgentOrchestrator.matchedAgents(clean)
        val groupAddress = com.kayai.assistant.agent.KayaAgentOrchestrator.isGroupAddress(clean)
        if (addressed.size == 1 || groupAddress) {
            val who = if (groupAddress) "Sab agents" else addressed.single().name.substringBefore(" ")
            return runCatching {
                val intent = Intent(context, com.kayai.assistant.agent.KayaAgentRoomActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(com.kayai.assistant.agent.KayaAgentRoomActivity.EXTRA_TASK, clean)
                }
                context.startActivity(intent)
                PhoneCommandResult(
                    true,
                    "$who ko bula rahi hoon - Agent Room mein jawab suno.",
                    opened = true,
                    speakReply = false,
                )
            }.getOrElse { PhoneCommandResult(true, "Agent Room nahi khul paya: ${it.message}") }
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
