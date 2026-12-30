package com.kayai.assistant.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

@Composable
internal fun SettingsDeviceSection(resumeTick: Int) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
        // ---- Voice & Assistant ----
        KayaSectionHeader("Voice & Assistant", "Overlay, screen awareness aur wake word")
        val screenAwarePrefs = remember { context.getSharedPreferences(KayAiAccessibilityService.SCREEN_AWARE_PREFS, android.content.Context.MODE_PRIVATE) }
        var screenAware by remember { mutableStateOf(screenAwarePrefs.getBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, false)) }
        var screenAgent by remember { mutableStateOf(screenAwarePrefs.getBoolean(KayAiAccessibilityService.KEY_SCREEN_AGENT, false)) }
        var showScreenAppPicker by remember { mutableStateOf(false) }
        var screenAppSearch by remember { mutableStateOf("") }
        var blockedScreenApps by remember {
            mutableStateOf(com.kayai.assistant.device.KayaScreenAgentPolicy.blockedPackages(context))
        }
        val screenAgentApps = remember { mutableStateListOf<com.kayai.assistant.device.KayaInstalledApp>() }
        LaunchedEffect(Unit) {
            val installed = withContext(Dispatchers.IO) {
                com.kayai.assistant.device.KayaInstalledAppsScanner.scan(context)
                    .filter { it.hasLaunchIntent }
                    .take(250)
            }
            screenAgentApps.clear()
            screenAgentApps.addAll(installed)
        }
        val screenCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != android.app.Activity.RESULT_OK) {
                Toast.makeText(context, "Screen sharing cancelled.", Toast.LENGTH_SHORT).show()
            } else {
                val resultData = result.data ?: return@rememberLauncherForActivityResult
                val serviceIntent = android.content.Intent(
                    context,
                    com.kayai.assistant.device.KayaScreenCaptureService::class.java
                ).apply {
                    action = com.kayai.assistant.device.KayaScreenCaptureService.ACTION_START
                    putExtra(com.kayai.assistant.device.KayaScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(com.kayai.assistant.device.KayaScreenCaptureService.EXTRA_RESULT_DATA, resultData)
                }
                runCatching {
                    context.startForegroundService(serviceIntent)
                }.onSuccess {
                    Toast.makeText(context, "Screen sharing allowed for this session.", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Screen sharing could not start: ${it.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
        val hasA11y = remember(resumeTick) {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )?.contains(context.packageName) == true
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.Visibility, listOf(Color(0xFF5FD7FF), Color(0xFF4C8DFF)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Screen + Device awareness", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Ek toggle se screen context aur device state milegi — passwords/OTP kabhi nahi.",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = screenAware,
                        onCheckedChange = { enabled ->
                            screenAware = enabled
                            screenAwarePrefs.edit().putBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, enabled).apply()
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaIconBadge(Icons.Outlined.TouchApp, listOf(Color(0xFFFFB86B), Color(0xFFFF6B8A)), size = 38.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Screen Agent actions", color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Kaya ko screen par click, scroll aur type karne ki permission. Sensitive fields aur payments blocked rahenge.",
                            color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = screenAgent,
                        onCheckedChange = { enabled ->
                            screenAgent = enabled
                            // Screen Agent needs screen reading, so enabling it also enables awareness.
                            if (enabled) screenAware = true
                            screenAwarePrefs.edit()
                                .putBoolean(KayAiAccessibilityService.KEY_SCREEN_AGENT, enabled)
                                .putBoolean(KayAiAccessibilityService.KEY_SCREEN_AWARE, screenAware || enabled)
                                .apply()
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.primary)
                    )
                }
                Text(
                    "Screen Agent ON hone par sabhi normal apps default allowed hain. Banking/UPI/finance apps hamesha blocked rehte hain; neeche se kisi app ko alag se block kar sakte ho.",
                    color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                OutlinedButton(
                    onClick = { showScreenAppPicker = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    enabled = screenAgent
                ) {
                    Text("Block specific apps (optional) — ${blockedScreenApps.size} blocked")
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { screenCaptureLauncher.launch(com.kayai.assistant.device.KayaScreenCapture.requestIntent(context)) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        enabled = screenAgent
                    ) { Text("Allow screen capture") }
                    OutlinedButton(
                        onClick = {
                            val stopped = context.stopService(
                                android.content.Intent(context, com.kayai.assistant.device.KayaScreenCaptureService::class.java)
                            )
                            Toast.makeText(
                                context,
                                if (stopped) "Screen sharing stopped." else "No active screen-sharing session.",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Stop sharing") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KayaStatusDot(if (hasA11y) "Accessibility ON" else "Accessibility OFF", if (hasA11y) colors.tertiary else colors.error)
                    if (!hasA11y) {
                        TextButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }) { Text("Open settings") }
                    }
                }
            }
        }
        if (showScreenAppPicker) {
            val filteredScreenApps by remember {
                derivedStateOf {
                    screenAgentApps.filter { app ->
                        screenAppSearch.isBlank() ||
                            app.label.contains(screenAppSearch, ignoreCase = true) ||
                            app.packageName.contains(screenAppSearch, ignoreCase = true)
                    }.take(80)
                }
            }
            AlertDialog(
                onDismissRequest = { showScreenAppPicker = false },
                title = { Text("Block apps from Screen Agent") },
                text = {
                    Column {
                        Text(
                            "All normal apps are allowed by default. Switch ON any app here to block Kaya from tapping or typing into it. Banking, UPI and finance apps are always blocked.",
                            color = colors.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = screenAppSearch,
                            onValueChange = { screenAppSearch = it },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            singleLine = true,
                            label = { Text("Search installed apps") }
                        )
                        LazyColumn(Modifier.height(360.dp)) {
                            items(filteredScreenApps, key = { it.packageName }) { app ->
                                val sensitive = com.kayai.assistant.device.KayaScreenAgentPolicy
                                    .isSensitiveApp(app.packageName, app.label)
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, color = colors.onSurface, fontSize = 13.sp)
                                        Text(app.packageName, color = colors.onSurfaceVariant, fontSize = 10.sp)
                                        if (sensitive) {
                                            Text("Blocked for safety", color = colors.error, fontSize = 10.sp)
                                        }
                                    }
                                    Switch(
                                        checked = app.packageName in blockedScreenApps,
                                        enabled = !sensitive,
                                        onCheckedChange = { enabled ->
                                            com.kayai.assistant.device.KayaScreenAgentPolicy
                                                .setBlocked(context, app.packageName, enabled)
                                            blockedScreenApps = blockedScreenApps.toMutableSet().apply {
                                                if (enabled) add(app.packageName) else remove(app.packageName)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showScreenAppPicker = false }) { Text("Done") }
                }
            )
        }
        var taskHistoryTick by remember { mutableIntStateOf(0) }
        val taskHistory = remember(taskHistoryTick) { com.kayai.assistant.device.KayaScreenAgentPolicy.history(context).take(20) }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Screen Agent task history", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (screenAgent) "Screen Agent ON" else "Screen Agent OFF",
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (screenAgent) "All normal apps allowed${if (blockedScreenApps.isNotEmpty()) " (${blockedScreenApps.size} blocked)" else ""}. Banking, UPI aur sensitive apps hamesha blocked."
                            else "Upar Screen Agent actions switch ON karo.",
                            color = colors.onSurfaceVariant, fontSize = 10.sp
                        )
                    }
                    KayaStatusDot(if (screenAgent) "ON" else "OFF", if (screenAgent) colors.tertiary else colors.onSurfaceVariant)
                }
                if (taskHistory.isEmpty()) {
                    Text("No completed screen tasks yet.", color = colors.onSurfaceVariant, fontSize = 11.sp)
                } else taskHistory.forEach { item ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.optString("task").ifBlank { "Screen task" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("${item.optString("status")} • ${item.optString("step")}", color = colors.onSurfaceVariant, fontSize = 10.sp)
                    }
                }
                if (taskHistory.isNotEmpty()) OutlinedButton(onClick = {
                    com.kayai.assistant.device.KayaScreenAgentPolicy.clearHistory(context)
                    taskHistoryTick++
                }, modifier = Modifier.fillMaxWidth()) { Text("Clear task history") }
            }
        }
}
