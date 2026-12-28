package com.kayai.assistant

import android.content.Context
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.notifications.NotificationEventStore
import com.kayai.assistant.reminders.ReminderScheduler
import com.kayai.assistant.security.SecureSecretStore
import org.json.JSONArray

/** On-device skills that answer without calling any AI provider. Returns null when not matched. */
internal object LocalSkills {
    private val remember = Regex("^(?:yaad rakho|yaad rakhna|remember that)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val reminder = Regex("^(\\d{1,4})\\s+(minute|min|ghante|ghanta)s?\\s+(?:baad|me|mein)\\s+yaad\\s+dila(?:o|na| dena)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private val newSkill = Regex("^skill banao\\s+(.+?)\\s+matlab\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val daily = Regex("^roz\\s+(\\d{1,2})\\s+baje\\s+digest$", RegexOption.IGNORE_CASE)
    const val DIGEST = "Morning digest"

    private fun skills(context: Context) = context.getSharedPreferences("kayai_skills", Context.MODE_PRIVATE)

    fun listSkills(context: Context): List<Pair<String, String>> =
        skills(context).all.entries
            .mapNotNull { (k, v) -> (v as? String)?.takeIf { it.isNotBlank() }?.let { k to it } }
            .sortedBy { it.first }

    fun saveSkill(context: Context, name: String, instruction: String) {
        val cleanName = name.trim().lowercase().take(60)
        val cleanInstruction = instruction.trim().take(1_000)
        require(cleanName.isNotBlank() && cleanInstruction.isNotBlank()) { "Skill name and instruction required." }
        skills(context).edit().putString(cleanName, cleanInstruction).apply()
    }

    fun deleteSkill(context: Context, name: String) {
        skills(context).edit().remove(name.trim().lowercase()).apply()
    }

    /** Turns "skill <name>" and "research <topic>" into the full AI request. */
    fun expand(context: Context, text: String): String {
        val clean = text.trim().trimEnd('.', '!', '?', '।')
        if (clean.startsWith("research ", true)) {
            return "Research this on the web in detail (a long answer is wanted). Compare several sources, " +
                "name them, and say what is uncertain: " + clean.substring(9)
        }
        if (clean.startsWith("skill ", true)) {
            return skills(context).getString(clean.substring(6).lowercase(), null) ?: text
        }
        return text
    }

    fun scheduleDigest(context: Context, hour: Int) {
        val now = java.time.ZonedDateTime.now()
        var next = now.withHour(hour).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        ReminderScheduler.all(context).filter { it.title.startsWith(DIGEST) }
            .forEach { ReminderScheduler.cancel(context, it.id) }
        ReminderScheduler.schedule(context, "$DIGEST $hour:00 - KayAI me 'digest' boliye", next.toInstant().toEpochMilli())
    }

    private fun calendar(context: Context): String {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return "Calendar permission nahi hai. Voice screen par Digest button dabakar allow karein."
        }
        val zone = java.time.ZoneId.systemDefault()
        val start = java.time.LocalDate.now(zone).atStartOfDay(zone)
        val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
        android.content.ContentUris.appendId(uri, start.toInstant().toEpochMilli())
        android.content.ContentUris.appendId(uri, start.plusDays(1).toInstant().toEpochMilli() - 1)
        val columns = arrayOf("title", "begin", "allDay")
        val events = mutableListOf<String>()
        return runCatching {
            context.contentResolver.query(uri.build(), columns, "visible = 1", null, "begin ASC")?.use {
                while (it.moveToNext() && events.size < 10) {
                    val time = if (it.getInt(2) == 1) "Poora din" else
                        java.time.Instant.ofEpochMilli(it.getLong(1)).atZone(zone).toLocalTime().withSecond(0).withNano(0).toString()
                    events.add("$time: ${it.getString(0) ?: "Event"}")
                }
            }
            events.joinToString("\n").ifBlank { "Aaj calendar me koi event nahi mila." }
        }.getOrElse { "Calendar padh nahi paya." }
    }

    /** Counts only: the listener never stores notification text. */
    private fun notifications(context: Context): String {
        if (!NotificationEventStore.isAccessEnabled(context)) {
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return "Notification access band hai. Phone settings me KayAI ko allow karein."
        }
        val since = System.currentTimeMillis() - 86_400_000
        return NotificationEventStore.all(context).filter { it.postedAt >= since }
            .groupingBy { it.appLabel }.eachCount().entries
            .joinToString { "${it.key}: ${it.value}" }.ifBlank { "Pichle 24 ghante me koi notification record nahi hua." }
    }

    fun run(context: Context, command: String): String? {
        val text = command.trim().trimEnd('.', '!', '?', '।')
        PhoneControl.run(context, text)?.let { return it }
        newSkill.matchEntire(text)?.let {
            val (name, prompt) = it.destructured
            return runCatching {
                saveSkill(context, name, prompt)
                "Skill save ho gaya. Chalane ke liye boliye: skill ${name.trim().lowercase()}"
            }.getOrElse { error ->
                "Skill save nahi hua: ${error.message ?: "invalid skill"}"
            }
        }
        daily.matchEntire(text)?.let {
            val hour = it.groupValues[1].toInt()
            if (hour > 23) return "0 se 23 ke beech ka ghanta boliye."
            return runCatching { scheduleDigest(context, hour); "Roz $hour baje digest ka notification aayega." }
                .getOrElse { e -> e.message ?: "Digest set nahi hua." }
        }
        remember.matchEntire(text)?.let {
            MemoryStore(context).add(it.groupValues[1])
            return "Yaad rakh liya."
        }
        reminder.matchEntire(text)?.let {
            val (amount, unit, title) = it.destructured
            val minutes = amount.toLong() * if (unit.startsWith("ghant", true)) 60 else 1
            if (minutes !in 1..10080) return "1 minute se 7 din ke beech ka time boliye."
            return runCatching {
                ReminderScheduler.schedule(context, title, System.currentTimeMillis() + minutes * 60_000)
                "Reminder set: $title"
            }.getOrElse { e -> e.message ?: "Reminder save nahi hua." }
        }
        return when (text.lowercase()) {
            "meri yaadein", "what do you remember" ->
                MemoryStore(context).all().takeLast(10).joinToString("\n").ifBlank { "Abhi koi memory saved nahi hai." }
            "mere reminders" ->
                ReminderScheduler.all(context).joinToString("\n") { it.title }.ifBlank { "Koi reminder pending nahi hai." }
            "usage report" -> report(context)
            "aaj ka calendar" -> calendar(context)
            "mere notifications" -> notifications(context)
            "digest" -> {
                val pending = ReminderScheduler.all(context).filterNot { it.title.startsWith(DIGEST) }
                val notes = MemoryStore(context).all().takeLast(5)
                "Calendar:\n" + calendar(context) + (if (NotificationEventStore.isAccessEnabled(context)) "\nNotifications: " + notifications(context) else "") + "\nReminders: " + pending.joinToString { it.title }.ifBlank { "koi nahi" } +
                    "\nNotes: " + notes.joinToString().ifBlank { "koi nahi" }
            }
            else -> null
        }
    }

    private fun report(context: Context): String {
        val traces = runCatching { JSONArray(SecureSecretStore(context).get("agent.traces.v1") ?: "[]") }.getOrElse { JSONArray() }
        if (traces.length() == 0) return "Abhi koi AI request record nahi hui."
        val items = (0 until traces.length()).map { traces.getJSONObject(it) }
        val ok = items.count { it.optBoolean("success") }
        val seconds = items.map { it.optLong("duration_ms") }.average() / 1000
        return "Pichli ${items.size} AI requests: $ok successful, average ${"%.1f".format(java.util.Locale.US, seconds)} second."
    }
}
