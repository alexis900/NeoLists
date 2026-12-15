package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.domain.ExportFormat
import io.alexis900.neolists.core.model.TaskCompletionSummary
import io.alexis900.neolists.core.designsystem.components.ProfileAvatar

@Composable
internal fun AccountSection(
    state: WorkspacesUiState,
    trustUserCa: Boolean,
    onTrustUserCaChange: (Boolean) -> Unit,
    onChangeServer: (String, (String?) -> Unit) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showChangeServer by remember { mutableStateOf(false) }
    var serverDraft by remember(state.session?.serverUrl) {
        mutableStateOf(state.session?.serverUrl.orEmpty())
    }
    var serverError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_profile),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        state.session?.let { session ->
                            ProfileAvatar(
                                bytes = state.avatar,
                                displayName = session.displayName,
                                seed = session.userId,
                                colorKey = session.avatarColor
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(
                                    R.string.spaces_account,
                                    state.session?.displayName.orEmpty(),
                                    state.session?.email.orEmpty()
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val neoidLinked = state.authProviders.contains("oidc_neoid")
                            Text(
                                text = stringResource(
                                    if (neoidLinked) {
                                        R.string.spaces_neoid_connected
                                    } else {
                                        R.string.spaces_neoid_not_connected
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (neoidLinked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                    Text(
                        text = stringResource(
                            R.string.spaces_server,
                            state.session?.serverUrl.orEmpty()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            OutlinedButton(
                onClick = {
                    serverDraft = state.session?.serverUrl.orEmpty()
                    serverError = null
                    showChangeServer = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.settings_change_server))
            }
        }
        item {
            OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.spaces_sign_out))
            }
        }
    }

    if (showChangeServer) {
        AlertDialog(
            onDismissRequest = { showChangeServer = false },
            title = { Text(stringResource(R.string.settings_change_server_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = serverDraft,
                        onValueChange = {
                            serverDraft = it
                            serverError = null
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_trust_user_ca),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.settings_trust_user_ca_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = trustUserCa, onCheckedChange = onTrustUserCaChange)
                    }
                    serverError?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onChangeServer(serverDraft) { error ->
                            if (error == null) {
                                showChangeServer = false
                            } else {
                                serverError = error
                            }
                        }
                    },
                    enabled = serverDraft.isNotBlank()
                ) { Text(stringResource(R.string.spaces_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showChangeServer = false }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }
}

@Composable
internal fun AboutSection(
    appVersion: String,
    appCommit: String,
    state: WorkspacesUiState,
    completion: TaskCompletionSummary,
    onExport: (ExportFormat) -> Unit,
    onRestore: (String) -> Unit,
    onSyncNow: () -> Unit,
    onResync: () -> Unit,
    onDismissConflict: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showResyncConfirm by remember { mutableStateOf(false) }
    val restorePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = readBoundedBackup(context, uri)
            if (text != null) {
                onRestore(text)
            } else {
                android.widget.Toast.makeText(
                    context,
                    R.string.settings_restore_failed,
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_app),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.spaces_app, appVersion, appCommit),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(
                        R.string.spaces_server_version,
                        state.serverInfo?.let { "${it.service} ${it.version}" }
                            ?: state.serverInfoError
                            ?: stringResource(R.string.spaces_loading)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_export_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.settings_export_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onExport(ExportFormat.JSON) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.settings_export_json))
                    }
                    OutlinedButton(
                        onClick = { onExport(ExportFormat.MARKDOWN) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.settings_export_markdown))
                    }
                }
                OutlinedButton(
                    onClick = { showRestoreConfirm = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.settings_restore_button))
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_completion_summary),
                    style = MaterialTheme.typography.titleMedium
                )
                CompletionRow(
                    label = stringResource(R.string.settings_completion_today),
                    count = completion.today
                )
                CompletionRow(
                    label = stringResource(R.string.settings_completion_week),
                    count = completion.lastWeek
                )
                CompletionRow(
                    label = stringResource(R.string.settings_completion_month),
                    count = completion.lastMonth
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_sync_diagnostics),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(
                        R.string.settings_sync_last,
                        lastSyncLabel(state.lastSyncedAtMillis)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.settings_sync_pending, state.pendingSyncCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.conflicts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_sync_no_conflicts),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    state.conflicts.forEach { conflict ->
                        val space = state.workspaces
                            .firstOrNull { it.id == conflict.workspaceId }
                            ?.name
                            .orEmpty()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.settings_sync_conflict,
                                        conflict.entityType,
                                        space
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = conflictReasonLabel(conflict.reason),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDismissConflict(conflict.id) }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(
                                        R.string.settings_sync_dismiss
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        OutlinedButton(onClick = onSyncNow, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.spaces_sync_now))
        }
        OutlinedButton(onClick = { showResyncConfirm = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_resync_button))
        }
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text(stringResource(R.string.settings_restore_title)) },
            text = { Text(stringResource(R.string.settings_restore_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        restorePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                ) {
                    Text(stringResource(R.string.settings_restore_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    if (showResyncConfirm) {
        AlertDialog(
            onDismissRequest = { showResyncConfirm = false },
            title = { Text(stringResource(R.string.settings_resync_button)) },
            text = { Text(stringResource(R.string.settings_resync_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResyncConfirm = false
                        onResync()
                    }
                ) {
                    Text(stringResource(R.string.settings_resync_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResyncConfirm = false }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }
}

@Composable
private fun CompletionRow(label: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** How long ago the last pull finished. */
@Composable
private fun lastSyncLabel(millis: Long?): String {
    if (millis == null) return stringResource(R.string.settings_sync_never)
    val minutes = ((System.currentTimeMillis() - millis) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.settings_sync_just_now)
        minutes < 60 -> stringResource(R.string.settings_sync_minutes_ago, minutes)
        minutes < 24 * 60 -> stringResource(R.string.settings_sync_hours_ago, minutes / 60)
        else -> stringResource(R.string.settings_sync_days_ago, minutes / (24 * 60))
    }
}

@Composable
private fun conflictReasonLabel(reason: String): String = when (reason) {
    "deleted_wins" -> stringResource(R.string.settings_conflict_deleted_wins)
    "merged_stale_base_version" -> stringResource(R.string.settings_conflict_stale_base)
    "entity_already_exists" -> stringResource(R.string.settings_conflict_exists)
    else -> reason
}


private const val MAX_BACKUP_BYTES = 5 * 1024 * 1024

private fun readBoundedBackup(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) return null
                output.write(buffer, 0, read)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()
