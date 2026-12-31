package com.kayai.assistant.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.*
import com.kayai.assistant.ai.FeatureAiService
import com.kayai.assistant.ai.KayAiEmotion
import com.kayai.assistant.ai.KayAiEmotionEngine
import com.kayai.assistant.data.ChatStore
import com.kayai.assistant.data.ChatThread
import com.kayai.assistant.data.StoredMessage
import com.kayai.assistant.security.SecureSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val UserBubbleShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
private val AssistantBubbleShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
private val UserBubbleFill = Brush.verticalGradient(listOf(Color(0xFF2E8BFF), Color(0xFF5E6BFF), Color(0xFFA95CFF)))
private val UserBubbleRim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.56f), Color.White.copy(alpha = 0.16f)))
private val AvatarBadgeBrush = Brush.linearGradient(listOf(Color(0xFF4AD9FF), Color(0xFF8C6BFF)))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreen(
    secrets: SecureSecretStore,
    initialPrompt: String? = null,
    onInitialPromptConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { ChatStore(context) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val threads = remember { mutableStateListOf<ChatThread>() }
    var activeThread by remember { mutableStateOf<ChatThread?>(null) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var busyStatus by remember { mutableStateOf("Kaya soch rahi hai…") }
    var error by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Hoisted once per ChatScreen instead of re-allocating on every LazyColumn row.
    val palette = rememberGlassPalette()
    val assistantBubbleFill = remember(palette) {
        Brush.verticalGradient(
            listOf(
                palette.surfaceStrong.copy(alpha = (palette.surfaceStrong.alpha * 1.25f).coerceAtMost(0.86f)),
                palette.surface.copy(alpha = (palette.surface.alpha * 1.05f).coerceAtMost(0.80f))
            )
        )
    }

    fun applyThreadToUi(thread: ChatThread, allThreads: List<ChatThread>) {
        activeThread = thread
        threads.clear()
        threads.addAll(allThreads)
        messages.clear()
        messages.addAll(
            thread.messages.map {
                ChatMessage(it.id, KayAiEmotionEngine.stripLeadingTag(it.text), it.fromUser)
            }
        )
    }

    fun refreshFromStoreAsync() {
        scope.launch {
            val (active, list) = withContext(Dispatchers.IO) {
                store.activeThread() to store.threads()
            }
            applyThreadToUi(active, list)
        }
    }

    fun openNewWindow(withReferenceFromCurrent: Boolean = false) {
        if (busy) return
        error = null
        scope.launch {
            val (created, list) = withContext(Dispatchers.IO) {
                val refId = if (withReferenceFromCurrent) activeThread?.id else null
                val next = store.startNewThread(referenceFromThreadId = refId)
                next to store.threads()
            }
            applyThreadToUi(created, list)
            if (withReferenceFromCurrent && created.referenceSummary.isNotBlank()) {
                Toast.makeText(context, "New window khul gayi (old chat reference ke saath)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun switchToThread(threadId: String) {
        if (busy) return
        error = null
        showHistory = false
        scope.launch {
            val (selected, list) = withContext(Dispatchers.IO) {
                store.selectThread(threadId) to store.threads()
            }
            applyThreadToUi(selected, list)
        }
    }

    fun deleteThreadById(threadId: String) {
        if (busy) return
        scope.launch {
            val (nextActive, list) = withContext(Dispatchers.IO) {
                store.deleteThread(threadId) to store.threads()
            }
            applyThreadToUi(nextActive, list)
        }
    }

    fun sendPrompt(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || busy) return
        draft = ""
        error = null
        activeJob = scope.launch {
            // Auto-open a new window with the old chat's reference once the fixed limit is hit.
            val rolled = if (com.kayai.assistant.data.KayaChatHistoryState.isEnabled(context)) {
                withContext(Dispatchers.IO) { store.rolloverIfFull() }
            } else null
            if (rolled != null) {
                val list = withContext(Dispatchers.IO) { store.threads() }
                applyThreadToUi(rolled, list)
                Toast.makeText(
                    context,
                    "Chat limit (${ChatStore.MAX_MESSAGES_PER_WINDOW}) full — old chat reference ke saath new window khul gayi.",
                    Toast.LENGTH_SHORT
                ).show()
            }

            val phoneAction = withContext(Dispatchers.IO) { PhoneActionDispatcher.execute(context, cleanPrompt) }
            if (phoneAction.handled) {
                val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
                messages.add(userMessage)
                withContext(Dispatchers.IO) {
                    store.append(StoredMessage(userMessage.id, cleanPrompt, true, userMessage.id))
                }
                if (phoneAction.speakReply) {
                    val cleanReply = KayAiEmotionEngine.stripLeadingTag(phoneAction.message)
                    val actionReply = ChatMessage(System.currentTimeMillis() + 1, cleanReply, false)
                    messages.add(actionReply)
                    withContext(Dispatchers.IO) {
                        store.append(StoredMessage(actionReply.id, cleanReply, false, actionReply.id))
                    }
                }
                refreshFromStoreAsync()
                return@launch
            }

            val userMessage = ChatMessage(System.currentTimeMillis(), cleanPrompt, true)
            messages.add(userMessage)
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
                    KayAiEmotionEngine.stripLeadingTag(displayText),
                    false
                )
                messages.add(reply)
                refreshFromStoreAsync()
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
    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) {
            val lastIndex = messages.lastIndex + if (busy) 1 else 0
            runCatching { chatListState.scrollToItem(lastIndex.coerceAtLeast(0)) }
        }
    }

    LaunchedEffect(Unit) {
        val (active, list) = withContext(Dispatchers.IO) {
            store.activeThread() to store.threads()
        }
        applyThreadToUi(active, list)
        if (!initialPrompt.isNullOrBlank()) {
            sendPrompt(initialPrompt)
            onInitialPromptConsumed()
        }
    }

    val historyEnabled by com.kayai.assistant.data.KayaChatHistoryState.enabled.collectAsState()
    val windowCount = messages.size
    val windowLimit = ChatStore.MAX_MESSAGES_PER_WINDOW
    val windowFull = windowCount >= windowLimit
    val nearLimit = windowCount >= windowLimit - 6
    val parentThread = activeThread?.parentThreadId?.let { pid -> threads.firstOrNull { it.id == pid } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        KayaTopBar(
            title = activeThread?.title?.takeIf { it != "New Chat" } ?: "Kaya Chat",
            subtitle = when {
                !historyEnabled -> "Chat History OFF • Settings se ON karo"
                windowFull -> "Window full ($windowCount/$windowLimit) • next msg opens new window"
                nearLimit -> "$windowCount/$windowLimit messages • limit close"
                windowCount == 0 -> "Fast single window • auto history (${threads.size})"
                else -> "$windowCount/$windowLimit messages • smooth mode"
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (historyEnabled) {
                        IconButton(
                            onClick = { showHistory = true },
                            enabled = !busy,
                            modifier = Modifier.iosPressFeedback(enabled = !busy)
                        ) {
                            Icon(Icons.Outlined.History, contentDescription = "Chat history", tint = colors.onSurface)
                        }
                    }
                    IconButton(
                        onClick = { openNewWindow(withReferenceFromCurrent = false) },
                        enabled = !busy,
                        modifier = Modifier.iosPressFeedback(enabled = !busy)
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "New chat", tint = colors.primary)
                    }
                }
            }
        )

        // Banner showing reference back to the previous window when auto-continued.
        if (activeThread?.referenceSummary?.isNotBlank() == true) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clickable(enabled = parentThread != null && !busy) {
                        parentThread?.id?.let { switchToThread(it) }
                    }
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.History, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (parentThread != null) {
                            "Old chat reference linked: \"${parentThread.title}\" (tap to view)"
                        } else {
                            "Old chat reference active — Kaya remembers context"
                        },
                        color = colors.onSurface,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Inline notice when the current window reaches its fixed limit.
        if (windowFull) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFFFFB347).copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Color(0xFFFFB347).copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Limit $windowLimit/$windowLimit reached — next msg opens new window with reference.",
                        color = colors.onSurface,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { openNewWindow(withReferenceFromCurrent = true) }, enabled = !busy) {
                        Text("New", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        if (messages.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                KayaLotus(Modifier.size(84.dp))
                Spacer(Modifier.height(8.dp))
                Text("Namaste! Main Kaya hoon", color = colors.onBackground, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Kuch bhi poochho — har window mein $windowLimit messages ki smooth limit hai, uske baad reference ke saath naya window auto khulega.",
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
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    items(
                        items = messages,
                        key = { it.id },
                        contentType = { if (it.fromUser) "user" else "assistant" }
                    ) { message ->
                        MessageBubble(
                            message = message,
                            assistantFill = assistantBubbleFill,
                            assistantRim = palette.specularRim
                        )
                    }
                    if (busy) item(key = "typing-indicator", contentType = "busy") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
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
                                    chatListState.scrollToItem(messages.lastIndex.coerceAtLeast(0))
                                }
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp).size(42.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary, contentColor = colors.onPrimary
                        )
                    ) {
                        Text("↓", fontSize = 19.sp, fontWeight = FontWeight.Bold)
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

    if (showHistory) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showHistory = false },
            sheetState = sheetState,
            containerColor = colors.surface
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("Chat History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${threads.size} window(s) • max $windowLimit messages per window",
                            color = colors.onSurfaceVariant,
                            fontSize = 11.5.sp
                        )
                    }
                    Button(onClick = {
                        showHistory = false
                        openNewWindow(withReferenceFromCurrent = false)
                    }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Chat")
                    }
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(threads, key = { it.id }) { thread ->
                        val isActive = thread.id == activeThread?.id
                        val lastPreview = thread.messages.lastOrNull()?.text
                            ?.let { KayAiEmotionEngine.stripLeadingTag(it) }
                            ?.replace(Regex("\\s+"), " ")
                            ?.take(72)
                            .orEmpty()
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isActive) colors.primary.copy(alpha = 0.14f) else colors.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                if (isActive) 1.5.dp else 1.dp,
                                if (isActive) colors.primary else colors.outline.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.fillMaxWidth().clickable { switchToThread(thread.id) }
                        ) {
                            Row(
                                Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        thread.title,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (lastPreview.isNotBlank()) {
                                        Text(
                                            lastPreview,
                                            fontSize = 12.sp,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    val refTag = if (thread.referenceSummary.isNotBlank()) " • Ref" else ""
                                    Text(
                                        "${thread.messages.size}/$windowLimit msgs • ${formatShortTime(thread.updatedAt)}$refTag",
                                        fontSize = 11.sp,
                                        color = if (isActive) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.8f)
                                    )
                                }
                                IconButton(onClick = { deleteThreadById(thread.id) }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete chat",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (threads.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = { confirmClearAll = true },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Clear all history", color = colors.error)
                    }
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Saari chat history delete karein?") },
            text = { Text("Saari saved chat windows permanently delete ho jayengi.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    showHistory = false
                    scope.launch {
                        val fresh = withContext(Dispatchers.IO) { store.clearAllThreads() }
                        applyThreadToUi(fresh, listOf(fresh))
                    }
                }) { Text("Delete all", color = colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") }
            }
        )
    }
}

private fun formatShortTime(millis: Long): String {
    if (millis <= 0L) return ""
    val diff = System.currentTimeMillis() - millis
    return when {
        diff < 60_000L -> "Just now"
        diff < 3_600_000L -> "${diff / 60_000L}m ago"
        diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
        else -> SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(millis))
    }
}

/**
 * Lightweight, zero-animation chat bubble so LazyColumn scrolls smoothly at 60/120fps.
 * Emotion tags are pre-stripped before entering UI state, and brushes/shapes are hoisted.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubble(
    message: ChatMessage,
    emotion: KayAiEmotion = KayAiEmotion.NEUTRAL,
    assistantFill: Brush? = null,
    assistantRim: Brush? = null,
) {
    val colors = MaterialTheme.colorScheme
    val clipboardContext = LocalContext.current
    val fallbackPalette = if (assistantFill == null || assistantRim == null) rememberGlassPalette() else null
    val resolvedFill = if (message.fromUser) {
        UserBubbleFill
    } else {
        assistantFill ?: Brush.verticalGradient(
            listOf(
                fallbackPalette!!.surfaceStrong.copy(alpha = (fallbackPalette.surfaceStrong.alpha * 1.25f).coerceAtMost(0.86f)),
                fallbackPalette.surface.copy(alpha = (fallbackPalette.surface.alpha * 1.05f).coerceAtMost(0.80f))
            )
        )
    }
    val resolvedRim = if (message.fromUser) UserBubbleRim else (assistantRim ?: fallbackPalette!!.specularRim)
    val shape = if (message.fromUser) UserBubbleShape else AssistantBubbleShape

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!message.fromUser) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(AvatarBadgeBrush),
                contentAlignment = Alignment.Center
            ) {
                Text("K", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier
                .fillMaxWidth(0.84f)
                .clip(shape)
                .background(resolvedFill)
                .border(BorderStroke(1.dp, resolvedRim), shape)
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
                message.text,
                color = if (message.fromUser) Color.White else colors.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 21.sp
            )
        }
    }
}
