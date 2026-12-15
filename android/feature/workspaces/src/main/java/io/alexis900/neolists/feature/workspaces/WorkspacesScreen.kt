package io.alexis900.neolists.feature.workspaces

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.alexis900.neolists.core.designsystem.components.MemberAvatar
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.ExportDocument
import io.alexis900.neolists.core.domain.ExportFormat
import io.alexis900.neolists.core.domain.ExportRepository
import io.alexis900.neolists.core.domain.ServerInfoRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.CreatedInvite
import io.alexis900.neolists.core.model.PendingInvitation
import io.alexis900.neolists.core.model.ServerInfo
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.TaskCompletionSummary
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import io.alexis900.neolists.core.designsystem.components.NeoEmptyState

data class WorkspacesUiState(
    val session: UserSession? = null,
    val workspaces: List<Workspace> = emptyList(),
    val membersByWorkspace: Map<String, List<WorkspaceMember>> = emptyMap(),
    val invitationsByWorkspace: Map<String, List<PendingInvitation>> = emptyMap(),
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val conflicts: List<SyncConflictNotice> = emptyList(),
    val createdInvite: CreatedInvite? = null,
    val message: String? = null,
    val serverInfo: ServerInfo? = null,
    val serverInfoError: String? = null,
    val authProviders: List<String> = emptyList(),
    val avatar: ByteArray? = null,
    val pendingSyncCount: Int = 0,
    val lastSyncedAtMillis: Long? = null,
    val completion: TaskCompletionSummary = TaskCompletionSummary(),
    val exportDocument: ExportDocument? = null,
    val restoreMessage: String? = null,
    val purgeMessage: String? = null
)

@HiltViewModel
class WorkspacesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val taskRepository: TaskRepository,
    private val exportRepository: ExportRepository,
    private val syncRepository: SyncRepository,
    private val serverInfoRepository: ServerInfoRepository
) : ViewModel() {
    private val createdInvite = MutableStateFlow<CreatedInvite?>(null)
    private val message = MutableStateFlow<String?>(null)
    private val serverInfo = MutableStateFlow<ServerInfo?>(null)
    private val serverInfoError = MutableStateFlow<String?>(null)
    private val authProviders = MutableStateFlow<List<String>>(emptyList())
    private val avatarBytes = MutableStateFlow<ByteArray?>(null)
    private val invitationsByWorkspace =
        MutableStateFlow<Map<String, List<PendingInvitation>>>(emptyMap())
    private val exportDocument = MutableStateFlow<ExportDocument?>(null)
    private val restoreMessage = MutableStateFlow<String?>(null)
    private val purgeMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<WorkspacesUiState> = combine(
        authRepository.sessionFlow,
        workspaceRepository.observeWorkspaces(),
        workspaceRepository.observeAllMembers(),
        syncRepository.syncSummaryFlow,
        syncRepository.observeConflicts(),
        createdInvite,
        message,
        serverInfo,
        serverInfoError,
        authProviders,
        avatarBytes,
        invitationsByWorkspace,
        syncRepository.pendingCountFlow,
        syncRepository.observeLastSyncedAtMillis(),
        taskRepository.observeCompletionSummary(),
        exportDocument,
        restoreMessage,
        purgeMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        WorkspacesUiState(
            session = values[0] as UserSession?,
            workspaces = values[1] as List<Workspace>,
            membersByWorkspace = (values[2] as List<WorkspaceMember>).groupBy { it.workspaceId },
            syncSummary = values[3] as SyncSummary,
            conflicts = values[4] as List<SyncConflictNotice>,
            createdInvite = values[5] as CreatedInvite?,
            message = values[6] as String?,
            serverInfo = values[7] as ServerInfo?,
            serverInfoError = values[8] as String?,
            authProviders = values[9] as List<String>,
            avatar = values[10] as ByteArray?,
            invitationsByWorkspace = values[11] as Map<String, List<PendingInvitation>>,
            pendingSyncCount = values[12] as Int,
            lastSyncedAtMillis = values[13] as Long?,
            completion = values[14] as TaskCompletionSummary,
            exportDocument = values[15] as ExportDocument?,
            restoreMessage = values[16] as String?,
            purgeMessage = values[17] as String?
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkspacesUiState())

    init {
        refreshServerInfo()
        refreshAuthProviders()
        viewModelScope.launch {
            authRepository.sessionFlow.collect { session ->
                if (session == null) {
                    avatarBytes.value = null
                } else if (avatarBytes.value == null) {
                    avatarBytes.value = authRepository.loadAvatar().getOrNull()
                }
            }
        }
        viewModelScope.launch {
            val refreshed = mutableSetOf<String>()
            workspaceRepository.observeWorkspaces().collect { workspaces ->
                workspaces
                    .filter { it.kind == WorkspaceKind.SHARED }
                    .map { it.id }
                    .filter { refreshed.add(it) }
                    .forEach { id -> workspaceRepository.refreshMembers(id) }
            }
        }
    }

    fun refreshAuthProviders() {
        viewModelScope.launch {
            authRepository.linkedAuthProviders().onSuccess {
                authProviders.value = it
            }
        }
    }

    suspend fun loadMemberAvatar(workspaceId: String, userId: String): ByteArray? =
        workspaceRepository.loadMemberAvatar(workspaceId, userId).getOrNull()

    fun refreshServerInfo() {
        viewModelScope.launch {
            serverInfoRepository.fetchServerInfo().fold(
                onSuccess = {
                    serverInfo.value = it
                    serverInfoError.value = null
                },
                onFailure = {
                    serverInfoError.value =
                        it.message ?: context.getString(R.string.spaces_server_version_unavailable)
                }
            )
        }
    }

    fun createSharedSpace(name: String) {
        viewModelScope.launch {
            workspaceRepository.createSharedWorkspace(name).onFailure {
                message.value = it.message ?: context.getString(R.string.spaces_failed_create)
            }
        }
    }

    fun generateInvite(workspaceId: String, invitedEmail: String? = null) {
        viewModelScope.launch {
            workspaceRepository.createInvitation(workspaceId, invitedEmail).fold(
                onSuccess = {
                    createdInvite.value = it
                    if (invitedEmail != null) {
                        message.value = context.getString(R.string.spaces_invite_sent, invitedEmail)
                    }
                },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_invite)
                }
            )
        }
    }

    fun dismissInvite() {
        createdInvite.value = null
    }

    fun acceptInvite(code: String) {
        viewModelScope.launch {
            workspaceRepository.acceptInvitation(code).fold(
                onSuccess = { message.value = context.getString(R.string.spaces_joined, it.name) },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_invalid_invite)
                }
            )
        }
    }

    fun deleteWorkspace(workspaceId: String) {
        viewModelScope.launch {
            workspaceRepository.deleteWorkspace(workspaceId).onFailure {
                message.value = it.message ?: context.getString(R.string.spaces_failed_delete)
            }
        }
    }

    fun loadInvitations(workspaceId: String) {
        viewModelScope.launch {
            workspaceRepository.listInvitations(workspaceId).onSuccess { invitations ->
                invitationsByWorkspace.value =
                    invitationsByWorkspace.value + (workspaceId to invitations)
            }
        }
    }

    fun renameWorkspace(workspaceId: String, name: String) {
        viewModelScope.launch {
            workspaceRepository.renameWorkspace(workspaceId, name).fold(
                onSuccess = { message.value = context.getString(R.string.spaces_renamed) },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_rename)
                }
            )
        }
    }

    fun removeMember(workspaceId: String, member: WorkspaceMember) {
        viewModelScope.launch {
            workspaceRepository.removeMember(workspaceId, member.userId).fold(
                onSuccess = {
                    message.value = context.getString(R.string.spaces_member_removed)
                    workspaceRepository.refreshMembers(workspaceId)
                },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_member)
                }
            )
        }
    }

    fun leaveWorkspace(workspaceId: String, userId: String) {
        viewModelScope.launch {
            workspaceRepository.removeMember(workspaceId, userId).fold(
                onSuccess = { message.value = context.getString(R.string.spaces_left) },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_member)
                }
            )
        }
    }

    fun revokeInvitation(workspaceId: String, invitationId: String) {
        viewModelScope.launch {
            workspaceRepository.revokeInvitation(workspaceId, invitationId).fold(
                onSuccess = { loadInvitations(workspaceId) },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_revoke)
                }
            )
        }
    }

    fun transferOwnership(workspaceId: String, targetUserId: String) {
        viewModelScope.launch {
            workspaceRepository.transferOwnership(workspaceId, targetUserId).fold(
                onSuccess = {
                    message.value = context.getString(R.string.spaces_transferred)
                    workspaceRepository.refreshMembers(workspaceId)
                },
                onFailure = {
                    message.value = it.message ?: context.getString(R.string.spaces_failed_transfer)
                }
            )
        }
    }

    fun syncNow() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }

    fun export(format: ExportFormat) {
        viewModelScope.launch {
            runCatching { exportRepository.export(format) }
                .onSuccess { exportDocument.value = it }
                .onFailure {
                    message.value = it.message ?: context.getString(R.string.settings_export_failed)
                }
        }
    }

    fun clearExport() {
        exportDocument.value = null
    }

    fun restoreBackup(json: String) {
        viewModelScope.launch {
            exportRepository.restore(json)
                .onSuccess { result ->
                    val base = context.getString(
                        R.string.settings_restore_done,
                        result.imported,
                        result.skipped
                    )
                    restoreMessage.value = if (result.missingWorkspaces > 0) {
                        base + " · " + context.getString(
                            R.string.settings_restore_missing_workspaces,
                            result.missingWorkspaces
                        )
                    } else {
                        base
                    }
                }
                .onFailure {
                    restoreMessage.value = it.message
                        ?: context.getString(R.string.settings_restore_failed)
                }
        }
    }

    fun clearRestoreMessage() {
        restoreMessage.value = null
    }

    fun resyncFromScratch() {
        viewModelScope.launch { syncRepository.resyncFromScratch() }
    }

    fun purge(workspaceId: String, scope: io.alexis900.neolists.core.model.PurgeScope) {
        viewModelScope.launch {
            workspaceRepository.purge(workspaceId, scope)
                .onSuccess { deleted ->
                    purgeMessage.value = context.getString(R.string.settings_admin_done, deleted)
                }
                .onFailure {
                    purgeMessage.value = it.message
                        ?: context.getString(R.string.settings_admin_failed)
                }
        }
    }

    fun clearPurgeMessage() {
        purgeMessage.value = null
    }

    fun dismissConflict(conflictId: String) {
        viewModelScope.launch { syncRepository.dismissConflict(conflictId) }
    }

    fun logout() {
        viewModelScope.launch { authRepository.logout() }
    }

    fun changeServer(url: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            authRepository.changeServer(url).fold(
                onSuccess = { onResult(null) },
                onFailure = {
                    onResult(
                        if (it is IllegalArgumentException) {
                            it.message ?: context.getString(R.string.settings_change_server_failed)
                        } else {
                            context.getString(R.string.settings_change_server_failed)
                        }
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspacesScreen(
    viewModel: WorkspacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var workspaceToDelete by remember { mutableStateOf<Workspace?>(null) }
    var managedWorkspaceId by remember { mutableStateOf<String?>(null) }
    var removal by remember { mutableStateOf<Pair<Workspace, WorkspaceMember>?>(null) }
    var transfer by remember { mutableStateOf<Pair<Workspace, WorkspaceMember>?>(null) }
    var leaveTarget by remember { mutableStateOf<Workspace?>(null) }
    var inviteWorkspace by remember { mutableStateOf<Workspace?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spaces_title)) },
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
                        Text(stringResource(R.string.spaces_new_shared))
                    }
                    OutlinedButton(onClick = { showJoinDialog = true }) {
                        Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                        Text(stringResource(R.string.spaces_join_code))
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
                    Text(
                        stringResource(R.string.spaces_sync_notices),
                        style = MaterialTheme.typography.titleSmall
                    )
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
                                Text(stringResource(R.string.spaces_dismiss))
                            }
                        }
                    }
                }
            }

            if (state.workspaces.isEmpty()) {
                item {
                    NeoEmptyState(
                        title = stringResource(R.string.spaces_empty_title),
                        body = stringResource(R.string.spaces_empty_body),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            items(state.workspaces, key = { it.id }) { ws ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ws.name, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            val roleLabel = when (ws.myRole) {
                                WorkspaceRole.OWNER -> stringResource(R.string.role_owner)
                                WorkspaceRole.ADMIN -> stringResource(R.string.role_admin)
                                WorkspaceRole.MEMBER -> stringResource(R.string.role_member)
                                WorkspaceRole.VIEWER -> stringResource(R.string.role_viewer)
                            }
                            SpaceKindBadge(kind = ws.kind, spaceName = roleLabel)
                            if (ws.kind == WorkspaceKind.SHARED) {
                                val members = state.membersByWorkspace[ws.id].orEmpty()
                                if (members.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy((-8).dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        members.take(5).forEach { member ->
                                            MemberAvatar(
                                                workspaceId = ws.id,
                                                member = member,
                                                loadAvatar = viewModel::loadMemberAvatar,
                                                ringColor = MaterialTheme.colorScheme.surface,
                                                contentDescription = member.displayName
                                            )
                                        }
                                        if (members.size > 5) {
                                            MemberOverflowBadge(count = members.size - 5)
                                        }
                                    }
                                }
                            }
                        }
                        if (ws.kind == WorkspaceKind.SHARED) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (ws.myRole.canManageInvitations) {
                                    OutlinedButton(onClick = { inviteWorkspace = ws }) {
                                        Text(stringResource(R.string.spaces_invite))
                                    }
                                }
                                IconButton(onClick = {
                                    managedWorkspaceId = ws.id
                                    viewModel.loadInvitations(ws.id)
                                }) {
                                    Icon(
                                        Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.spaces_manage)
                                    )
                                }
                                if (ws.myRole == WorkspaceRole.OWNER) {
                                    IconButton(onClick = { workspaceToDelete = ws }) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = stringResource(R.string.spaces_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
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
            title = { Text(stringResource(R.string.spaces_create_title)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.spaces_space_name)) },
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
                ) { Text(stringResource(R.string.spaces_create)) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text(stringResource(R.string.spaces_join_title)) },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(stringResource(R.string.spaces_invite_code)) },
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
                ) { Text(stringResource(R.string.spaces_join)) }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    val inviteTarget = inviteWorkspace
    if (inviteTarget != null) {
        var email by remember(inviteTarget.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { inviteWorkspace = null },
            title = { Text(stringResource(R.string.spaces_invite)) },
            text = {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.spaces_invite_email_label)) },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.generateInvite(
                        inviteTarget.id,
                        email.trim().ifEmpty { null }
                    )
                    inviteWorkspace = null
                }) { Text(stringResource(R.string.spaces_invite)) }
            },
            dismissButton = {
                TextButton(onClick = { inviteWorkspace = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    val invite = state.createdInvite
    if (invite != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInvite,
            title = { Text(stringResource(R.string.spaces_share_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.spaces_share_body),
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
                }) { Text(stringResource(R.string.spaces_copy_close)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissInvite) {
                    Text(stringResource(R.string.spaces_close))
                }
            }
        )
    }

    val pendingDelete = workspaceToDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { workspaceToDelete = null },
            title = { Text(stringResource(R.string.spaces_delete_title)) },
            text = { Text(stringResource(R.string.spaces_delete_body, pendingDelete.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteWorkspace(pendingDelete.id)
                        workspaceToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.spaces_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { workspaceToDelete = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    val managed = managedWorkspaceId?.let { id -> state.workspaces.firstOrNull { it.id == id } }
    if (managed != null) {
        SpaceManagementDialog(
            workspace = managed,
            members = state.membersByWorkspace[managed.id].orEmpty(),
            invitations = state.invitationsByWorkspace[managed.id].orEmpty(),
            currentUserId = state.session?.userId,
            loadAvatar = viewModel::loadMemberAvatar,
            onDismiss = { managedWorkspaceId = null },
            onRename = { viewModel.renameWorkspace(managed.id, it) },
            onRemoveMember = { member ->
                managedWorkspaceId = null
                removal = managed to member
            },
            onLeave = {
                managedWorkspaceId = null
                leaveTarget = managed
            },
            onRevokeInvitation = { viewModel.revokeInvitation(managed.id, it.id) },
            onTransfer = { member ->
                managedWorkspaceId = null
                transfer = managed to member
            }
        )
    }

    removal?.let { (workspace, member) ->
        AlertDialog(
            onDismissRequest = { removal = null },
            title = { Text(stringResource(R.string.spaces_remove_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.spaces_remove_confirm_body,
                        member.displayName,
                        workspace.name
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.removeMember(workspace.id, member)
                        removal = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.spaces_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { removal = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    leaveTarget?.let { workspace ->
        AlertDialog(
            onDismissRequest = { leaveTarget = null },
            title = { Text(stringResource(R.string.spaces_leave_confirm_title)) },
            text = { Text(stringResource(R.string.spaces_leave_confirm_body, workspace.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        state.session?.let { viewModel.leaveWorkspace(workspace.id, it.userId) }
                        leaveTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text(stringResource(R.string.spaces_leave)) }
            },
            dismissButton = {
                TextButton(onClick = { leaveTarget = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }

    transfer?.let { (workspace, member) ->
        AlertDialog(
            onDismissRequest = { transfer = null },
            title = { Text(stringResource(R.string.spaces_transfer_title)) },
            text = {
                Text(
                    stringResource(R.string.spaces_transfer_body) +
                        "\n\n" + member.displayName
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.transferOwnership(workspace.id, member.userId)
                    transfer = null
                }) { Text(stringResource(R.string.spaces_transfer_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { transfer = null }) {
                    Text(stringResource(R.string.spaces_cancel))
                }
            }
        )
    }
}

/** `+N` chip that closes a member avatar stack. */
@Composable
private fun MemberOverflowBadge(count: Int, size: Dp = 28.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "+$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
