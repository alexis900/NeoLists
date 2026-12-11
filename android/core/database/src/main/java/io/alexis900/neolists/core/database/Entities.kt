package io.alexis900.neolists.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitEntry
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitReminder
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.TaskRecurrence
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
    val deletedAtMillis: Long?,
    @ColumnInfo(defaultValue = "0") val hasAvatar: Boolean = false
) {
    fun toDomain(): WorkspaceMember = WorkspaceMember(
        id = id,
        workspaceId = workspaceId,
        userId = userId,
        displayName = displayName,
        avatarColor = avatarColor,
        role = WorkspaceRole.fromWire(role),
        hasAvatar = hasAvatar
    )
}

@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["workspaceId", "status", "completedAtMillis"]),
        Index(value = ["workspaceId", "parentTaskId"]),
        Index(value = ["workspaceId", "dueAtMillis"]),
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
    val localSyncState: String,
    @ColumnInfo(defaultValue = "''") val labelIds: String = "",
    val parentTaskId: String? = null,
    val recurrence: String? = null,
    @ColumnInfo(defaultValue = "0") val isHabit: Boolean = false,
    @ColumnInfo(defaultValue = "'build'") val habitKind: String = "build",
    val habitTarget: Int? = null,
    val habitUnit: String? = null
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
        localSyncState = LocalSyncState.valueOf(localSyncState),
        labelIds = decodeLabelIds(labelIds),
        parentTaskId = parentTaskId,
        recurrence = TaskRecurrence.fromWire(recurrence),
        deletedAtMillis = deletedAtMillis,
        isHabit = isHabit,
        habitKind = HabitKind.fromWire(habitKind),
        habitTarget = habitTarget,
        habitUnit = habitUnit
    )
}

@Entity(
    tableName = "labels",
    indices = [Index(value = ["workspaceId"])]
)
data class LabelEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val name: String,
    val colorKey: String,
    val version: Long,
    val serverSeq: Long,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(): Label = Label(
        id = id,
        workspaceId = workspaceId,
        name = name,
        colorKey = colorKey,
        version = version,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

/** Labels are stored as a comma-separated list of UUIDs on the task row. */
fun encodeLabelIds(labelIds: List<String>): String =
    labelIds.filter { it.isNotBlank() }.distinct().joinToString(",")

fun decodeLabelIds(raw: String): List<String> =
    if (raw.isBlank()) emptyList() else raw.split(",").filter { it.isNotBlank() }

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

@Entity(
    tableName = "habit_entries",
    indices = [
        Index(value = ["taskId", "entryDate"]),
        Index(value = ["workspaceId"])
    ]
)
data class HabitEntryEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val taskId: String,
    /** ISO date, `yyyy-MM-dd`. */
    val entryDate: String,
    val amount: Int,
    val createdByUserId: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val serverSeq: Long,
    val localSyncState: String
) {
    fun toDomain(): HabitEntry = HabitEntry(
        id = id,
        workspaceId = workspaceId,
        taskId = taskId,
        entryDate = java.time.LocalDate.parse(entryDate),
        amount = amount,
        createdByUserId = createdByUserId,
        createdAtMillis = createdAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

fun encodeDaysOfWeek(days: List<Int>): String =
    days.filter { it in 1..7 }.distinct().sorted().joinToString(",")

fun decodeDaysOfWeek(raw: String): List<Int> =
    if (raw.isBlank()) emptyList() else raw.split(",").mapNotNull { it.toIntOrNull() }

@Entity(
    tableName = "habits",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["ownerUserId"])
    ]
)
data class HabitEntity(
    @PrimaryKey val id: String,
    val workspaceId: String?,
    val ownerUserId: String,
    val categoryId: String?,
    val name: String,
    val description: String,
    val iconKey: String,
    val colorKey: String,
    val kind: String,
    val unit: String?,
    val target: Int?,
    val goalScope: String,
    val frequency: String,
    /** ISO weekdays as a comma-separated list, `1` = Monday. */
    val daysOfWeek: String,
    val timesPerPeriod: Int?,
    val intervalDays: Int?,
    /** ISO dates, `yyyy-MM-dd`. */
    val startsOn: String,
    val endsOn: String?,
    val status: String,
    val version: Long,
    val serverSeq: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val localSyncState: String
) {
    fun toDomain(): Habit = Habit(
        id = id,
        workspaceId = workspaceId,
        ownerUserId = ownerUserId,
        categoryId = categoryId,
        name = name,
        description = description,
        iconKey = iconKey,
        colorKey = colorKey,
        kind = HabitKind.fromWire(kind),
        unit = unit,
        target = target,
        goalScope = GoalScope.fromWire(goalScope),
        frequency = HabitFrequency.fromWire(frequency),
        daysOfWeek = decodeDaysOfWeek(daysOfWeek),
        timesPerPeriod = timesPerPeriod,
        intervalDays = intervalDays,
        startsOn = java.time.LocalDate.parse(startsOn),
        endsOn = endsOn?.let(java.time.LocalDate::parse),
        status = HabitStatus.fromWire(status),
        version = version,
        serverSeq = serverSeq,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(
    tableName = "habit_categories",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["ownerUserId"])
    ]
)
data class HabitCategoryEntity(
    @PrimaryKey val id: String,
    val workspaceId: String?,
    val ownerUserId: String,
    val name: String,
    val colorKey: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val serverSeq: Long,
    val localSyncState: String
) {
    fun toDomain(): HabitCategory = HabitCategory(
        id = id,
        workspaceId = workspaceId,
        ownerUserId = ownerUserId,
        name = name,
        colorKey = colorKey,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(
    tableName = "habit_completions",
    indices = [
        Index(value = ["habitId", "completedOn"]),
        Index(value = ["workspaceId", "completedOn"]),
        Index(value = ["userId"])
    ]
)
data class HabitCompletionEntity(
    @PrimaryKey val id: String,
    val habitId: String,
    val workspaceId: String?,
    val userId: String,
    /** ISO date, `yyyy-MM-dd`. */
    val completedOn: String,
    val timezone: String,
    val amount: Int,
    val note: String?,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val deletedAtMillis: Long?,
    val serverSeq: Long,
    val localSyncState: String
) {
    fun toDomain(): HabitCompletion = HabitCompletion(
        id = id,
        habitId = habitId,
        workspaceId = workspaceId,
        userId = userId,
        completedOn = java.time.LocalDate.parse(completedOn),
        timezone = timezone,
        amount = amount,
        note = note,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        localSyncState = LocalSyncState.valueOf(localSyncState)
    )
}

@Entity(tableName = "habit_reminders")
data class HabitReminderEntity(
    @PrimaryKey val habitId: String,
    val hour: Int,
    val minute: Int,
    /** ISO weekdays as a comma-separated list; empty means every day. */
    val days: String,
    val enabled: Boolean,
    val updatedAtMillis: Long
) {
    fun toDomain(): HabitReminder = HabitReminder(
        habitId = habitId,
        hour = hour,
        minute = minute,
        days = decodeDaysOfWeek(days).toSet(),
        enabled = enabled,
        updatedAtMillis = updatedAtMillis
    )
}
