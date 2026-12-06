package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.ServerInfoRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.CreatedInvite
import io.alexis900.neolists.core.model.ServerInfo
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WorkspacesUiState(
    val session: UserSession? = null,
    val workspaces: List<Workspace> = emptyList(),
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val conflicts: List<SyncConflictNotice> = emptyList(),
    val createdInvite: CreatedInvite? = null,
    val message: String? = null,
    val serverInfo: ServerInfo? = null,
    val serverInfoError: String? = null
)

@HiltViewModel
class WorkspacesViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val syncRepository: SyncRepository,
    private val serverInfoRepository: ServerInfoRepository
) : ViewModel() {
    private val createdInvite = MutableStateFlow<CreatedInvite?>(null)
    private val message = MutableStateFlow<String?>(null)
    private val serverInfo = MutableStateFlow<ServerInfo?>(null)
    private val serverInfoError = MutableStateFlow<String?>(null)

    val uiState: StateFlow<WorkspacesUiState> = combine(
        authRepository.sessionFlow,
        workspaceRepository.observeWorkspaces(),
        syncRepository.syncSummaryFlow,
        syncRepository.observeConflicts(),
        createdInvite,
        message,
        serverInfo,
        serverInfoError
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        WorkspacesUiState(
            session = values[0] as UserSession?,
            workspaces = values[1] as List<Workspace>,
            syncSummary = values[2] as SyncSummary,
            conflicts = values[3] as List<SyncConflictNotice>,
            createdInvite = values[4] as CreatedInvite?,
            message = values[5] as String?,
            serverInfo = values[6] as ServerInfo?,
            serverInfoError = values[7] as String?
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkspacesUiState())

    init {
        refreshServerInfo()
    }

    fun refreshServerInfo() {
        viewModelScope.launch {
            serverInfoRepository.fetchServerInfo().fold(
                onSuccess = {
                    serverInfo.value = it
                    serverInfoError.value = null
                },
                onFailure = {
                    serverInfoError.value = it.message ?: "Server version unavailable"
                }
            )
        }
    }

    fun createSharedSpace(name: String) {
        viewModelScope.launch {
            workspaceRepository.createSharedWorkspace(name).onFailure {
                message.value = it.message ?: "Failed to create space"
            }
        }
    }

    fun generateInvite(workspaceId: String) {
        viewModelScope.launch {
            workspaceRepository.createInvitation(workspaceId, null).fold(
                onSuccess = { createdInvite.value = it },
                onFailure = { message.value = it.message ?: "Failed to create invite" }
            )
        }
    }

    fun dismissInvite() {
        createdInvite.value = null
    }

    fun acceptInvite(code: String) {
        viewModelScope.launch {
            workspaceRepository.acceptInvitation(code).fold(
                onSuccess = { message.value = "Joined ${it.name}" },
                onFailure = { message.value = it.message ?: "Invalid invite code" }
            )
        }
    }

    fun dismissConflict(id: String) {
        viewModelScope.launch { syncRepository.dismissConflict(id) }
    }

    fun syncNow() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }

    fun logout() {
        viewModelScope.launch { authRepository.logout() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspacesScreen(
    appVersion: String,
    appCommit: String,
    viewModel: WorkspacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Spaces") },
                actions = {
                    SyncStatusPill(
                        summary = state.syncSummary,
                        onClick = viewModel::syncNow,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Text(" New shared space")
                    }
                    OutlinedButton(onClick = { showJoinDialog = true }) {
                        Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                        Text(" Join with code")
                    }
                }
            }

            if (state.message != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Text(
                            text = state.message.orEmpty(),
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (state.conflicts.isNotEmpty()) {
                item {
                    Text("Sync notices", style = MaterialTheme.typography.titleSmall)
                }
                items(state.conflicts, key = { it.id }) { conflict ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${conflict.entityType}: ${conflict.reason}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            TextButton(onClick = { viewModel.dismissConflict(conflict.id) }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            items(state.workspaces, key = { it.id }) { ws ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ws.name, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            SpaceKindBadge(kind = ws.kind, spaceName = ws.myRole.wire)
                        }
                        if (ws.kind == WorkspaceKind.SHARED && ws.myRole.canManageInvitations) {
                            OutlinedButton(onClick = { viewModel.generateInvite(ws.id) }) {
                                Text("Invite")
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(12.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Account: ${state.session?.displayName.orEmpty()} (${state.session?.email.orEmpty()})",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Server: ${state.session?.serverUrl.orEmpty()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "App: $appVersion · commit $appCommit",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Server version: ${
                                state.serverInfo?.let { "${it.service} ${it.version}" }
                                    ?: state.serverInfoError
                                    ?: "loading…"
                            }",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = viewModel::syncNow) { Text("Sync now") }
                            TextButton(onClick = viewModel::logout) { Text("Sign out") }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create shared space") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Space name (e.g. Home)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createSharedSpace(name)
                        showCreateDialog = false
                    },
                    enabled = name.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join shared space") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Invite code (nlt_inv_...)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.acceptInvite(code)
                        showJoinDialog = false
                    },
                    enabled = code.isNotBlank()
                ) { Text("Join") }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") }
            }
        )
    }

    val invite = state.createdInvite
    if (invite != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInvite,
            title = { Text("Share invite code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Send this single-use code to your partner:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = invite.inviteCode,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(invite.inviteCode))
                    viewModel.dismissInvite()
                }) { Text("Copy & close") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissInvite) { Text("Close") }
            }
        )
    }
}
