package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.PurgeScope
import io.alexis900.neolists.core.model.Workspace

/**
 * Profile-level maintenance: wipes only the signed-in user's own data, never
 * what other members created.
 */
@Composable
internal fun AdminSection(
    workspaces: List<Workspace>,
    onPurge: (workspaceId: String, scope: PurgeScope) -> Unit,
    modifier: Modifier = Modifier
) {
    var pending by remember { mutableStateOf<PendingPurge?>(null) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_admin_intro),
            style = MaterialTheme.typography.bodyMedium
        )
        workspaces.forEach { workspace ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = workspace.name,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { pending = PendingPurge(workspace, PurgeScope.TASKS) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.settings_admin_tasks))
                        }
                        OutlinedButton(
                            onClick = { pending = PendingPurge(workspace, PurgeScope.HABITS) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.settings_admin_habits))
                        }
                    }
                    OutlinedButton(
                        onClick = { pending = PendingPurge(workspace, PurgeScope.LISTS) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.settings_admin_lists))
                    }
                }
            }
        }
    }

    pending?.let { target ->
        val scopeLabel = when (target.scope) {
            PurgeScope.TASKS -> stringResource(R.string.settings_admin_tasks_lower)
            PurgeScope.HABITS -> stringResource(R.string.settings_admin_habits_lower)
            PurgeScope.LISTS -> stringResource(R.string.settings_admin_lists_lower)
        }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.settings_admin_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_admin_confirm_body,
                        scopeLabel,
                        target.workspace.name
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onPurge(target.workspace.id, target.scope)
                    pending = null
                }) {
                    Text(stringResource(R.string.settings_admin_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }
}

private data class PendingPurge(val workspace: Workspace, val scope: PurgeScope)
