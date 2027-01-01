package com.kayai.assistant.ui

import com.kayai.assistant.GlassCard
import com.kayai.assistant.KayaStatusDot

import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun KayaAssistantRoleCard(resumeTick: Int) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val roleManager = remember { if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java) else null }
    val roleAvailable = Build.VERSION.SDK_INT >= 29 && roleManager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
    var roleHeld by remember(resumeTick) {
        mutableStateOf(roleAvailable && roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true)
    }
    var status by remember { mutableStateOf<String?>(null) }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        roleHeld = roleAvailable && roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        status = if (roleHeld) "KayaAI default assistant set ho gaya." else "Assistant role change nahi hua; existing assistant active rahega."
    }

    GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Android default assistant", color = colors.onSurface, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(
                "Optional: Android ke assistant gesture se KayaAI ka existing voice screen khol sakte hain. Android ki system approval zaroori hai; wake-word aur in-app voice alag se kaam karte rahenge.",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            KayaStatusDot(
                if (roleHeld) "KayaAI is default assistant" else "KayaAI is not default assistant",
                if (roleHeld) colors.tertiary else colors.onSurfaceVariant
            )
            OutlinedButton(
                onClick = {
                    if (roleAvailable && roleManager != null) {
                        roleLauncher.launch(roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                    } else {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                        }.onFailure {
                            status = "Default assistant setting Android Settings se manually open karein."
                        }
                    }
                },
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(if (roleHeld) "Manage assistant role" else "Set KayaAI as assistant")
            }
            status?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
