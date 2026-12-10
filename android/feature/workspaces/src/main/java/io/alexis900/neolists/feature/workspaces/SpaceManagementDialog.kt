package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import io.alexis900.neolists.core.designsystem.components.MemberAvatar
import io.alexis900.neolists.core.model.PendingInvitation
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole
import java.time.Instant
import java.time.ZoneId

internal fun WorkspaceRole.canManageSpace(): Boolean =
    this == WorkspaceRole.OWNER || this == WorkspaceRole.ADMIN

/** Mirrors the backend `can_remove_member` rule. */
internal fun canRemoveMember(
    caller: WorkspaceRole,
    target: WorkspaceRole,
    isSelf: Boolean
): Boolean {
    if (isSelf) return caller != WorkspaceRole.OWNER
    return when (caller) {
        WorkspaceRole.OWNER -> target != WorkspaceRole.OWNER
        WorkspaceRole.ADMIN -> target == WorkspaceRole.MEMBER || target == WorkspaceRole.VIEWER
        WorkspaceRole.MEMBER, WorkspaceRole.VIEWER -> false
    }
}

@Composable
internal fun roleLabel(role: WorkspaceRole): String = when (role) {
    WorkspaceRole.OWNER -> stringResource(R.string.role_owner)
    WorkspaceRole.ADMIN -> stringResource(R.string.role_admin)
    WorkspaceRole.MEMBER -> stringResource(R.string.role_member)
    WorkspaceRole.VIEWER -> stringResource(R.string.role_viewer)
}

/**
 * Member management for a shared space: rename, expel/leave, revoke pending
 * invitations and transfer ownership. Destructive choices are confirmed by the
 * caller through the matching callbacks.
 */
@Composable
internal fun SpaceManagementDialog(
    workspace: Workspace,
    members: List<WorkspaceMember>,
    invitations: List<PendingInvitation>,
    currentUserId: String?,
    loadAvatar: suspend (String, String) -> ByteArray?,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onRemoveMember: (WorkspaceMember) -> Unit,
    onLeave: () -> Unit,
    onRevokeInvitation: (PendingInvitation) -> Unit,
    onTransfer: (WorkspaceMember) -> Unit
) {
    val canManage = workspace.myRole.canManageSpace()
    val isOwner = workspace.myRole == WorkspaceRole.OWNER
    var name by remember(workspace.id) { mutableStateOf(workspace.name) }
    val trimmed = name.trim()
    val canSaveName = canManage && trimmed.isNotBlank() && trimmed != workspace.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spaces_manage_title, workspace.name)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canManage) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(R.string.spaces_rename_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = { onRename(trimmed) },
                        enabled = canSaveName
                    ) { Text(stringResource(R.string.spaces_save)) }
                    HorizontalDivider()
                }

                SectionTitle(stringResource(R.string.spaces_members))
                members.forEach { member ->
                    val isSelf = member.userId == currentUserId
                    MemberRow(
                        workspaceId = workspace.id,
                        member = member,
                        isSelf = isSelf,
                        canRemove = canManage &&
                            canRemoveMember(workspace.myRole, member.role, isSelf),
                        loadAvatar = loadAvatar,
                        onRemove = { onRemoveMember(member) }
                    )
                }

                if (canManage) {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider()
                    SectionTitle(stringResource(R.string.spaces_invitations))
                    if (invitations.isEmpty()) {
                        Text(
                            stringResource(R.string.spaces_no_invitations),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        invitations.forEach { invitation ->
                            InvitationRow(
                                invitation = invitation,
                                onRevoke = { onRevokeInvitation(invitation) }
                            )
                        }
                    }
                }

                if (isOwner) {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider()
                    SectionTitle(stringResource(R.string.spaces_transfer))
                    val candidates = members.filter { it.userId != currentUserId }
                    if (candidates.isEmpty()) {
                        Text(
                            stringResource(R.string.spaces_owner_must_transfer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        candidates.forEach { member ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    member.displayName,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                TextButton(onClick = { onTransfer(member) }) {
                                    Text(stringResource(R.string.spaces_transfer_confirm))
                                }
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider()
                    OutlinedButton(
                        onClick = onLeave,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.spaces_leave)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.spaces_close)) }
        }
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun MemberRow(
    workspaceId: String,
    member: WorkspaceMember,
    isSelf: Boolean,
    canRemove: Boolean,
    loadAvatar: suspend (String, String) -> ByteArray?,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MemberAvatar(
            workspaceId = workspaceId,
            member = member,
            loadAvatar = loadAvatar,
            size = 32.dp
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp)
        ) {
            Text(member.displayName, style = MaterialTheme.typography.bodyMedium)
            Text(
                roleLabel(member.role) +
                    if (isSelf) stringResource(R.string.spaces_self_suffix) else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (canRemove) {
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Rounded.PersonRemove,
                    contentDescription = stringResource(R.string.spaces_remove_member),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun InvitationRow(
    invitation: PendingInvitation,
    onRevoke: () -> Unit
) {
    val expires = remember(invitation.expiresAtMillis) {
        Instant.ofEpochMilli(invitation.expiresAtMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toString()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                invitation.invitedEmail ?: stringResource(R.string.spaces_invite_link),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "${roleLabel(invitation.role)} · " +
                    stringResource(R.string.spaces_invite_expires, expires),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onRevoke) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.spaces_revoke_invite),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}
