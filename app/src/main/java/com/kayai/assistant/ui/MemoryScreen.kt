package com.kayai.assistant.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.data.KayaParsedSkill
import com.kayai.assistant.data.KayaSkillEntity
import com.kayai.assistant.data.KayaSkillFileLoad
import com.kayai.assistant.data.KayaSkillImporter
import com.kayai.assistant.data.KayaSkillMarkdown
import com.kayai.assistant.data.SkillConflictChoice
import com.kayai.assistant.data.MemoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kayai.assistant.*

internal data class SkillConflictPrompt(
    val parsed: KayaParsedSkill,
    val existing: KayaSkillEntity,
    val decision: CompletableDeferred<SkillConflictChoice>,
)

internal data class SkillEditorState(
    val id: Long? = null,
    val name: String = "",
    val description: String = "",
    val instructions: String = "",
)

@Composable
internal fun MemoryScreen(store: MemoryStore) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val learningStore = remember { com.kayai.assistant.voice.LocalVoiceLearningStore(context) }
    val memories = remember { mutableStateListOf<String>() }
    val skills = remember { mutableStateListOf<KayaSkillEntity>() }
    var draft by remember { mutableStateOf("") }
    var skillName by remember { mutableStateOf("") }
    var skillInstruction by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var learnedCount by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importStatus by remember { mutableStateOf<String?>(null) }
    var importErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var conflictPrompt by remember { mutableStateOf<SkillConflictPrompt?>(null) }
    var viewingSkill by remember { mutableStateOf<KayaSkillEntity?>(null) }
    var editingSkill by remember { mutableStateOf<SkillEditorState?>(null) }
    var deletingSkill by remember { mutableStateOf<KayaSkillEntity?>(null) }
    val autoLearnEnabled = remember { learningStore.isAutoLearningEnabled() }

    fun reloadSkills() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { LocalSkills.allSkills(context) }
            skills.clear()
            skills.addAll(loaded)
        }
    }

    LaunchedEffect(Unit) {
        val (loadedMemories, loadedSkills, learned) = withContext(Dispatchers.IO) {
            Triple(store.all(), LocalSkills.allSkills(context), learningStore.learnedTranscriptCount())
        }
        memories.clear(); memories.addAll(loadedMemories)
        skills.clear(); skills.addAll(loadedSkills)
        learnedCount = learned
    }

    val skillPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        importStatus = null
        importErrors = emptyList()
        scope.launch {
            val parsedSkills = mutableListOf<KayaParsedSkill>()
            val failures = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    when (val loaded = KayaSkillImporter.load(context, uri)) {
                        is KayaSkillFileLoad.Error -> failures += "${loaded.fileName}: ${loaded.message}"
                        is KayaSkillFileLoad.Success -> {
                            when (val parsed = KayaSkillMarkdown.parse(loaded.fileName, loaded.text, loaded.byteSize)) {
                                is KayaSkillMarkdown.Result.Success -> parsedSkills += parsed.skill
                                is KayaSkillMarkdown.Result.Failure -> failures += "${loaded.fileName}: ${parsed.message}"
                            }
                        }
                    }
                }
            }
            var importedCount = 0
            var skippedCount = 0
            for (parsed in parsedSkills) {
                val existing = withContext(Dispatchers.IO) {
                    LocalSkills.findSkillsByName(context, parsed.name).firstOrNull()
                }
                if (existing == null) {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { LocalSkills.insertParsedSkill(context, parsed) }.isSuccess
                    }
                    if (ok) importedCount++ else failures += "${parsed.name}: save nahi ho paya"
                } else {
                    val decision = CompletableDeferred<SkillConflictChoice>()
                    conflictPrompt = SkillConflictPrompt(parsed, existing, decision)
                    val choice = decision.await()
                    when (choice) {
                        SkillConflictChoice.REPLACE -> {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { LocalSkills.replaceSkill(context, existing.id, parsed) != null }.getOrDefault(false)
                            }
                            if (ok) importedCount++ else failures += "${parsed.name}: replace nahi ho paya"
                        }
                        SkillConflictChoice.KEEP_BOTH -> {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { LocalSkills.insertWithUniqueName(context, parsed) }.isSuccess
                            }
                            if (ok) importedCount++ else failures += "${parsed.name}: dono save nahi ho paye"
                        }
                        SkillConflictChoice.CANCEL -> skippedCount++
                    }
                }
            }
            reloadSkills()
            val parts = mutableListOf<String>()
            if (importedCount > 0) parts += "$importedCount skill import ho gayi"
            if (skippedCount > 0) parts += "$skippedCount duplicate skip ki"
            if (failures.isNotEmpty()) parts += "${failures.size} file fail hui"
            importStatus = parts.joinToString(", ").ifBlank { "Koi file import nahi hui." }
            importErrors = failures
            importing = false
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 10.dp, bottom = 24.dp)
    ) {
        item {
            KayaTopBar(
                title = "Memory",
                subtitle = "Kaya ki yaadein, skills aur style",
                trailing = { KayaTag(if (autoLearnEnabled) "Style ON" else "Style OFF", if (autoLearnEnabled) colors.tertiary else colors.onSurfaceVariant) }
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KayaStatTile(
                    title = "Yaadein", value = "${memories.size}", caption = "saved notes",
                    accent = colors.primary, icon = Icons.Outlined.Favorite, modifier = Modifier.weight(1f)
                )
                KayaStatTile(
                    title = "Skills", value = "${skills.size}", caption = "custom kaam",
                    accent = colors.secondary, icon = Icons.Outlined.AutoAwesome, modifier = Modifier.weight(1f)
                )
                KayaStatTile(
                    title = "Style", value = "$learnedCount", caption = "voice lines",
                    accent = colors.tertiary, icon = Icons.Outlined.RecordVoiceOver, modifier = Modifier.weight(1f)
                )
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaIconBadge(Icons.Outlined.Favorite, listOf(Color(0xFF5FD7FF), Color(0xFF7C6BFF)), size = 34.dp, iconSize = 16.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Saved memories", color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Ye Voice + Chat dono mein use hoti hain", color = colors.onSurfaceVariant, fontSize = 11.sp)
                        }
                        TextButton(onClick = { confirmClear = true }, enabled = memories.isNotEmpty()) { Text("Clear all", fontSize = 12.sp) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            label = "Nayi yaad likho…",
                            modifier = Modifier.weight(1f),
                            maxLines = 3
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(
                            onClick = {
                                scope.launch {
                                    val all = withContext(Dispatchers.IO) {
                                        runCatching { store.add(draft); store.all() }.getOrNull()
                                    }
                                    if (all != null) {
                                        memories.clear(); memories.addAll(all); draft = ""
                                    }
                                }
                            },
                            enabled = draft.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier.size(46.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                                disabledContainerColor = colors.primary.copy(alpha = 0.28f)
                            )
                        ) { Icon(Icons.Outlined.Add, contentDescription = "Add memory") }
                    }
                }
            }
        }
        if (memories.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Text(
                    "Abhi koi memory save nahi hai. Upar likhkar Add dabao ya Kaya se bolo \"yaad rakho…\"",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
        items(memories) { memory ->
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(8.dp).background(colors.primary.copy(alpha = 0.85f), CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Text(memory, Modifier.weight(1f), color = colors.onSurface, fontSize = 13.sp, lineHeight = 19.sp)
                    TextButton(onClick = {
                        scope.launch {
                            val all = withContext(Dispatchers.IO) { store.remove(memory); store.all() }
                            memories.clear(); memories.addAll(all)
                        }
                    }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory", tint = colors.error.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            KayaSectionHeader("Kaya Skills", "SKILL.md upload karo ya custom skill banao. Chat/Voice mein \"skill <name>\" bolo.")
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), corner = 26.dp, strong = true) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KayaGradientButton(
                        text = if (importing) "Import kar raha hoon…" else "SKILL.md files upload karo",
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = !importing,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            skillPicker.launch(arrayOf("text/*", "application/octet-stream"))
                        }
                    )
                    Text(
                        "Ek saath multiple .md files chuno. YAML front matter se name/description, baaki text instructions. Max 100 KB per file.",
                        color = colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                    importStatus?.let { status ->
                        Text(status, color = if (importErrors.isEmpty()) colors.tertiary else colors.error, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    importErrors.forEach { error ->
                        Text("• $error", color = colors.error, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    HorizontalDivider(color = colors.onSurface.copy(alpha = 0.10f))
                    KayaTextField(
                        value = skillName,
                        onValueChange = { skillName = it.take(80) },
                        label = "Skill name (e.g. morning brief)",
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    KayaTextField(
                        value = skillInstruction,
                        onValueChange = { skillInstruction = it.take(5000) },
                        label = "Kaya ko kya karna hai?",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4
                    )
                    KayaGradientButton(
                        text = "Save skill",
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = skillName.isNotBlank() && skillInstruction.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val ok = runCatching { LocalSkills.saveSkill(context, skillName, skillInstruction) }.isSuccess
                                if (ok) withContext(Dispatchers.Main) {
                                    skillName = ""; skillInstruction = ""
                                    reloadSkills()
                                }
                            }
                        }
                    )
                }
            }
        }
        if (skills.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Text(
                    "Abhi koi skill saved nahi hai. Upar se SKILL.md upload karo.",
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
        items(skills, key = { "skill_${it.id}" }) { skill ->
            GlassCard(Modifier.fillMaxWidth(), corner = 20.dp) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KayaIconBadge(Icons.Outlined.AutoAwesome, listOf(Color(0xFF5FD7FF), Color(0xFFB45CFF)), size = 34.dp, iconSize = 16.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(skill.name, color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 2)
                            if (skill.description.isNotBlank()) {
                                Text(skill.description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            }
                        }
                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { checked ->
                                scope.launch(Dispatchers.IO) {
                                    LocalSkills.setSkillEnabled(context, skill.id, checked)
                                    withContext(Dispatchers.Main) { reloadSkills() }
                                }
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = colors.onPrimary, checkedTrackColor = colors.primary)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewingSkill = skill }) {
                            Icon(Icons.Outlined.Visibility, contentDescription = "View skill", tint = colors.primary, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("View", fontSize = 11.sp)
                        }
                        TextButton(onClick = {
                            editingSkill = SkillEditorState(skill.id, skill.name, skill.description, skill.instructions)
                        }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit skill", tint = colors.secondary, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit", fontSize = 11.sp)
                        }
                        TextButton(onClick = { deletingSkill = skill }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete skill", tint = colors.error.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete", fontSize = 11.sp, color = colors.error)
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) ClearMemoriesDialog(
        onDismiss = { confirmClear = false },
        onConfirm = {
            scope.launch {
                withContext(Dispatchers.IO) { store.clear() }
                memories.clear()
                confirmClear = false
            }
        }
    )
    conflictPrompt?.let { prompt ->
        SkillConflictDialog(
            prompt = prompt,
            onCancel = {
                conflictPrompt = null
                if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.CANCEL)
            },
            onReplace = {
                conflictPrompt = null
                if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.REPLACE)
            },
            onKeepBoth = {
                conflictPrompt = null
                if (!prompt.decision.isCompleted) prompt.decision.complete(SkillConflictChoice.KEEP_BOTH)
            }
        )
    }
    viewingSkill?.let { skill ->
        ViewSkillDialog(
            skill = skill,
            onDismiss = { viewingSkill = null },
            onEdit = {
                viewingSkill = null
                editingSkill = SkillEditorState(skill.id, skill.name, skill.description, skill.instructions)
            }
        )
    }
    editingSkill?.let { state ->
        EditSkillDialog(
            state = state,
            onStateChange = { editingSkill = it },
            onDismiss = { editingSkill = null },
            onSave = {
                editingSkill = null
                scope.launch(Dispatchers.IO) {
                    val saved = if (state.id == null) {
                        runCatching {
                            LocalSkills.insertWithUniqueName(
                                context,
                                KayaParsedSkill(state.name, state.description, state.instructions)
                            )
                        }.isSuccess
                    } else {
                        val existing = LocalSkills.findSkillById(context, state.id)
                        existing != null && LocalSkills.updateSkill(
                            context,
                            existing.copy(
                                name = state.name,
                                description = state.description,
                                instructions = state.instructions,
                            )
                        )
                    }
                    if (saved) withContext(Dispatchers.Main) { reloadSkills() }
                }
            }
        )
    }
    deletingSkill?.let { skill ->
        DeleteSkillDialog(
            skill = skill,
            onDismiss = { deletingSkill = null },
            onConfirm = {
                deletingSkill = null
                scope.launch(Dispatchers.IO) {
                    LocalSkills.deleteSkillById(context, skill.id)
                    withContext(Dispatchers.Main) { reloadSkills() }
                }
            }
        )
    }
}
