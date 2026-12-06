package io.alexis900.neolists.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val name: String,
    val iconKey: String,
    val ownerUserId: String,
    val myRole: String,
    val version: Long,
    val serverSeq: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(): Workspace = Workspace(
        id = id,
        kind = WorkspaceKind.fromWire(kind),
        name = name,
        iconKey = iconKey,
        ownerUserId = ownerUserId,
        myRole = WorkspaceRole.fromWire(myRole),
        version = version,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(
    tableName = "workspace_members",
    indices = [Index(value = ["workspaceId"])]
)
data class WorkspaceMemberEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val userId: String,
    val displayName: String,
    val avatarColor: String,
    val role: String,
    val status: String,
    val version: Long,
    val serverSeq: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?
) {
    fun toDomain(): WorkspaceMember = WorkspaceMember(
        id = id,
        workspaceId = workspaceId,
        userId = userId,
        displayName = displayName,
        avatarColor = avatarColor,
        role = WorkspaceRole.fromWire(role)
    )
}

@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["workspaceId", "status"]),
        Index(value = ["deletedAtMillis"])
    ]
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val createdByUserId: String,
    val assignedToUserId: String?,
    val updatedByUserId: String,
    val title: String,
    val notes: String,
    val status: String,
    val priority: String,
    val dueAtMillis: Long?,
    val completedAtMillis: Long?,
    val completedByUserId: String?,
    val position: Double,
    val version: Long,
    val serverSeq: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(): Task = Task(
        id = id,
        workspaceId = workspaceId,
        createdByUserId = createdByUserId,
        assignedToUserId = assignedToUserId,
        updatedByUserId = updatedByUserId,
        title = title,
        notes = notes,
        status = TaskStatus.fromWire(status),
        priority = TaskPriority.fromWire(priority),
        dueAtMillis = dueAtMillis,
        completedAtMillis = completedAtMillis,
        position = position,
        version = version,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(
    tableName = "lists",
    indices = [Index(value = ["workspaceId"])]
)
data class TaskListEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val createdByUserId: String,
    val updatedByUserId: String,
    val title: String,
    val kind: String,
    val colorKey: String,
    val archivedAtMillis: Long?,
    val version: Long,
    val serverSeq: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(openCount: Int = 0, totalCount: Int = 0): TaskList = TaskList(
        id = id,
        workspaceId = workspaceId,
        createdByUserId = createdByUserId,
        updatedByUserId = updatedByUserId,
        title = title,
        kind = ListKind.fromWire(kind),
        colorKey = colorKey,
        version = version,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState),
        openItemCount = openCount,
        totalItemCount = totalCount
    )
}

@Entity(
    tableName = "list_items",
    indices = [
        Index(value = ["listId"]),
        Index(value = ["workspaceId"])
    ]
)
data class ListItemEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val workspaceId: String,
    val createdByUserId: String,
    val updatedByUserId: String,
    val label: String,
    val quantityText: String?,
    val category: String?,
    val isChecked: Boolean,
    val checkedAtMillis: Long?,
    val checkedByUserId: String?,
    val position: Double,
    val version: Long,
    val serverSeq: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(): ListItem = ListItem(
        id = id,
        listId = listId,
        workspaceId = workspaceId,
        createdByUserId = createdByUserId,
        updatedByUserId = updatedByUserId,
        label = label,
        quantityText = quantityText,
        category = category,
        isChecked = isChecked,
        checkedAtMillis = checkedAtMillis,
        checkedByUserId = checkedByUserId,
        position = position,
        version = version,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(
    tableName = "sync_operations",
    indices = [
        Index(value = ["status", "createdAtMillis"]),
        Index(value = ["entityId"])
    ]
)
data class SyncOperationEntity(
    @PrimaryKey val operationId: String,
    val workspaceId: String,
    val entityType: String,
    val entityId: String,
    val opType: String,
    val baseVersion: Long?,
    val payloadJson: String,
    val status: String, // pending | failed_permanent
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAtMillis: Long
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val key: String = "global",
    val lastServerSeq: Long = 0,
    val lastSyncedAtMillis: Long? = null
)

@Entity(tableName = "sync_conflicts")
data class SyncConflictEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val entityType: String,
    val entityId: String,
    val reason: String,
    val createdAtMillis: Long
)
