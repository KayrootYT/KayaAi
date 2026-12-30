package com.kayai.assistant.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.ai.AiProvider
import com.kayai.assistant.ai.GeminiClient
import com.kayai.assistant.ai.ProviderApiClient
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.launch
import com.kayai.assistant.*

@Composable
internal fun SettingsAiSection(
    secrets: SecureSecretStore,
    onSavedChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var key by remember { mutableStateOf("") }
    var providerId by remember {
        mutableStateOf(
            context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                .getString("provider_id", "gemini") ?: "gemini"
        )
    }
    val provider = AiProvider.fromId(providerId)
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var modelId by remember { mutableStateOf(provider.defaultModel) }
    val providerIdValid = provider.id == providerId
    val secretName = if (provider == AiProvider.GEMINI) "gemini.api_key" else "provider.${provider.id}.api_key"
    var saved by remember { mutableStateOf(secrets.contains(secretName)) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(providerId) {
        saved = secrets.contains(secretName)
        onSavedChanged(saved)
        key = ""
        modelId = context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
            .getString("model_id.${provider.id}", provider.defaultModel) ?: provider.defaultModel
        status = null
    }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

        // ---- AI Brain ----
        KayaSectionHeader("AI Brain", "Text jawab ka provider; voice engine neeche alag select hota hai")
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF5FD7FF), Color(0xFF8C7BFF), Color(0xFFD46BFF)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Choose text/brain provider", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Free tier ya apni API key — aapki marzi", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
                Box {
                    OutlinedButton(
                        onClick = { providerMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(provider.title + if (provider.freeTierNote != null) " • Free tier" else " • API key")
                    }
                    DropdownMenu(expanded = providerMenuExpanded, onDismissRequest = { providerMenuExpanded = false }) {
                        AiProvider.values().forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(option.title, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (option.freeTierNote != null) "Free tier / developer access" else "Bring your own API key",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = { providerId = option.id; providerMenuExpanded = false }
                            )
                        }
                    }
                }
                provider.freeTierNote?.let {
                    Text(
                        it + " Free quotas and access can change; check your provider dashboard before relying on it.",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                KayaTextField(
                    value = modelId,
                    onValueChange = { modelId = it.trim().take(160) },
                    label = "Model ID",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                        supportingText = "Ye model sirf text/AI reasoning ke liye hai. Voice ke liye Voice Studio > Online AI Models mein alag STT/TTS engine chunein. Default: ${provider.defaultModel}."
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { modelId = provider.defaultModel },
                        enabled = modelId != provider.defaultModel,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Reset", maxLines = 1) }
                    KayaGradientButton(
                        text = "Use provider",
                        enabled = providerIdValid && modelId.matches(Regex("[a-zA-Z0-9._:/-]{1,160}")) && !working,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            context.getSharedPreferences("kayai_ai_settings", android.content.Context.MODE_PRIVATE)
                                .edit()
                                .putString("provider_id", provider.id)
                                .putString("model_id.${provider.id}", modelId.ifBlank { provider.defaultModel })
                                .apply()
                            providerId = provider.id
                            status = "Text brain saved. Voice is setting alag hai; Voice Studio > Online AI Models mein STT/TTS test karein."
                        }
                    )
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth(), corner = 26.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KayaIconBadge(Icons.Outlined.Key, listOf(Color(0xFF4CE3B2), Color(0xFF2FA8C9)), size = 36.dp, iconSize = 17.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${provider.title} API key", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${provider.title} • ${provider.defaultModel}", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    }
                    KayaTag(if (saved) "Saved" else "Not set", if (saved) colors.tertiary else colors.onSurfaceVariant)
                }
                Text(
                    "Apni API key daalo. Ye Android Keystore se encrypt hokar sirf is device par rehti hai; provider usage par charges lag sakte hain.",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (provider.keyUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(provider.keyUrl))
                            runCatching { context.startActivity(intent) }
                                .onFailure { status = "Unable to open ${provider.title} key page: ${it.message}" }
                        },
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("Get ${provider.title} API key") }
                }
                KayaTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = "${provider.title} API key",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = Icons.Outlined.Key,
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KayaGradientButton(
                        text = "Save securely",
                        enabled = key.isNotBlank() && !working,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            runCatching { secrets.put(secretName, key.trim()) }
                                .onSuccess {
                                    saved = true; onSavedChanged(true); key = ""
                                    status = "API key encrypted and saved on this device."
                                }
                                .onFailure { status = it.message ?: "Could not save API key." }
                        }
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                working = true
                                status = null
                                try {
                                    val candidate = key.trim().ifBlank { secrets.get(secretName).orEmpty() }
                                    if (candidate.isBlank()) error("Enter or save an API key first.")
                                    val selectedModel = modelId.ifBlank { provider.defaultModel }
                                    val result = if (provider == AiProvider.GEMINI) {
                                        GeminiClient(candidate, selectedModel).test()
                                    } else {
                                        ProviderApiClient(provider, candidate, selectedModel).test()
                                    }
                                    status = "Connection successful: $result"
                                } catch (failure: Exception) {
                                    status = failure.message ?: "Connection test failed."
                                } finally {
                                    working = false
                                }
                            }
                        },
                        enabled = !working && (key.isNotBlank() || saved),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Test connection", maxLines = 1)
                    }
                }
                if (saved) TextButton(onClick = {
                    runCatching { secrets.remove(secretName) }
                        .onSuccess { saved = false; onSavedChanged(false); status = "Saved API key removed from this device." }
                        .onFailure { status = it.message ?: "Could not remove API key." }
                }) { Text("Remove saved key", color = colors.error) }
                status?.let {
                    Text(
                        it,
                        color = if (it.startsWith("Connection successful") || it.startsWith("API key encrypted") ||
                            it.startsWith("Text brain saved") || it.startsWith("Saved API key removed")
                        ) colors.tertiary else colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
}
