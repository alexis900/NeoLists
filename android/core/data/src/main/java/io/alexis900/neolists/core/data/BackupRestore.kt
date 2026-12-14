package io.alexis900.neolists.core.data

import androidx.room.withTransaction
import io.alexis900.neolists.core.database.TaskListEntity
import io.alexis900.neolists.core.database.HabitCategoryEntity
import io.alexis900.neolists.core.database.HabitCompletionEntity
import io.alexis900.neolists.core.database.HabitEntity
import io.alexis900.neolists.core.database.LabelEntity
import io.alexis900.neolists.core.database.ListItemEntity
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.database.SyncOperationEntity
import io.alexis900.neolists.core.database.TaskEntity
import io.alexis900.neolists.core.database.encodeDaysOfWeek
import io.alexis900.neolists.core.database.encodeLabelIds
import io.alexis900.neolists.core.domain.BackupRestore
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.UuidV7
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

private val backupJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class BackupFile(
    val schema: Int = 1,
    val labels: List<BackupLabel> = emptyList(),
    val tasks: List<BackupTask> = emptyList(),
    val lists: List<BackupList> = emptyList(),
    @SerialName("list_items") val listItems: List<BackupListItem> = emptyList(),
    @SerialName("habit_categories") val habitCategories: List<BackupCategory> = emptyList(),
    val habits: List<BackupHabit> = emptyList(),
    @SerialName("habit_completions") val habitCompletions: List<BackupCompletion> = emptyList()
)

@Serializable
internal data class BackupLabel(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    val name: String = "Label",
    @SerialName("color_key") val colorKey: String = "emerald"
)

@Serializable
internal data class BackupTask(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("parent_task_id") val parentTaskId: String? = null,
    val title: String = "",
    val notes: String = "",
    val status: String = "open",
    val priority: String = "none",
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("assigned_to_user_id") val assignedToUserId: String? = null,
    @SerialName("label_ids") val labelIds: List<String> = emptyList(),
    val recurrence: String? = null
)

@Serializable
internal data class BackupList(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    val title: String = "List",
    val kind: String = "generic",
    @SerialName("color_key") val colorKey: String = "emerald"
)

@Serializable
internal data class BackupListItem(
    val id: String,
    @SerialName("list_id") val listId: String,
    @SerialName("workspace_id") val workspaceId: String,
    val label: String = "Item",
    val quantity: String? = null,
    val category: String? = null,
    val checked: Boolean = false,
    @SerialName("checked_at") val checkedAt: String? = null
)

@Serializable
internal data class BackupCategory(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    val name: String = "Category",
    @SerialName("color_key") val colorKey: String = "emerald"
)

@Serializable
internal data class BackupHabit(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val name: String = "Habit",
    val description: String = "",
    @SerialName("icon_key") val iconKey: String = "habit",
    @SerialName("color_key") val colorKey: String = "emerald",
    val kind: String = "build",
    val unit: String? = null,
    val target: Int? = null,
    @SerialName("goal_scope") val goalScope: String = "individual",
    val frequency: String = "daily",
    @SerialName("days_of_week") val daysOfWeek: List<Int> = emptyList(),
    @SerialName("times_per_period") val timesPerPeriod: Int? = null,
    @SerialName("interval_days") val intervalDays: Int? = null,
    @SerialName("starts_on") val startsOn: String? = null,
    @SerialName("ends_on") val endsOn: String? = null,
    val status: String = "active",
    val visibility: String = "shared"
)

@Serializable
internal data class BackupCompletion(
    val id: String,
    @SerialName("habit_id") val habitId: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    @SerialName("completed_on") val completedOn: String,
    val timezone: String = "UTC",
    val amount: Int = 1,
    val note: String? = null
)

private fun isoMillis(iso: String?): Long? =
    iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

internal suspend fun restoreBackup(
    db: NeoListDatabase,
    userId: String,
    json: String
): BackupRestore {
    val backup = runCatching { backupJson.decodeFromString<BackupFile>(json) }
        .getOrElse { throw IllegalArgumentException("Invalid backup file") }
    require(backup.schema <= 1) { "Unsupported backup version" }

    val now = System.currentTimeMillis()
    val localWorkspaces = db.exportDao().workspaces().map { it.id }.toSet()
    var imported = 0
    var skipped = 0
    var missingWorkspaces = 0
    val importedIds = mutableSetOf<String>()

    suspend fun workspaceAllowed(workspaceId: String?): Boolean {
        if (workspaceId == null || workspaceId !in localWorkspaces) {
            missingWorkspaces++
            return false
        }
        return true
    }

    suspend fun enqueue(workspaceId: String, type: String, entityId: String, payload: JsonObject) {
        db.syncOutboxDao().insert(
            SyncOperationEntity(
                operationId = UuidV7.generate(now),
                workspaceId = workspaceId,
                entityType = type,
                entityId = entityId,
                opType = "create",
                baseVersion = null,
                payloadJson = payload.toString(),
                status = "pending",
                createdAtMillis = now
            )
        )
    }

    db.withTransaction {
        // Labels first so tasks can reference them.
        for (label in backup.labels) {
            if (!workspaceAllowed(label.workspaceId)) continue
            if (db.labelDao().getById(label.id) != null) {
                skipped++
                continue
            }
            db.labelDao().upsert(
                LabelEntity(
                    id = label.id,
                    workspaceId = label.workspaceId,
                    name = label.name,
                    colorKey = label.colorKey,
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                label.workspaceId,
                "label",
                label.id,
                buildJsonObject {
                    put("name", label.name)
                    put("color_key", label.colorKey)
                }
            )
            importedIds += label.id
            imported++
        }

        // Lists before their items.
        for (list in backup.lists) {
            if (!workspaceAllowed(list.workspaceId)) continue
            if (db.listDao().getListById(list.id) != null) {
                skipped++
                continue
            }
            db.listDao().upsertList(
                TaskListEntity(
                    id = list.id,
                    workspaceId = list.workspaceId,
                    createdByUserId = userId,
                    updatedByUserId = userId,
                    title = list.title,
                    kind = list.kind,
                    colorKey = list.colorKey,
                    archivedAtMillis = null,
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                list.workspaceId,
                "list",
                list.id,
                buildJsonObject {
                    put("title", list.title)
                    put("kind", list.kind)
                    put("color_key", list.colorKey)
                }
            )
            importedIds += list.id
            imported++
        }

        // Parents before children so the server finds them in order.
        val orderedTasks = backup.tasks.sortedBy { if (it.parentTaskId == null) 0 else 1 }
        for (task in orderedTasks) {
            if (!workspaceAllowed(task.workspaceId)) continue
            if (db.taskDao().getById(task.id) != null) {
                skipped++
                continue
            }
            val dueAt = isoMillis(task.dueAt)
            val completedAt = isoMillis(task.dueAt)?.takeIf { task.status == "completed" }
            val labels = task.labelIds.filter {
                it in importedIds || runCatching { db.labelDao().getById(it) != null }.getOrDefault(false)
            }
            db.taskDao().upsert(
                TaskEntity(
                    id = task.id,
                    workspaceId = task.workspaceId,
                    createdByUserId = userId,
                    assignedToUserId = task.assignedToUserId,
                    updatedByUserId = userId,
                    title = task.title,
                    notes = task.notes,
                    status = task.status,
                    priority = task.priority,
                    dueAtMillis = dueAt,
                    completedAtMillis = completedAt,
                    completedByUserId = null,
                    position = now.toDouble(),
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name,
                    labelIds = encodeLabelIds(labels),
                    parentTaskId = task.parentTaskId,
                    recurrence = task.recurrence
                )
            )
            enqueue(
                task.workspaceId,
                "task",
                task.id,
                buildJsonObject {
                    put("title", task.title)
                    put("notes", task.notes)
                    put("status", task.status)
                    put("priority", task.priority)
                    put("due_at", task.dueAt?.let { isoMillis(it)?.let { millis ->
                        JsonPrimitive(Instant.ofEpochMilli(millis).toString())
                    } } ?: JsonNull)
                    put("assigned_to_user_id", task.assignedToUserId?.let(::JsonPrimitive) ?: JsonNull)
                    put("position", now.toDouble())
                    put("label_ids", JsonArray(labels.map(::JsonPrimitive)))
                    put("parent_task_id", task.parentTaskId?.let(::JsonPrimitive) ?: JsonNull)
                    put("recurrence", task.recurrence?.let(::JsonPrimitive) ?: JsonNull)
                }
            )
            importedIds += task.id
            imported++
        }

        for (item in backup.listItems) {
            if (!workspaceAllowed(item.workspaceId)) continue
            if (db.listDao().getListItemById(item.id) != null) {
                skipped++
                continue
            }
            val checkedAt = isoMillis(item.checkedAt)
            db.listDao().upsertItem(
                ListItemEntity(
                    id = item.id,
                    listId = item.listId,
                    workspaceId = item.workspaceId,
                    createdByUserId = userId,
                    updatedByUserId = userId,
                    label = item.label,
                    quantityText = item.quantity,
                    category = item.category,
                    isChecked = item.checked,
                    checkedAtMillis = checkedAt,
                    checkedByUserId = if (item.checked) userId else null,
                    position = now.toDouble(),
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                item.workspaceId,
                "list_item",
                item.id,
                buildJsonObject {
                    put("list_id", item.listId)
                    put("label", item.label)
                    put("quantity_text", item.quantity?.let(::JsonPrimitive) ?: JsonNull)
                    put("category", item.category?.let(::JsonPrimitive) ?: JsonNull)
                    put("position", now.toDouble())
                }
            )
            importedIds += item.id
            imported++
        }

        for (category in backup.habitCategories) {
            if (!workspaceAllowed(category.workspaceId)) continue
            if (db.habitTrackerDao().getCategory(category.id) != null) {
                skipped++
                continue
            }
            db.habitTrackerDao().upsertCategory(
                HabitCategoryEntity(
                    id = category.id,
                    workspaceId = category.workspaceId,
                    ownerUserId = userId,
                    name = category.name,
                    colorKey = category.colorKey,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    serverSeq = 0L,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                category.workspaceId!!,
                "habit_category",
                category.id,
                buildJsonObject {
                    put("name", category.name)
                    put("color_key", category.colorKey)
                }
            )
            importedIds += category.id
            imported++
        }

        for (habit in backup.habits) {
            if (!workspaceAllowed(habit.workspaceId)) continue
            if (db.habitTrackerDao().getHabit(habit.id) != null) {
                skipped++
                continue
            }
            val startsOn = habit.startsOn ?: java.time.LocalDate.now().toString()
            db.habitTrackerDao().upsertHabit(
                HabitEntity(
                    id = habit.id,
                    workspaceId = habit.workspaceId,
                    ownerUserId = userId,
                    categoryId = habit.categoryId,
                    name = habit.name,
                    description = habit.description,
                    iconKey = habit.iconKey,
                    colorKey = habit.colorKey,
                    kind = habit.kind,
                    unit = habit.unit,
                    target = habit.target,
                    goalScope = habit.goalScope,
                    frequency = habit.frequency,
                    daysOfWeek = encodeDaysOfWeek(habit.daysOfWeek),
                    timesPerPeriod = habit.timesPerPeriod,
                    intervalDays = habit.intervalDays,
                    startsOn = startsOn,
                    endsOn = habit.endsOn,
                    status = habit.status,
                    visibility = habit.visibility,
                    version = 0L,
                    serverSeq = 0L,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                habit.workspaceId!!,
                "habit",
                habit.id,
                buildJsonObject {
                    put("name", habit.name)
                    put("description", habit.description)
                    put("icon_key", habit.iconKey)
                    put("color_key", habit.colorKey)
                    put("kind", habit.kind)
                    put("unit", habit.unit?.let(::JsonPrimitive) ?: JsonNull)
                    put("target", habit.target?.let(::JsonPrimitive) ?: JsonNull)
                    put("goal_scope", habit.goalScope)
                    put("frequency", habit.frequency)
                    put("days_of_week", JsonArray(habit.daysOfWeek.map(::JsonPrimitive)))
                    put("times_per_period", habit.timesPerPeriod?.let(::JsonPrimitive) ?: JsonNull)
                    put("interval_days", habit.intervalDays?.let(::JsonPrimitive) ?: JsonNull)
                    put("starts_on", startsOn)
                    put("ends_on", habit.endsOn?.let(::JsonPrimitive) ?: JsonNull)
                    put("status", habit.status)
                    put("visibility", habit.visibility)
                    put("category_id", habit.categoryId?.let(::JsonPrimitive) ?: JsonNull)
                }
            )
            importedIds += habit.id
            imported++
        }

        for (completion in backup.habitCompletions) {
            if (!workspaceAllowed(completion.workspaceId)) continue
            if (db.habitTrackerDao().getCompletion(completion.id) != null) {
                skipped++
                continue
            }
            db.habitTrackerDao().upsertCompletion(
                HabitCompletionEntity(
                    id = completion.id,
                    habitId = completion.habitId,
                    workspaceId = completion.workspaceId,
                    userId = userId,
                    completedOn = completion.completedOn,
                    timezone = completion.timezone,
                    amount = completion.amount,
                    note = completion.note,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    serverSeq = 0L,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(
                completion.workspaceId!!,
                "habit_completion",
                completion.id,
                buildJsonObject {
                    put("habit_id", completion.habitId)
                    put("completed_on", completion.completedOn)
                    put("timezone", completion.timezone)
                    put("amount", completion.amount)
                    put("note", completion.note?.let(::JsonPrimitive) ?: JsonNull)
                }
            )
            importedIds += completion.id
            imported++
        }
    }

    return BackupRestore(imported = imported, skipped = skipped, missingWorkspaces = missingWorkspaces)
}
