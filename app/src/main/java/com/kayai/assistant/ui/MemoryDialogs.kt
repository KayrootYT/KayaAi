package com.kayai.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kayai.assistant.KayaTextField
import com.kayai.assistant.data.KayaSkillEntity

@Composable
internal fun ClearMemoriesDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear all memories?") },
        text = { Text("This permanently removes all locally saved memory notes.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Clear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun SkillConflictDialog(
    prompt: SkillConflictPrompt,
    onCancel: () -> Unit,
    onReplace: () -> Unit,
    onKeepBoth: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Duplicate skill name") },
        text = {
            Text("\"${prompt.parsed.name}\" naam ki skill pehle se saved hai. Kya karna hai?\n\nReplace = purani wali update ho jayegi.\nDono rakho = nayi alag copy banegi.\nCancel = ye file skip hogi.")
        },
        confirmButton = {
            Row {
                TextButton(onClick = onReplace) { Text("Replace") }
                TextButton(onClick = onKeepBoth) { Text("Dono rakho") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
internal fun ViewSkillDialog(skill: KayaSkillEntity, onDismiss: () -> Unit, onEdit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(skill.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (skill.description.isNotBlank()) {
                    Text(skill.description, color = colors.onSurfaceVariant, fontSize = 12.sp)
                    HorizontalDivider(color = colors.onSurface.copy(alpha = 0.10f))
                }
                Text(
                    skill.instructions,
                    color = colors.onSurface,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()).height(300.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = onEdit) { Text("Edit") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun EditSkillDialog(
    state: SkillEditorState,
    onStateChange: (SkillEditorState) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (state.id == null) "New skill" else "Edit skill") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KayaTextField(
                    value = state.name,
                    onValueChange = { onStateChange(state.copy(name = it.take(80))) },
                    label = "Skill name",
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                KayaTextField(
                    value = state.description,
                    onValueChange = { onStateChange(state.copy(description = it.take(240))) },
                    label = "Description",
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2
                )
                KayaTextField(
                    value = state.instructions,
                    onValueChange = { onStateChange(state.copy(instructions = it)) },
                    label = "Instructions",
                    modifier = Modifier.fillMaxWidth().height(190.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = state.name.isNotBlank() && state.instructions.isNotBlank(),
                onClick = onSave
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun DeleteSkillDialog(skill: KayaSkillEntity, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete skill?") },
        text = { Text("\"${skill.name}\" permanently delete ho jayegi.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Delete", color = colors.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
