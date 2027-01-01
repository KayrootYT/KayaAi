package com.kayai.assistant.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kayai.assistant.KayAiAccessibilityService
import com.kayai.assistant.PhoneActionDispatcher
import com.kayai.assistant.KayaTheme
import com.kayai.assistant.device.KayaBankingApps
import com.kayai.assistant.device.KayaInstalledApp
import com.kayai.assistant.device.KayaInstalledAppsScanner
import com.kayai.assistant.device.KayaScreenAgentPolicy
import com.kayai.assistant.normalizeThemeMode
import com.kayai.assistant.notifications.NotificationEventStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KayaPhoneAgentActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        // Refresh permission/accessibility status whenever the user returns from Android Settings.
        resumeTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = normalizeThemeMode(getSharedPreferences("kayai_appearance", MODE_PRIVATE).getString("mode", "dark"))
        setContent { KayaTheme(mode = mode) { KayaPhoneAgentScreen(onBack = { finish() }, resumeTick = resumeTick) } }
    }
}

private data class PhoneAccessRow(
    val title: String,
    val detail: String,
    val enabled: Boolean,
    val actionLabel: String,
    val openSettings: () -> Unit,
)

@Composable
private fun KayaPhoneAgentScreen(onBack: () -> Unit, resumeTick: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(0) }
    var apps by remember { mutableStateOf<List<KayaInstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("Hindi ya English mein phone command likho. Message/call jaise actions pe confirmation zaroori hai.") }
    var confirmationPending by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        result = if (granted) "Permission user ne allow kar di." else "Permission allow nahi hui. Android Settings se kabhi bhi badal sakte ho."
        refresh++
    }

    fun openSettings(action: String, uri: Uri? = null) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (uri != null) intent.data = uri
        runCatching { context.startActivity(intent) }
            .onFailure { result = "Android Settings nahi khul payi: ${it.message ?: "unavailable"}" }
    }

    fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun accessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { it.equals(
            context.packageName + "/" + KayAiAccessibilityService::class.java.name, ignoreCase = true
        ) }
    }

    val accessRows = listOf(
        PhoneAccessRow("Accessibility service", "Screen reading, touch automation aur Android navigation. Sirf tab enable karo jab feature chahiye.", accessibilityEnabled(), "Open settings") {
            openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        },
        PhoneAccessRow("Notification access", "Notification activity ka metadata; message/OTP ka text store nahi hota.", NotificationEventStore.isAccessEnabled(context), "Open settings") {
            openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        },
        PhoneAccessRow("Display over other apps", "Floating Kaya overlay ke liye.", Settings.canDrawOverlays(context), "Open settings") {
            openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        },
        PhoneAccessRow("Contacts", "Contact names resolve karne ke liye.", hasPermission(Manifest.permission.READ_CONTACTS), "Allow") {
            permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        },
        PhoneAccessRow("SMS", "SMS send flow ke liye; Kaya confirmation ke bina send nahi karegi.", hasPermission(Manifest.permission.SEND_SMS), "Allow") {
            permissionLauncher.launch(Manifest.permission.SEND_SMS)
        },
    )

    LaunchedEffect(resumeTick) {
        loading = true
        apps = withContext(Dispatchers.IO) { runCatching { KayaInstalledAppsScanner.scan(context).filter { it.hasLaunchIntent && it.isEnabled } }.getOrDefault(emptyList()) }
        loading = false
    }

    val filteredApps = remember(apps, query) {
        apps.filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }.take(120)
    }
    val recentNotifications = remember(refresh, resumeTick) { NotificationEventStore.all(context).take(20) }
    val notificationTime = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(onClick = onBack) { Text("Back") }
                Text("KAYA • PHONE AGENT", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text("Android Phone Agent", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Phone permissions, installed apps aur safe voice-command control ek jagah.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Access & permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Har permission optional hai. Neeche ka button dabane par hi Android permission/settings khulega.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    accessRows.forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(row.title, fontWeight = FontWeight.SemiBold)
                                Text(row.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (row.enabled) "Enabled" else "Not enabled", fontSize = 11.sp, color = if (row.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                            }
                            if (!row.enabled) OutlinedButton(onClick = row.openSettings) { Text(row.actionLabel) }
                        }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Phone command console", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Examples: 'Open WhatsApp', 'torch on', 'set alarm for 7:30'. Message/call commands confirmation flow use karte hain.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = command, onValueChange = { command = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Hindi / Hinglish / English command") }, singleLine = false
                    )
                    Button(onClick = {
                        val input = command.trim()
                        if (input.isNotBlank()) {
                            val response = runCatching { PhoneActionDispatcher.execute(context, input) }
                                .getOrElse { com.kayai.assistant.PhoneCommandResult(true, "Command fail hui: ${it.message ?: "unknown error"}") }
                            result = response.message
                            confirmationPending = com.kayai.assistant.PhoneControl.hasPendingConfirmation()
                            command = ""
                            refresh++
                        }
                    }, enabled = command.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Run phone command") }
                    Text(result, fontSize = 13.sp)
                    if (confirmationPending) {
                        Text(
                            "Confirmation pending • 60 seconds ke andar exact 'haan' se hi SMS/WhatsApp send hoga. 'Nahi' cancel karega; naya command purani approval hata dega.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text("Confirmation pending ho to 'haan' / 'nahi' isi console mein bhejo. Kaya khud se message ya payment submit nahi karegi.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Recent notification activity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = {
                            NotificationEventStore.clear(context)
                            refresh++
                        }, enabled = recentNotifications.isNotEmpty()) { Text("Clear") }
                    }
                    val notificationAccessEnabled = NotificationEventStore.isAccessEnabled(context)
                    Text("Privacy: Kaya sirf app name, category aur time dikhati hai. Notification ka message, OTP ya image store nahi hota.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (notificationAccessEnabled) "Notification Access enabled • metadata tracking can run when opted in."
                        else "Notification Access revoked/off • tracking is paused. Existing history is retained until you clear it.",
                        fontSize = 11.sp,
                        color = if (notificationAccessEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Notification activity tracking", fontWeight = FontWeight.SemiBold)
                            Text("OFF by default. ON karne par sirf metadata save hoga.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = NotificationEventStore.isMonitoringEnabled(context),
                            enabled = notificationAccessEnabled || NotificationEventStore.isMonitoringEnabled(context),
                            onCheckedChange = {
                                NotificationEventStore.setMonitoringEnabled(context, it)
                                refresh++
                            }
                        )
                    }
                    Text("Category filters", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    listOf("call", "message", "email", "alarm", "event", "notification").forEach { category ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(category.replaceFirstChar { it.uppercase() }, fontSize = 12.sp)
                            Switch(
                                checked = NotificationEventStore.isCategoryEnabled(context, category),
                                onCheckedChange = {
                                    NotificationEventStore.setCategoryEnabled(context, category, it)
                                    refresh++
                                }
                            )
                        }
                    }
                    if (recentNotifications.isNotEmpty()) {
                        Text("App filters", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        recentNotifications.distinctBy { it.packageName }.forEach { event ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(event.appLabel, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = NotificationEventStore.isAppEnabled(context, event.packageName),
                                    onCheckedChange = {
                                        NotificationEventStore.setAppEnabled(context, event.packageName, it)
                                        refresh++
                                    }
                                )
                            }
                        }
                    }
                    if (recentNotifications.isEmpty()) {
                        Text("Abhi koi notification metadata nahi hai. Notification Access enable karke baad mein Refresh karo.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        recentNotifications.forEach { event ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(event.appLabel, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${event.category} • ${notificationTime.format(Date(event.postedAt))}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    OutlinedButton(onClick = { refresh++ }, modifier = Modifier.fillMaxWidth()) { Text("Refresh notifications") }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Installed apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = {
                            scope.launch {
                                loading = true
                                apps = withContext(Dispatchers.IO) { runCatching { KayaInstalledAppsScanner.scan(context).filter { it.hasLaunchIntent && it.isEnabled } }.getOrDefault(emptyList()) }
                                loading = false
                            }
                        }, enabled = !loading) { Text(if (loading) "Loading…" else "Refresh") }
                    }
                    OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Search apps") }, singleLine = true)
                    Text("${filteredApps.size} apps shown (maximum 120). Banking/UPI apps can be opened manually, but Screen Agent automation remains blocked for them.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    filteredApps.forEach { app ->
                        val protected = KayaBankingApps.classify(app.packageName, app.label) != null
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(app.label, fontWeight = FontWeight.SemiBold)
                                Text(if (protected) "Finance app • manual launch only" else app.packageName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = {
                                result = if (KayaInstalledAppsScanner.launchApp(context, app.packageName)) "Opening ${app.label}." else "${app.label} open nahi ho paya."
                            }) { Text("Open") }
                        }
                    }
                    if (filteredApps.isEmpty()) Text(if (loading) "Apps scan ho rahe hain…" else "Koi visible launchable app nahi mili. Android package visibility rules ke kaaran list limited ho sakti hai.", fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
