package com.kayai.assistant.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kayai.assistant.ai.AiProvider
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.GeminiClient
import com.kayai.assistant.ai.ProviderApiClient
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.KayaParsedSkill
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillFileLoad
import com.kayai.assistant.data.KayaSkillImporter
import com.kayai.assistant.data.KayaSkillMarkdown
import com.kayai.assistant.data.SkillConflictChoice
import com.kayai.assistant.data.MemoryStore
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.guardian.VoiceGuardianSettings
import com.kayai.assistant.security.SecureSecretStore
import com.kayai.assistant.voice.LegacyVoiceModelCleanup
import com.kayai.assistant.voice.KayaVoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.util.Locale
import com.kayai.assistant.ui.KayaBottomDock
import com.kayai.assistant.*

@Composable
internal fun ChatScreen(secrets: SecureSecretStore, initialPrompt: String? = null, onInitialPromptConsumed: () -> Unit = {}) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { ChatStore(context) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var busyStatus by remember { mutableStateOf("Kaya soch rahi hai…") }
    var error by remember { mutableStateOf<String?>(null) }
    var activeEmotion by remember { mutableStateOf(KayAiEmotion.NEUTRAL) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun sendPrompt(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || busy) return
        draft = ""
        error = null
        val phoneAction = PhoneActionDispatcher.execute(context, cleanPrompt)
        if (phoneAction.handled) {
            if (!phoneAction.speakReply) {
                val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
                messages.add(userMessage)
                store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
                return
            }
            val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
            messages.add(userMessage)
            store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
            val actionReply = ChatMessage(System.currentTimeMillis() + 1, phoneAction.message, false)
            messages.add(actionReply)
            val visibleActionText = com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(actionReply.text)
            messages[messages.lastIndex] = actionReply.copy(text = visibleActionText)
            store.append(StoredMessage(actionReply.id, visibleActionText, false, actionReply.id))
            return
        }
        val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
        messages.add(userMessage)
        activeJob = scope.launch {
            busy = true
            busyStatus = "Soch rahi hoon…"
            try {
                val result = FeatureAiService.converse(
                    context,
                    cleanPrompt,
                    persistToChatStore = true,
                    onProgress = { busyStatus = it }
                )
                val displayText = buildString {
                    append(result.text)
                    val notes = result.actionNotes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    if (notes.isNotEmpty()) {
                        append("\n\n")
                        append(notes.take(6).joinToString("\n") { "• $it" })
                    }
                    val sources = result.webSources.distinctBy { it.url }.take(3)
                    if (sources.isNotEmpty()) {
                        append("\n\nSources:\n")
                        append(sources.joinToString("\n") { "• ${it.title.take(80)} — ${it.url}" })
                    }
                }
                val reply = ChatMessage(
                    System.currentTimeMillis(),
                    com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(displayText),
                    false
                )
                messages.add(reply)
                activeEmotion = result.style.emotion
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                error = "Response cancelled."
                throw cancelled
            } catch (failure: Exception) {
                messages.removeAll { it.id == userMessage.id }
                error = failure.message ?: "Unable to get a response. Check your connection and API key."
            } finally {
                busy = false
                activeJob = null
            }
        }
    }

    val chatListState = rememberLazyListState()
    // Chat hamesha latest message par rakho: naya message aate hi bottom par scroll.
    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) {
            val lastIndex = messages.lastIndex + if (busy) 1 else 0
            runCatching { chatListState.animateScrollToItem(lastIndex.coerceAtLeast(0)) }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            store.load().map {
                ChatMessage(
                    it.id,
                    com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(it.text),
                    it.fromUser
                )
            }
        }
        messages.clear()
        messages.addAll(loaded)
        if (!initialPrompt.isNullOrBlank()) {
            sendPrompt(initialPrompt)
            onInitialPromptConsumed()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        KayaTopBar(
            title = "Kaya Chat",
            subtitle = if (messages.isEmpty()) "Baatein local save hoti hain" else "${messages.size} messages • saved locally",
            trailing = {
                TextButton(
                    onClick = { store.clear(); messages.clear(); error = null },
                    enabled = !busy && messages.isNotEmpty()
                ) { Text("Clear", fontWeight = FontWeight.SemiBold) }
            }
        )
        if (messages.isEmpty()) {
            // Friendly empty state with quick starter prompts
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                KayaLotus(Modifier.size(84.dp))
                Spacer(Modifier.height(8.dp))
                Text("Namaste! Main Kaya hoon", color = colors.onBackground, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Kuch bhi poochho, ya neeche se ek quick prompt chuno.",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    KayaChip("Aaj ka plan", false, { sendPrompt("Aaj ke din ka ek chhota plan banao.") }, icon = Icons.Outlined.AutoAwesome)
                    KayaChip("Mera digest", false, { sendPrompt("digest") }, icon = Icons.Outlined.Layers)
                    KayaChip("Yaad rakho…", false, { draft = "Yaad rakho: " }, icon = Icons.Outlined.Favorite)
                }
            }
        } else {
            val showScrollDown by remember { derivedStateOf { chatListState.canScrollForward } }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = chatListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message, if (message.fromUser) KayAiEmotion.NEUTRAL else activeEmotion)
                    }
                    if (busy) item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
                            Text(busyStatus, color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
                if (showScrollDown) {
                    FilledIconButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    chatListState.animateScrollToItem(messages.lastIndex.coerceAtLeast(0))
                                }
                            }
                        },
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp).size(44.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary, contentColor = colors.onPrimary
                        )
                    ) {
                        Text("↓", fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    }
                }
            }
        }
        error?.let {
            Text(
                it,
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        GlassCard(Modifier.fillMaxWidth().padding(vertical = 8.dp), corner = 26.dp, strong = true) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                KayaTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = "Message KayAI",
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    enabled = !busy
                )
                Spacer(Modifier.width(8.dp))
                if (busy) {
                    OutlinedButton(
                        onClick = { activeJob?.cancel() },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) { Text("Stop") }
                } else {
                    FilledIconButton(
                        onClick = { sendPrompt(draft) },
                        enabled = draft.isNotBlank(),
                        shape = CircleShape,
                        modifier = Modifier.padding(bottom = 4.dp).size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            disabledContainerColor = colors.primary.copy(alpha = 0.28f),
                            disabledContentColor = colors.onPrimary.copy(alpha = 0.6f)
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send message", modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubble(message: ChatMessage, emotion: KayAiEmotion = KayAiEmotion.NEUTRAL) {
    val colors = MaterialTheme.colorScheme
    val clipboardContext = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!message.fromUser) {
            KayaHologramAvatar(
                male = remember(clipboardContext) { KayaAvatarCharacterPref.read(clipboardContext) == KayaAvatarCharacter.MALE },
                state = KayaVoiceState.IDLE,
                level = 0f,
                accent = Color(0xFFC59BFF),
                modifier = Modifier.size(34.dp),
                emotion = emotion,
            )
            Spacer(Modifier.width(8.dp))
        }
        val palette = rememberGlassPalette()
        val shape = RoundedCornerShape(
            topStart = 22.dp,
            topEnd = 22.dp,
            bottomStart = if (message.fromUser) 22.dp else 8.dp,
            bottomEnd = if (message.fromUser) 8.dp else 22.dp
        )
        val fill = if (message.fromUser) {
            Brush.verticalGradient(listOf(Color(0xFF2E8BFF), Color(0xFF5E6BFF), Color(0xFFA95CFF)))
        } else {
            Brush.verticalGradient(
                listOf(
                    palette.surfaceStrong.copy(alpha = (palette.surfaceStrong.alpha * 1.25f).coerceAtMost(0.86f)),
                    palette.surface.copy(alpha = (palette.surface.alpha * 1.05f).coerceAtMost(0.80f))
                )
            )
        }
        val bubbleRim: Brush = if (message.fromUser) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.18f)))
        } else {
            palette.specularRim
        }
        Box(
            Modifier
                .fillMaxWidth(0.84f)
                .clip(shape)
                .background(fill)
                .background(
                    if (message.fromUser) {
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.Transparent, Color.Black.copy(alpha = 0.10f)))
                    } else {
                        palette.topSheen
                    }
                )
                .border(BorderStroke(1.dp, bubbleRim), shape)
                .combinedClickable(
                    onClick = { },
                    onLongClick = {
                        val cm = clipboardContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("KayaAI message", message.text))
                        Toast.makeText(clipboardContext, "Message copy ho gaya", Toast.LENGTH_SHORT).show()
                    }
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                com.kayai.assistant.ai.KayAiEmotionEngine.stripLeadingTag(message.text),
                color = if (message.fromUser) Color.White else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 21.sp
            )
        }
    }
}
