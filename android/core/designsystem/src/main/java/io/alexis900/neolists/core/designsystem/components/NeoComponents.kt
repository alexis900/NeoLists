package io.alexis900.neolists.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.designsystem.R
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind

@Composable
fun SyncStatusPill(
    summary: SyncSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (label, icon, containerColor) = when (summary) {
        SyncSummary.Synced -> Triple(
            stringResource(R.string.sync_synced),
            Icons.Rounded.CloudDone,
            MaterialTheme.colorScheme.secondaryContainer
        )
        SyncSummary.Syncing -> Triple(
            stringResource(R.string.sync_syncing),
            Icons.Rounded.Sync,
            MaterialTheme.colorScheme.primaryContainer
        )
        is SyncSummary.Pending -> Triple(
            stringResource(R.string.sync_pending, summary.count),
            Icons.Rounded.Sync,
            MaterialTheme.colorScheme.tertiaryContainer
        )
        is SyncSummary.Offline -> Triple(
            stringResource(R.string.sync_offline, summary.pendingCount),
            Icons.Rounded.CloudOff,
            MaterialTheme.colorScheme.surfaceVariant
        )
        SyncSummary.AuthExpired -> Triple(
            stringResource(R.string.sync_sign_in),
            Icons.Rounded.ErrorOutline,
            MaterialTheme.colorScheme.errorContainer
        )
        is SyncSummary.AttentionNeeded -> Triple(
            stringResource(R.string.sync_issue),
            Icons.Rounded.ErrorOutline,
            MaterialTheme.colorScheme.errorContainer
        )
    }

    AssistChip(
        onClick = onClick,
        modifier = modifier,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(16.dp)
            )
        },
        shape = CircleShape,
        border = null,
        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = containerColor
        )
    )
}

@Composable
fun WorkspaceSwitcherRow(
    workspaces: List<Workspace>,
    selectedWorkspaceId: String?,
    onSelectWorkspace: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedWorkspaceId == null,
            onClick = { onSelectWorkspace(null) },
            label = { Text(stringResource(R.string.all_spaces)) }
        )
        workspaces.forEach { ws ->
            FilterChip(
                selected = selectedWorkspaceId == ws.id,
                onClick = { onSelectWorkspace(ws.id) },
                leadingIcon = {
                    Icon(
                        imageVector = if (ws.kind == WorkspaceKind.PERSONAL) {
                            Icons.Rounded.Lock
                        } else {
                            Icons.Rounded.Group
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text(ws.name) }
            )
        }
    }
}

@Composable
fun AvatarInitialsBadge(
    displayName: String,
    modifier: Modifier = Modifier
) {
    val initials = displayName.trim()
        .split(" ")
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "?" }

    Surface(
        modifier = modifier.size(28.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = initials,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
fun SpaceKindBadge(
    kind: WorkspaceKind,
    spaceName: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (kind == WorkspaceKind.PERSONAL) Icons.Rounded.Lock else Icons.Rounded.Group,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = spaceName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}
