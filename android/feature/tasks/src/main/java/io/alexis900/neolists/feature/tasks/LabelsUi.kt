package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.Workspace

/** Colour keys understood by the backend and the app. */
val LABEL_COLOR_KEYS = listOf(
    "emerald", "blue", "violet", "amber", "rose", "slate", "teal", "orange"
)

fun labelColor(key: String): Color = when (key) {
    "blue" -> Color(0xFF2563EB)
    "violet" -> Color(0xFF7C3AED)
    "amber" -> Color(0xFFB45309)
    "rose" -> Color(0xFFBE123C)
    "slate" -> Color(0xFF475569)
    "teal" -> Color(0xFF0F766E)
    "orange" -> Color(0xFFC2410C)
    else -> Color(0xFF176B58)
}

@Composable
fun LabelPill(label: Label, modifier: Modifier = Modifier) {
    val color = labelColor(label.colorKey)
    Text(
        text = label.name,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
fun ColorDot(colorKey: String, size: Dp = 10.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(labelColor(colorKey))
    )
}

/** Multi-select chips used in the task detail and quick-create sheets. */
@Composable
fun LabelSelectorRow(
    labels: List<Label>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit
) {
    if (labels.isEmpty()) {
        Text(
            text = stringResource(R.string.labels_empty_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEach { label ->
            FilterChip(
                selected = label.id in selectedIds,
                onClick = { onToggle(label.id) },
                label = { Text(label.name) },
                leadingIcon = { ColorDot(label.colorKey) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelManagerSheet(
    labels: List<Label>,
    workspaces: List<Workspace>,
    initialWorkspaceId: String?,
    onDismiss: () -> Unit,
    onCreate: (workspaceId: String, name: String, colorKey: String) -> Unit,
    onUpdate: (labelId: String, name: String, colorKey: String) -> Unit,
    onDelete: (labelId: String) -> Unit
) {
    var selectedWsId by remember(initialWorkspaceId, workspaces) {
        mutableStateOf(initialWorkspaceId ?: workspaces.firstOrNull()?.id)
    }
    val workspaceLabels = labels.filter { it.workspaceId == selectedWsId }
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableStateOf(LABEL_COLOR_KEYS.first()) }
    var editing by remember { mutableStateOf<Label?>(null) }
    var pendingDelete by remember { mutableStateOf<Label?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.labels_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (workspaces.size > 1) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    workspaces.forEach { ws ->
                        FilterChip(
                            selected = ws.id == selectedWsId,
                            onClick = { selectedWsId = ws.id },
                            label = { Text(ws.name) }
                        )
                    }
                }
            }
            if (selectedWsId != null) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.labels_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(R.string.labels_color_label),
                    style = MaterialTheme.typography.titleSmall
                )
                ColorPickerRow(selected = newColor, onSelect = { newColor = it })
                Button(
                    onClick = {
                        val wsId = selectedWsId
                        if (wsId != null) {
                            onCreate(wsId, newName, newColor)
                            newName = ""
                        }
                    },
                    enabled = newName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.labels_create))
                }
            } else {
                Text(
                    text = stringResource(R.string.labels_choose_space),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (workspaceLabels.isEmpty()) {
                Text(
                    text = stringResource(R.string.labels_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                workspaceLabels.forEach { label ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ColorDot(label.colorKey, size = 12.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = label.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(onClick = { editing = label }) {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.labels_edit_cd)
                            )
                        }
                        IconButton(onClick = { pendingDelete = label }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.labels_delete_cd)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    editing?.let { label ->
        LabelEditDialog(
            label = label,
            onDismiss = { editing = null },
            onSave = { name, colorKey ->
                onUpdate(label.id, name, colorKey)
                editing = null
            }
        )
    }

    pendingDelete?.let { label ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.labels_delete_title)) },
            text = { Text(stringResource(R.string.labels_delete_body, label.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(label.id)
                        pendingDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.labels_delete_action),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.task_due_cancel))
                }
            }
        )
    }
}

@Composable
private fun LabelEditDialog(
    label: Label,
    onDismiss: () -> Unit,
    onSave: (name: String, colorKey: String) -> Unit
) {
    var name by remember(label.id) { mutableStateOf(label.name) }
    var color by remember(label.id) { mutableStateOf(label.colorKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.labels_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.labels_name_label)) },
                    singleLine = true
                )
                ColorPickerRow(selected = color, onSelect = { color = it })
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name, color) },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.task_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.task_due_cancel))
            }
        }
    )
}

@Composable
private fun ColorPickerRow(selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LABEL_COLOR_KEYS.forEach { key ->
            val modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(labelColor(key))
                .clickable { onSelect(key) }
                .let {
                    if (key == selected) {
                        it.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    } else {
                        it
                    }
                }
            Box(modifier = modifier)
        }
    }
}
