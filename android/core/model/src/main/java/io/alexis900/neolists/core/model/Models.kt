package io.alexis900.neolists.core.model

enum class WorkspaceKind(val wire: String) {
    PERSONAL("personal"),
    SHARED("shared");

    companion object {
        fun fromWire(value: String): WorkspaceKind =
            entries.firstOrNull { it.wire == value } ?: SHARED
    }
}

enum class WorkspaceRole(val wire: String) {
    OWNER("owner"),
    ADMIN("admin"),
    MEMBER("member"),
    VIEWER("viewer");

    val canWriteItems: Boolean
        get() = this == OWNER || this == ADMIN || this == MEMBER

    val canManageInvitations: Boolean
        get() = this == OWNER || this == ADMIN

    companion object {
        fun fromWire(value: String): WorkspaceRole =
            entries.firstOrNull { it.wire == value } ?: MEMBER
    }
}

enum class TaskStatus(val wire: String) {
    OPEN("open"),
    COMPLETED("completed");

    companion object {
        fun fromWire(value: String): TaskStatus =
            entries.firstOrNull { it.wire == value } ?: OPEN
    }
}

enum class TaskPriority(val wire: String) {
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    companion object {
        fun fromWire(value: String): TaskPriority =
            entries.firstOrNull { it.wire == value } ?: NONE
    }
}

enum class ListKind(val wire: String) {
    CHECKLIST("checklist"),
    SHOPPING("shopping");

    companion object {
        fun fromWire(value: String): ListKind =
            entries.firstOrNull { it.wire == value } ?: CHECKLIST
    }
}

enum class LocalSyncState {
    SYNCED,
    PENDING_CREATE,
    PENDING_UPDATE,
    PENDING_DELETE,
    CONFLICT
}

sealed interface SyncSummary {
    data object Synced : SyncSummary
    data object Syncing : SyncSummary
    data class Pending(val count: Int) : SyncSummary
    data class Offline(val pendingCount: Int) : SyncSummary
    data object AuthExpired : SyncSummary
    data class AttentionNeeded(val message: String) : SyncSummary
}

data class ServerInfo(
    val service: String,
    val version: String,
    val authProviders: List<String>,
    val maxSyncBatchSize: Int
)

data class UserSession(
    val serverUrl: String,
    val userId: String,
    val email: String?,
    val displayName: String,
    val avatarColor: String,
    val avatarUrl: String? = null,
    val deviceId: String,
    val isExpired: Boolean = false
)

data class Workspace(
    val id: String,
    val kind: WorkspaceKind,
    val name: String,
    val iconKey: String,
    val ownerUserId: String,
    val myRole: WorkspaceRole,
    val version: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)

data class WorkspaceMember(
    val id: String,
    val workspaceId: String,
    val userId: String,
    val displayName: String,
    val avatarColor: String,
    val role: WorkspaceRole,
    val hasAvatar: Boolean = false
)

/** A pending invitation that owners/admins can review and revoke. */
data class PendingInvitation(
    val id: String,
    val workspaceId: String,
    val invitedEmail: String?,
    val role: WorkspaceRole,
    val expiresAtMillis: Long,
    val createdAtMillis: Long
)

data class Task(
    val id: String,
    val workspaceId: String,
    val createdByUserId: String,
    val assignedToUserId: String?,
    val updatedByUserId: String,
    val title: String,
    val notes: String,
    val status: TaskStatus,
    val priority: TaskPriority,
    val dueAtMillis: Long?,
    val completedAtMillis: Long?,
    val position: Double,
    val version: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState,
    val labelIds: List<String> = emptyList(),
    val parentTaskId: String? = null,
    val recurrence: TaskRecurrence? = null,
    val deletedAtMillis: Long? = null,
    val isHabit: Boolean = false,
    val habitKind: HabitKind = HabitKind.BUILD,
    val habitTarget: Int? = null,
    val habitUnit: String? = null
)

/** A workspace-scoped tag that can be attached to tasks. */
data class Label(
    val id: String,
    val workspaceId: String,
    val name: String,
    val colorKey: String,
    val version: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)

data class TaskList(
    val id: String,
    val workspaceId: String,
    val createdByUserId: String,
    val updatedByUserId: String,
    val title: String,
    val kind: ListKind,
    val colorKey: String,
    val version: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState,
    val openItemCount: Int = 0,
    val totalItemCount: Int = 0
)

data class ListItem(
    val id: String,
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
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)

data class CreatedInvite(
    val invitationId: String,
    val workspaceId: String,
    val inviteCode: String,
    val expiresAtIso: String
)

data class SyncConflictNotice(
    val id: String,
    val workspaceId: String,
    val entityType: String,
    val entityId: String,
    val reason: String,
    val createdAtMillis: Long
)

/** Tasks completed in the last day, week and month. */
data class TaskCompletionSummary(
    val today: Int = 0,
    val lastWeek: Int = 0,
    val lastMonth: Int = 0
)

/** `BUILD` accumulates progress; `QUIT` records relapses of something to avoid. */
enum class HabitKind {
    BUILD,
    QUIT;

    companion object {
        fun fromWire(value: String?): HabitKind =
            if (value.equals("quit", ignoreCase = true)) QUIT else BUILD
    }
}

/** One recorded amount (or relapse) for a habit on a given day. */
data class HabitEntry(
    val id: String,
    val workspaceId: String,
    val taskId: String,
    val entryDate: java.time.LocalDate,
    val amount: Int,
    val createdByUserId: String,
    val createdAtMillis: Long,
    val localSyncState: LocalSyncState
)
