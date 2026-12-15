package io.alexis900.neolists.core.data

import android.net.Uri
import android.os.Build
import androidx.room.withTransaction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.auth.StoredSession
import io.alexis900.neolists.core.database.LabelDao
import io.alexis900.neolists.core.database.LabelEntity
import io.alexis900.neolists.core.database.ListDao
import io.alexis900.neolists.core.database.ListItemEntity
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.database.SyncOperationEntity
import io.alexis900.neolists.core.database.SyncOutboxDao
import io.alexis900.neolists.core.database.SyncStateDao
import io.alexis900.neolists.core.database.TaskDao
import io.alexis900.neolists.core.database.TaskEntity
import io.alexis900.neolists.core.database.TaskListEntity
import io.alexis900.neolists.core.database.WorkspaceDao
import io.alexis900.neolists.core.database.WorkspaceEntity
import io.alexis900.neolists.core.database.encodeLabelIds
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.LabelRepository
import io.alexis900.neolists.core.domain.ListRepository
import io.alexis900.neolists.core.domain.PreferencesRepository
import io.alexis900.neolists.core.domain.ServerInfoRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.Validation
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.CreatedInvite
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.ServerInfo
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskCompletionSummary
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskRecurrence
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Recurrences
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.UuidV7
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole
import io.alexis900.neolists.core.network.AcceptInvitationRequestDto
import io.alexis900.neolists.core.network.CreateInvitationRequestDto
import io.alexis900.neolists.core.network.AvatarClient
import io.alexis900.neolists.core.network.CreateWorkspaceRequestDto
import io.alexis900.neolists.core.network.DevicePayloadDto
import io.alexis900.neolists.core.network.DynamicBaseUrlInterceptor
import io.alexis900.neolists.core.network.LoginRequestDto
import io.alexis900.neolists.core.network.LogoutRequestDto
import io.alexis900.neolists.core.network.NeoIdExchangeRequestDto
import io.alexis900.neolists.core.network.NeoListApi
import io.alexis900.neolists.core.network.RegisterRequestDto
import io.alexis900.neolists.core.network.UpdatePreferencesRequestDto
import io.alexis900.neolists.core.network.WorkspaceSummaryDto
import io.alexis900.neolists.core.sync.SyncEngine
import io.alexis900.neolists.core.sync.SyncScheduler
import io.alexis900.neolists.core.sync.TaskReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TaskRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val taskDao: TaskDao,
    private val outboxDao: SyncOutboxDao,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler,
    private val reminderScheduler: TaskReminderScheduler
) : TaskRepository {
    override fun observeCompletionSummary(): Flow<TaskCompletionSummary> = combine(
        taskDao.observeCompletedToday(),
        taskDao.observeCompletedSince(WEEK_MILLIS),
        taskDao.observeCompletedSince(MONTH_MILLIS)
    ) { today, week, month ->
        TaskCompletionSummary(today = today, lastWeek = week, lastMonth = month)
    }

    override fun observeOpenTasks(workspaceId: String?): Flow<List<Task>> =
        taskDao.observeOpenTasks(workspaceId).map { list -> list.map { it.toDomain() } }

    override fun observeCompletedTasks(
        workspaceId: String?,
        limit: Int
    ): Flow<List<Task>> =
        taskDao.observeCompletedTasks(workspaceId, limit)
            .map { list -> list.map { it.toDomain() } }

    override fun observeSubtasks(workspaceId: String?): Flow<List<Task>> =
        taskDao.observeSubtasks(workspaceId).map { list -> list.map { it.toDomain() } }

    override fun observeAllTasks(): Flow<List<Task>> =
        taskDao.observeAllTasks().map { list -> list.map { it.toDomain() } }

    override fun observeDeletedTasks(workspaceId: String?): Flow<List<Task>> =
        taskDao.observeDeletedTasks(workspaceId).map { list -> list.map { it.toDomain() } }

    override fun observeTasksDueBetween(
        workspaceId: String?,
        startMillis: Long,
        endMillis: Long
    ): Flow<List<Task>> =
        taskDao.observeTasksDueBetween(workspaceId, startMillis, endMillis)
            .map { list -> list.map { it.toDomain() } }

    override suspend fun createTask(
        workspaceId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?,
        labelIds: List<String>,
        parentTaskId: String?,
        recurrence: TaskRecurrence?,
        deadlineAtMillis: Long?,
        reminderAtMillis: Long?,
        locationName: String?,
        attachmentUrl: String?
    ): Result<String> = runCatching {
        val cleanTitle = Validation.validateTaskTitle(title).getOrThrow()
        val cleanLocation = Validation.validateTaskLocation(locationName.orEmpty()).getOrThrow()
        val cleanAttachment = Validation.validateTaskAttachment(attachmentUrl.orEmpty()).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val cleanLabelIds = labelIds.distinct()
        val reminderAt = reminderAtMillis ?: dueAtMillis
        val payload = buildJsonObject {
            put("title", cleanTitle)
            put("notes", notes)
            put("status", TaskStatus.OPEN.wire)
            put("priority", priority.wire)
            put("due_at", dueAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
            put("assigned_to_user_id", assignedToUserId?.let(::JsonPrimitive) ?: JsonNull)
            put("position", now.toDouble())
            put("label_ids", JsonArray(cleanLabelIds.map(::JsonPrimitive)))
            put("parent_task_id", parentTaskId?.let(::JsonPrimitive) ?: JsonNull)
            put("recurrence", recurrence?.wire?.let(::JsonPrimitive) ?: JsonNull)
            put("deadline_at", deadlineAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
            put("reminder_at", reminderAt?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
            put("location_name", cleanLocation?.let(::JsonPrimitive) ?: JsonNull)
            put("attachment_url", cleanAttachment?.let(::JsonPrimitive) ?: JsonNull)
        }

        db.withTransaction {
            taskDao.upsert(
                TaskEntity(
                    id = id,
                    workspaceId = workspaceId,
                    createdByUserId = userId,
                    assignedToUserId = assignedToUserId,
                    updatedByUserId = userId,
                    title = cleanTitle,
                    notes = notes,
                    status = TaskStatus.OPEN.wire,
                    priority = priority.wire,
                    dueAtMillis = dueAtMillis,
                    completedAtMillis = null,
                    completedByUserId = null,
                    position = now.toDouble(),
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name,
                    labelIds = encodeLabelIds(cleanLabelIds),
                    parentTaskId = parentTaskId,
                    recurrence = recurrence?.wire,
                    deadlineAtMillis = deadlineAtMillis,
                    reminderAtMillis = reminderAt,
                    locationName = cleanLocation,
                    attachmentUrl = cleanAttachment
                )
            )
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = workspaceId,
                    entityType = "task",
                    entityId = id,
                    opType = "create",
                    baseVersion = null,
                    payloadJson = payload.toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
            if (parentTaskId != null) {
                refreshParentCompletion(parentTaskId, userId, now)
            }
        }
        syncScheduler.enqueueImmediateSync()
        if (reminderAt != null) reminderScheduler.schedule(id, reminderAt)
        if (parentTaskId != null) refreshReminder(parentTaskId)
        id
    }

    override suspend fun toggleTaskCompleted(taskId: String): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: error("Task not found")
            val isCompleting = current.status == TaskStatus.OPEN.wire
            val recurrence = TaskRecurrence.fromWire(current.recurrence)
            val dueAt = current.dueAtMillis
            val nextDue = if (isCompleting && recurrence != null && dueAt != null) {
                Recurrences.nextAfter(
                    dueAtMillis = dueAt,
                    recurrence = recurrence,
                    nowMillis = now,
                    zone = ZoneId.systemDefault()
                )
            } else {
                null
            }
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            val nextStatus = when {
                nextDue != null -> TaskStatus.OPEN.wire
                isCompleting -> TaskStatus.COMPLETED.wire
                else -> TaskStatus.OPEN.wire
            }
            val completed = nextStatus == TaskStatus.COMPLETED.wire
            taskDao.upsert(
                current.copy(
                    dueAtMillis = nextDue ?: current.dueAtMillis,
                    reminderAtMillis = if (nextDue != null && dueAt != null) {
                        current.reminderAtMillis?.let { it + (nextDue - dueAt) }
                    } else {
                        current.reminderAtMillis
                    },
                    status = nextStatus,
                    completedAtMillis = if (completed) now else null,
                    completedByUserId = if (completed) userId else null,
                    updatedByUserId = userId,
                    updatedAtMillis = now,
                    localSyncState = nextState
                )
            )
            val payload = buildJsonObject {
                put("status", nextStatus)
                if (nextDue != null) {
                    put("due_at", JsonPrimitive(Instant.ofEpochMilli(nextDue).toString()))
                }
            }
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "task",
                    entityId = current.id,
                    opType = "update",
                    baseVersion = current.version.takeIf { it > 0 },
                    payloadJson = payload.toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
            current.parentTaskId?.let { parentId ->
                refreshParentCompletion(parentId, userId, now)
            }
        }
        syncScheduler.enqueueImmediateSync()
        refreshReminder(taskId)
        taskDao.getById(taskId)?.parentTaskId?.let { parentId -> refreshReminder(parentId) }
    }

    override suspend fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?,
        labelIds: List<String>,
        recurrence: TaskRecurrence?,
        deadlineAtMillis: Long?,
        reminderAtMillis: Long?,
        locationName: String?,
        attachmentUrl: String?
    ): Result<Unit> = runCatching {
        val cleanTitle = Validation.validateTaskTitle(title).getOrThrow()
        val cleanLocation = Validation.validateTaskLocation(locationName.orEmpty()).getOrThrow()
        val cleanAttachment = Validation.validateTaskAttachment(attachmentUrl.orEmpty()).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val cleanLabelIds = labelIds.distinct()
        val effectiveRecurrence = if (dueAtMillis == null) null else recurrence
        val effectiveReminder = reminderAtMillis ?: dueAtMillis
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: error("Task not found")
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            taskDao.upsert(
                current.copy(
                    title = cleanTitle,
                    notes = notes,
                    priority = priority.wire,
                    dueAtMillis = dueAtMillis,
                    assignedToUserId = assignedToUserId,
                    updatedByUserId = userId,
                    updatedAtMillis = now,
                    localSyncState = nextState,
                    labelIds = encodeLabelIds(cleanLabelIds),
                    recurrence = effectiveRecurrence?.wire,
                    deadlineAtMillis = deadlineAtMillis,
                    reminderAtMillis = effectiveReminder,
                    locationName = cleanLocation,
                    attachmentUrl = cleanAttachment
                )
            )
            val payload = buildJsonObject {
                put("title", cleanTitle)
                put("notes", notes)
                put("priority", priority.wire)
                put("due_at", dueAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
                put("assigned_to_user_id", assignedToUserId?.let(::JsonPrimitive) ?: JsonNull)
                put("label_ids", JsonArray(cleanLabelIds.map(::JsonPrimitive)))
                put("recurrence", effectiveRecurrence?.wire?.let(::JsonPrimitive) ?: JsonNull)
                put("deadline_at", deadlineAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
                put("reminder_at", effectiveReminder?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
                put("location_name", cleanLocation?.let(::JsonPrimitive) ?: JsonNull)
                put("attachment_url", cleanAttachment?.let(::JsonPrimitive) ?: JsonNull)
            }
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "task",
                    entityId = current.id,
                    opType = "update",
                    baseVersion = current.version.takeIf { it > 0 },
                    payloadJson = payload.toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
        }
        syncScheduler.enqueueImmediateSync()
        taskDao.getById(taskId)?.let { task ->
            reminderScheduler.refresh(
                task.id,
                task.reminderAtMillis ?: task.dueAtMillis,
                task.status,
                task.deletedAtMillis
            )
        }
    }

    override suspend fun deleteTask(taskId: String): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: return@withTransaction
            if (current.version == 0L) {
                // Never synced to server: delete locally and cancel pending outbox ops
                outboxDao.deletePendingForEntity(current.id)
                taskDao.hardDelete(current.id)
            } else {
                taskDao.upsert(
                    current.copy(
                        deletedAtMillis = now,
                        updatedAtMillis = now,
                        localSyncState = LocalSyncState.PENDING_DELETE.name
                    )
                )
                outboxDao.insert(
                    SyncOperationEntity(
                        operationId = UuidV7.generate(),
                        workspaceId = current.workspaceId,
                        entityType = "task",
                        entityId = current.id,
                        opType = "delete",
                        baseVersion = current.version,
                        payloadJson = JsonObject(emptyMap()).toString(),
                        status = "pending",
                        createdAtMillis = now
                    )
                )
            }
            current.parentTaskId?.let { parentId ->
                refreshParentCompletion(parentId, userId, now)
            }
        }
        syncScheduler.enqueueImmediateSync()
        reminderScheduler.cancel(taskId)
        taskDao.getById(taskId)?.parentTaskId?.let { parentId -> refreshReminder(parentId) }
    }

    override suspend fun restoreTask(taskId: String): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        var restored: TaskEntity? = null
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: return@withTransaction
            if (current.deletedAtMillis == null) {
                restored = current
                return@withTransaction
            }
            outboxDao.deletePendingForEntity(current.id)
            val updated = current.copy(
                deletedAtMillis = null,
                updatedByUserId = userId,
                updatedAtMillis = now,
                localSyncState = LocalSyncState.PENDING_UPDATE.name
            )
            taskDao.upsert(updated)
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "task",
                    entityId = current.id,
                    opType = "restore",
                    baseVersion = current.version.takeIf { it > 0 },
                    payloadJson = JsonObject(emptyMap()).toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
            restored = updated
            updated.parentTaskId?.let { parentId ->
                refreshParentCompletion(parentId, userId, now)
            }
        }
        syncScheduler.enqueueImmediateSync()
        restored?.let { reminderScheduler.refresh(it.id, it.dueAtMillis, it.status, it.deletedAtMillis) }
    }

    override suspend fun reorderTasks(orderedIds: List<String>): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            orderedIds.forEachIndexed { index, id ->
                val current = taskDao.getById(id) ?: return@forEachIndexed
                val newPosition = index.toDouble()
                if (current.position == newPosition) return@forEachIndexed
                val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                    LocalSyncState.PENDING_CREATE.name
                } else {
                    LocalSyncState.PENDING_UPDATE.name
                }
                taskDao.upsert(
                    current.copy(
                        position = newPosition,
                        updatedByUserId = userId,
                        updatedAtMillis = now,
                        localSyncState = nextState
                    )
                )
                outboxDao.insert(
                    SyncOperationEntity(
                        operationId = UuidV7.generate(),
                        workspaceId = current.workspaceId,
                        entityType = "task",
                        entityId = current.id,
                        opType = "update",
                        baseVersion = current.version.takeIf { it > 0 },
                        payloadJson = buildJsonObject { put("position", newPosition) }.toString(),
                        status = "pending",
                        createdAtMillis = now
                    )
                )
            }
        }
        syncScheduler.enqueueImmediateSync()
    }

    /** Completes or reopens a non-recurring parent when its subtasks change. */
    private suspend fun refreshParentCompletion(parentId: String, userId: String, now: Long) {
        val parent = taskDao.getById(parentId) ?: return
        if (parent.recurrence != null) return
        val subtasks = taskDao.getSubtasks(parentId)
        if (subtasks.isEmpty()) return
        val allDone = subtasks.all { it.status == TaskStatus.COMPLETED.wire }
        val completeParent = allDone && parent.status == TaskStatus.OPEN.wire
        val reopenParent = !allDone && parent.status == TaskStatus.COMPLETED.wire
        if (!completeParent && !reopenParent) return
        val nextState = if (parent.localSyncState == LocalSyncState.PENDING_CREATE.name) {
            LocalSyncState.PENDING_CREATE.name
        } else {
            LocalSyncState.PENDING_UPDATE.name
        }
        val nextStatus = if (completeParent) TaskStatus.COMPLETED.wire else TaskStatus.OPEN.wire
        taskDao.upsert(
            parent.copy(
                status = nextStatus,
                completedAtMillis = if (completeParent) now else null,
                completedByUserId = if (completeParent) userId else null,
                updatedByUserId = userId,
                updatedAtMillis = now,
                localSyncState = nextState
            )
        )
        outboxDao.insert(
            SyncOperationEntity(
                operationId = UuidV7.generate(),
                workspaceId = parent.workspaceId,
                entityType = "task",
                entityId = parent.id,
                opType = "update",
                baseVersion = parent.version.takeIf { it > 0 },
                payloadJson = buildJsonObject { put("status", nextStatus) }.toString(),
                status = "pending",
                createdAtMillis = now
            )
        )
    }

    private suspend fun refreshReminder(taskId: String) {
        taskDao.getById(taskId)?.let { task ->
            reminderScheduler.refresh(
                task.id,
                task.reminderAtMillis ?: task.dueAtMillis,
                task.status,
                task.deletedAtMillis
            )
        }
    }
}

private const val DAY_MILLIS = 86_400_000L
private const val WEEK_MILLIS = 7 * DAY_MILLIS
private const val MONTH_MILLIS = 30 * DAY_MILLIS
