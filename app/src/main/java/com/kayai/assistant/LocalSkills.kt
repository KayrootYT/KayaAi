package com.kayai.assistant

import android.content.Context
import com.kayai.assistant.data.KayaParsedSkill
import com.kayai.assistant.data.KayaSkillDao
import com.kayai.assistant.data.KayaSkillDatabase
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillMatcher
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.notifications.NotificationEventStore
import com.kayai.assistant.reminders.ReminderScheduler
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray

/** On-device skills backed by Room. Also keeps legacy voice/text skill commands working. */
internal object LocalSkills {
    private val remember = Regex("^(?:yaad rakho|yaad rakhna|remember that)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val reminder = Regex("^(\\d{1,4})\\s+(minute|min|ghante|ghanta)s?\\s+(?:baad|me|mein)\\s+yaad\\s+dila(?:o|na| dena)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private val newSkill = Regex("^skill banao\\s+(.+?)\\s+matlab\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val daily = Regex("^roz\\s+(\\d{1,2})\\s+baje\\s+digest$", RegexOption.IGNORE_CASE)
    const val DIGEST = "Morning digest"

    private const val OLD_SKILLS_PREFS = "kayai_skills"
    private const val ROOM_MIGRATION_PREFS = "kayai_skills_room"
    private const val ROOM_MIGRATION_DONE = "migrated_v1"

    /**
     * Every Room call goes through this IO hop so no caller (UI, overlay, AI service)
     * ever queries the database on the main thread. The public LocalSkills API stays
     * synchronous for existing background callers; UI screens additionally launch
     * their work from IO coroutines, so the runBlocking hop is a no-op safety net there.
     */
    private val inIoDb = ThreadLocal<Boolean>()

    private fun <T> ioDb(block: () -> T): T =
        if (inIoDb.get() == true) {
            block()
        } else {
            runBlocking(Dispatchers.IO) {
                inIoDb.set(true)
                try {
                    block()
                } finally {
                    inIoDb.remove()
                }
            }
        }

    private fun dao(context: Context): KayaSkillDao {
        val real = KayaSkillDatabase.get(context).skillDao()
        return object : KayaSkillDao {
            override fun getAll(): List<KayaSkillEntity> = ioDb { real.getAll() }
            override fun findById(id: Long): KayaSkillEntity? = ioDb { real.findById(id) }
            override fun findByName(name: String): List<KayaSkillEntity> = ioDb { real.findByName(name) }
            override fun insert(skill: KayaSkillEntity): Long = ioDb { real.insert(skill) }
            override fun update(skill: KayaSkillEntity): Int = ioDb { real.update(skill) }
            override fun delete(skill: KayaSkillEntity): Int = ioDb { real.delete(skill) }
            override fun deleteById(id: Long): Int = ioDb { real.deleteById(id) }
        }
    }

    /** One-time copy of skills saved in SharedPreferences by older app versions. */
    private fun ensureMigrated(context: Context) {
        val app = context.applicationContext
        val roomPrefs = app.getSharedPreferences(ROOM_MIGRATION_PREFS, Context.MODE_PRIVATE)
        if (roomPrefs.getBoolean(ROOM_MIGRATION_DONE, false)) return
        synchronized(this) {
            if (roomPrefs.getBoolean(ROOM_MIGRATION_DONE, false)) return
            val old = app.getSharedPreferences(OLD_SKILLS_PREFS, Context.MODE_PRIVATE).all
            val now = System.currentTimeMillis()
            var offset = 0L
            old.forEach { (rawName, rawValue) ->
                val name = rawName.trim().take(80)
                val instruction = (rawValue as? String).orEmpty().trim().take(100_000)
                if (name.isNotBlank() && instruction.isNotBlank()) {
                    val existing = dao(app).findByName(name)
                    if (existing.isEmpty()) {
                        dao(app).insert(
                            KayaSkillEntity(
                                name = name,
                                description = "Saved skill",
                                instructions = instruction,
                                enabled = true,
                                createdAt = now + offset,
                                updatedAt = now + offset,
                            )
                        )
                        offset++
                    }
                }
            }
            roomPrefs.edit().putBoolean(ROOM_MIGRATION_DONE, true).apply()
        }
    }

    fun allSkills(context: Context): List<KayaSkillEntity> {
        ensureMigrated(context)
        return dao(context).getAll()
    }

    /** Enabled skills as name -> instructions (used by older callers). */
    fun listSkills(context: Context): List<Pair<String, String>> =
        allSkills(context).filter { it.enabled }.map { it.name to it.instructions }

    fun findSkillsByName(context: Context, name: String): List<KayaSkillEntity> {
        ensureMigrated(context)
        val clean = name.trim()
        if (clean.isBlank()) return emptyList()
        return dao(context).findByName(clean)
    }

    fun findSkillById(context: Context, id: Long): KayaSkillEntity? {
        ensureMigrated(context)
        return dao(context).findById(id)
    }

    fun insertParsedSkill(context: Context, parsed: KayaParsedSkill): KayaSkillEntity {
        ensureMigrated(context)
        val now = System.currentTimeMillis()
        val entity = KayaSkillEntity(
            name = parsed.name.trim().take(80),
            description = parsed.description.trim().take(240),
            instructions = parsed.instructions.trim().take(100_000),
            enabled = true,
            createdAt = now,
            updatedAt = now,
        )
        val id = dao(context).insert(entity)
        return entity.copy(id = id)
    }

    /** Gives a duplicate name a new suffix instead of ever overwriting an older skill. */
    fun insertWithUniqueName(context: Context, parsed: KayaParsedSkill): KayaSkillEntity {
        val unique = uniqueName(context, parsed.name)
        return insertParsedSkill(context, parsed.copy(name = unique))
    }

    fun replaceSkill(context: Context, existingId: Long, parsed: KayaParsedSkill): KayaSkillEntity? {
        ensureMigrated(context)
        val existing = dao(context).findById(existingId) ?: return null
        val updated = existing.copy(
            name = parsed.name.trim().take(80),
            description = parsed.description.trim().take(240),
            instructions = parsed.instructions.trim().take(100_000),
            enabled = true,
            updatedAt = System.currentTimeMillis(),
        )
        dao(context).update(updated)
        return updated
    }

    fun updateSkill(context: Context, skill: KayaSkillEntity): Boolean {
        ensureMigrated(context)
        val cleanName = skill.name.trim().take(80)
        val cleanInstruction = skill.instructions.trim().take(100_000)
        if (cleanName.isBlank() || cleanInstruction.isBlank()) return false
        return dao(context).update(
            skill.copy(
                name = cleanName,
                description = skill.description.trim().take(240),
                instructions = cleanInstruction,
                updatedAt = System.currentTimeMillis(),
            )
        ) > 0
    }

    fun setSkillEnabled(context: Context, id: Long, enabled: Boolean) {
        ensureMigrated(context)
        val existing = dao(context).findById(id) ?: return
        if (existing.enabled != enabled) {
            dao(context).update(existing.copy(enabled = enabled, updatedAt = System.currentTimeMillis()))
        }
    }

    private fun uniqueName(context: Context, requested: String): String {
        val base = requested.trim().ifBlank { "Untitled skill" }.take(80)
        if (findSkillsByName(context, base).isEmpty()) return base
        val stem = base.take(68)
        for (index in 2..999) {
            val candidate = "$stem ($index)"
            if (findSkillsByName(context, candidate).isEmpty()) return candidate
        }
        return "$stem (${System.currentTimeMillis() % 100000})"
    }

    /** Legacy/manual save: never overwrites an existing same-named skill. */
    fun saveSkill(context: Context, name: String, instruction: String): String {
        val cleanName = name.trim().take(80)
        val cleanInstruction = instruction.trim().take(100_000)
        require(cleanName.isNotBlank() && cleanInstruction.isNotBlank()) { "Skill name and instruction required." }
        val candidate = KayaSkillEntity(0, cleanName, "Custom skill", cleanInstruction, true, 0)
        val manifest = com.kayai.assistant.core.KayaSkillManifest.of(candidate)
        require(manifest.ok) { "Skill block hua: ${manifest.reasons.joinToString("; ")}" }
        val saved = insertWithUniqueName(
            context,
            KayaParsedSkill(cleanName, "Custom skill", cleanInstruction),
        )
        return saved.name
    }

    fun deleteSkillById(context: Context, id: Long) {
        ensureMigrated(context)
        dao(context).deleteById(id)
    }

    /** Returns the single enabled skill matching an explicit "skill <name>" or the request text. */
    fun matchSkill(context: Context, request: String): KayaSkillEntity? =
        runCatching { KayaSkillMatcher.match(allSkills(context), request) }.getOrNull()

    /** Turns "research <topic>" into the full AI request. Skill context is attached separately. */
    fun expand(context: Context, text: String): String {
        val clean = text.trim().trimEnd('.', '!', '?', '।')
        if (clean.startsWith("research ", true)) {
            return "Research this on the web in detail (a long answer is wanted). Compare several sources, " +
                "name them, and say what is uncertain: " + clean.substring(9)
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
                val savedName = saveSkill(context, name, prompt)
                "Skill save ho gaya: ${savedName}. Chalane ke liye boliye: skill ${savedName.lowercase()}"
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
            "meri skills", "my skills", "kaya skills" ->
                allSkills(context).joinToString("\n") { skill ->
                    "${if (skill.enabled) "ON" else "OFF"} - ${skill.name}: ${skill.description}"
                }.ifBlank { "Abhi koi skill saved nahi hai." }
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
