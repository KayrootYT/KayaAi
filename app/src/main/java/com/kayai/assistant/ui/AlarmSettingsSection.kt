package com.kayai.assistant.ui

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.GlassCard
import com.kayai.assistant.LocalSkills
import com.kayai.assistant.reminders.AlarmRingService
import com.kayai.assistant.reminders.AlarmSettings
import com.kayai.assistant.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AlarmSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sound by remember { mutableStateOf(AlarmSettings.soundOn(context)) }
    var vibrate by remember { mutableStateOf(AlarmSettings.vibrateOn(context)) }
    var tone by remember { mutableStateOf(AlarmSettings.toneName(context)) }
    var message by remember { mutableStateOf("") }
    fun pending() = ReminderScheduler.all(context).filterNot { it.title.startsWith(LocalSkills.DIGEST) }
    var alarms by remember { mutableStateOf(pending()) }

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) message = "Notification permission ke bina Stop button nahi dikhega."
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val name = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull() ?: "Meri ringtone"
                AlarmSettings.importTone(context, uri, name)
            }
            tone = AlarmSettings.toneName(context)
            message = if (ok) "Ringtone set ho gayi." else "Ye file nahi chali. 15 MB se chhoti audio file chunein."
        }
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("⏰ Alarm", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Ring")
                Switch(sound, { sound = it; AlarmSettings.setSound(context, it) })
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Vibration")
                Switch(vibrate, { vibrate = it; AlarmSettings.setVibrate(context, it) })
            }
            Text("Ringtone: $tone", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("Upload ringtone") }
                OutlinedButton(onClick = {
                    AlarmSettings.useDefault(context)
                    tone = AlarmSettings.toneName(context)
                }) { Text("Default") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val now = java.time.LocalTime.now()
                    TimePickerDialog(context, { _, hour, minute ->
                        val current = java.time.ZonedDateTime.now()
                        var at = current.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                        if (!at.isAfter(current)) at = at.plusDays(1)
                        runCatching {
                            ReminderScheduler.schedule(
                                context,
                                "Alarm (%02d:%02d)".format(java.util.Locale.US, hour, minute),
                                at.toInstant().toEpochMilli()
                            )
                        }.onFailure { message = "Alarm set nahi hua." }
                        alarms = pending()
                    }, now.hour, now.minute, false).show()
                }) { Text("Naya alarm") }
                OutlinedButton(onClick = {
                    androidx.core.content.ContextCompat.startForegroundService(
                        context,
                        android.content.Intent(context, AlarmRingService::class.java)
                            .putExtra(AlarmRingService.EXTRA_TITLE, "Test alarm")
                    )
                }) { Text("Test") }
                TextButton(onClick = {
                    context.startService(
                        android.content.Intent(context, AlarmRingService::class.java)
                            .setAction(AlarmRingService.ACTION_STOP)
                    )
                }) { Text("Stop") }
            }
            alarms.forEach { item ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(item.title, Modifier.weight(1f))
                    TextButton(onClick = {
                        ReminderScheduler.cancel(context, item.id)
                        alarms = pending()
                    }) { Text("Delete") }
                }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }
}
