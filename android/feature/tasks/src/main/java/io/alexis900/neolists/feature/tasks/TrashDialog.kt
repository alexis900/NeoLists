package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.Workspace
import java.time.Instant
import java.time.ZoneId

/** Lists soft-deleted tasks and lets the user restore them. */
@Composable
internal fun TrashDialog(
    tasks: List<Task>,
    workspaces: List<Workspace>,
    onDismiss: () -> Unit,
    onRestore: (String) -> Unit
) {
    val workspaceNames = workspaces.associate { it.id to it.name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tasks_trash)) },
        text = {
            if (tasks.isEmpty()) {
                Text(
                    stringResource(R.string.tasks_trash_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(tasks, key = { it.id }) { task ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(task.title, style = MaterialTheme.typography.bodyMedium)
                                val deleted = Instant.ofEpochMilli(
                                    task.deletedAtMillis ?: task.updatedAtMillis
                                )
                                    .atZone(ZoneId.systemDefault())
                                    .toLocalDate()
                                    .toString()
                                Text(
                                    text = workspaceNames[task.workspaceId].orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(R.string.tasks_deleted_on, deleted),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { onRestore(task.id) }) {
                                Text(stringResource(R.string.tasks_restore))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.tasks_close))
            }
        }
    )
}
