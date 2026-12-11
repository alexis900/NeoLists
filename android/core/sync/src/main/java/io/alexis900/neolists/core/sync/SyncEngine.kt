package io.alexis900.neolists.core.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.hilt.work.HiltWorker
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.LabelDao
import io.alexis900.neolists.core.database.HabitCategoryEntity
import io.alexis900.neolists.core.database.HabitCompletionEntity
import io.alexis900.neolists.core.database.HabitDao
import io.alexis900.neolists.core.database.HabitEntity
import io.alexis900.neolists.core.database.HabitEntryEntity
import io.alexis900.neolists.core.database.HabitTrackerDao
import io.alexis900.neolists.core.database.encodeDaysOfWeek
import io.alexis900.neolists.core.database.LabelEntity
import io.alexis900.neolists.core.database.ListDao
import io.alexis900.neolists.core.database.ListItemEntity
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.database.SyncConflictEntity
import io.alexis900.neolists.core.database.SyncOutboxDao
import io.alexis900.neolists.core.database.SyncResetDao
import io.alexis900.neolists.core.database.SyncStateDao
import io.alexis900.neolists.core.database.SyncStateEntity
import io.alexis900.neolists.core.database.TaskDao
import io.alexis900.neolists.core.database.TaskEntity
import io.alexis900.neolists.core.database.TaskListEntity
import io.alexis900.neolists.core.database.WorkspaceDao
import io.alexis900.neolists.core.database.WorkspaceEntity
import io.alexis900.neolists.core.database.WorkspaceMemberEntity
import io.alexis900.neolists.core.database.encodeLabelIds
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.UuidV7
import io.alexis900.neolists.core.network.HabitCategoryDto
import io.alexis900.neolists.core.network.HabitCompletionDto
import io.alexis900.neolists.core.network.HabitDto
import io.alexis900.neolists.core.network.HabitEntryDto
import io.alexis900.neolists.core.network.LabelDto
import io.alexis900.neolists.core.network.ListItemDto
import io.alexis900.neolists.core.network.NeoListApi
import io.alexis900.neolists.core.network.SyncOperationInputDto
import io.alexis900.neolists.core.network.SyncPushRequestDto
import io.alexis900.neolists.core.network.TaskDto
import io.alexis900.neolists.core.network.TaskListDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: NeoListDatabase,
    private val api: NeoListApi,
    private val json: Json,
    private val sessionStore: SessionStore,
    private val workspaceDao: WorkspaceDao,
    private val taskDao: TaskDao,
    private val listDao: ListDao,
    private val labelDao: LabelDao,
    private val outboxDao: SyncOutboxDao,
    private val syncStateDao: SyncStateDao,
    private val syncResetDao: SyncResetDao,
    private val habitDao: HabitDao,
    private val habitTrackerDao: HabitTrackerDao,
    private val reminderScheduler: TaskReminderScheduler,
    private val habitReminderScheduler: HabitReminderScheduler
) {
    private val syncMutex = Mutex()
    private val isSyncing = MutableStateFlow(false)
    private val lastError = MutableStateFlow<String?>(null)

    val pendingCountFlow: Flow<Int> = outboxDao.observePendingCount()

    val syncSummaryFlow: Flow<SyncSummary> = combine(
        isSyncing,
        outboxDao.observePendingCount(),
        outboxDao.observePermanentFailureCount(),
        sessionStore.sessionFlow,
        lastError
    ) { syncing, pending, permanentFailures, session, error ->
        when {
            session?.isExpired == true -> SyncSummary.AuthExpired
            syncing -> SyncSummary.Syncing
            permanentFailures > 0 -> SyncSummary.AttentionNeeded("$permanentFailures change(s) rejected by server")
            error != null && pending > 0 && !isOnline() -> SyncSummary.Offline(pending)
            error != null -> SyncSummary.AttentionNeeded(error)
            pending > 0 && !isOnline() -> SyncSummary.Offline(pending)
            pending > 0 -> SyncSummary.Pending(pending)
            else -> SyncSummary.Synced
        }
    }

    suspend fun syncNow(): Result<Unit> = syncMutex.withLock {
        purgeRejectedHabitEntries()
        val session = sessionStore.getStoredSession() ?: return Result.success(Unit)
        if (session.isExpired) return Result.failure(IllegalStateException("Session expired"))

        isSyncing.value = true
        lastError.value = null
        try {
            pushPendingBatches(session.deviceId)
            pullAllDeltas(session.userId)
            Result.success(Unit)
        } catch (t: Throwable) {
            lastError.value = t.message ?: "Sync failed"
            Result.failure(t)
        } finally {
            isSyncing.value = false
        }
    }

    private suspend fun pushPendingBatches(deviceId: String) {
        while (true) {
            val batch = outboxDao.getPendingBatch(50)
            if (batch.isEmpty()) break

            val req = SyncPushRequestDto(
                deviceId = deviceId,
                operations = batch.map { op ->
                    SyncOperationInputDto(
                        operationId = op.operationId,
                        workspaceId = op.workspaceId,
                        entityType = op.entityType,
                        entityId = op.entityId,
                        opType = op.opType,
                        baseVersion = op.baseVersion,
                        payload = json.decodeFromString<JsonObject>(op.payloadJson)
                    )
                }
            )

            val response = api.syncPush(req)
            val opMap = batch.associateBy { it.operationId }

            db.withTransaction {
                for (res in response.results) {
                    val op = opMap[res.operationId] ?: continue
                    when (res.status) {
                        "applied" -> {
                            outboxDao.deleteById(op.operationId)
                            markEntityVersionSynced(op.entityType, op.entityId, res.entityVersion)
                        }
                        "conflict_resolved" -> {
                            outboxDao.deleteById(op.operationId)
                            val conflict = res.conflict
                            if (conflict != null) {
                                applyConflictServerEntity(op.entityType, conflict.serverEntity)
                                syncStateDao.insertConflict(
                                    SyncConflictEntity(
                                        id = UuidV7.generate(),
                                        workspaceId = op.workspaceId,
                                        entityType = op.entityType,
                                        entityId = op.entityId,
                                        reason = conflict.reason,
                                        createdAtMillis = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                        "rejected" -> {
                            val msg = res.errorMessage ?: res.errorCode ?: "Rejected"
                            if (op.entityType == "habit_entry") {
                                // The progress never reached the server, so drop the
                                // local row too instead of showing it forever.
                                habitDao.hardDelete(op.entityId)
                                outboxDao.deleteById(op.operationId)
                            } else if (op.entityType == "habit_completion") {
                                habitTrackerDao.hardDeleteCompletion(op.entityId)
                                outboxDao.deleteById(op.operationId)
                            } else {
                                outboxDao.markPermanentFailure(op.operationId, msg)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Drops habit progress the server rejected, so the UI stops counting it. */
    private suspend fun purgeRejectedHabitEntries() {
        val rejected = outboxDao.failedHabitEntries()
        if (rejected.isEmpty()) return
        db.withTransaction {
            for (op in rejected) {
                habitDao.hardDelete(op.entityId)
                outboxDao.deleteById(op.operationId)
            }
        }
    }

    private suspend fun pullAllDeltas(currentUserId: String) {
        var cursor = syncStateDao.getGlobal()?.lastServerSeq ?: 0L
        var reset = false
        do {
            val pull = api.syncPull(cursor = cursor, limit = 200, reset = reset)
            if (pull.fullResyncRequired) {
                // The server purged tombstones this device never saw, so the
                // local copy cannot be repaired with deltas: start from zero.
                db.withTransaction {
                    syncResetDao.purgeSyncedData()
                    syncStateDao.upsert(SyncStateEntity(lastServerSeq = 0L, lastSyncedAtMillis = null))
                }
                cursor = 0L
                reset = true
                continue
            }
            reset = false

            // Refresh workspace role map cleanly if new workspaces arrived
            val roleByWs = if (pull.changes.workspaces.isNotEmpty() || cursor == 0L) {
                runCatching { api.listWorkspaces().workspaces.associateBy { it.id } }
                    .getOrDefault(emptyMap())
            } else {
                emptyMap()
            }

            db.withTransaction {
                for (revokedId in pull.revokedWorkspaceIds) {
                    workspaceDao.purgeWorkspace(revokedId)
                }

                for (ws in pull.changes.workspaces) {
                    if (outboxDao.hasPendingForEntity(ws.id)) continue
                    val summary = roleByWs[ws.id]
                    val existing = workspaceDao.getWorkspaceById(ws.id)
                    workspaceDao.upsertWorkspaces(
                        listOf(
                            WorkspaceEntity(
                                id = ws.id,
                                kind = ws.kind,
                                name = ws.name,
                                iconKey = ws.iconKey,
                                ownerUserId = ws.ownerUserId,
                                myRole = summary?.myRole
                                    ?: existing?.myRole
                                    ?: if (ws.ownerUserId == currentUserId) "owner" else "member",
                                version = ws.version,
                                serverSeq = ws.serverSeq,
                                createdAtMillis = parseIsoMillis(ws.createdAt),
                                updatedAtMillis = parseIsoMillis(ws.updatedAt),
                                deletedAtMillis = ws.deletedAt?.let(::parseIsoMillis),
                                localSyncState = LocalSyncState.SYNCED.name
                            )
                        )
                    )
                }

                if (pull.changes.workspaceMembers.isNotEmpty()) {
                    workspaceDao.upsertMembers(
                        pull.changes.workspaceMembers.map { m ->
                            WorkspaceMemberEntity(
                                id = m.id,
                                workspaceId = m.workspaceId,
                                userId = m.userId,
                                displayName = m.displayName,
                                avatarColor = m.avatarColor,
                                role = m.role,
                                status = m.status,
                                version = m.version,
                                serverSeq = m.serverSeq,
                                updatedAtMillis = parseIsoMillis(m.updatedAt),
                                deletedAtMillis = m.deletedAt?.let(::parseIsoMillis),
                                hasAvatar = m.hasAvatar
                            )
                        }
                    )
                }

                val habitEntries = pull.changes.habitEntries.map { it.toEntity() }
                if (habitEntries.isNotEmpty()) {
                    habitDao.upsertAll(habitEntries)
                }

                val habitsToUpsert = pull.changes.habits
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (habitsToUpsert.isNotEmpty()) {
                    habitTrackerDao.upsertHabits(habitsToUpsert)
                    for (habit in habitsToUpsert.filter { it.deletedAtMillis != null || it.status == "archived" }) {
                        habitTrackerDao.deleteReminder(habit.id)
                        habitReminderScheduler.cancel(habit.id)
                    }
                }

                val categoriesToUpsert = pull.changes.habitCategories
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (categoriesToUpsert.isNotEmpty()) {
                    habitTrackerDao.upsertCategories(categoriesToUpsert)
                }

                // Completions are additive events, not versioned rows: keep them all.
                val completionsToUpsert = pull.changes.habitCompletions.map { it.toEntity() }
                if (completionsToUpsert.isNotEmpty()) {
                    habitTrackerDao.upsertCompletions(completionsToUpsert)
                }

                val tasksToUpsert = pull.changes.tasks
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (tasksToUpsert.isNotEmpty()) {
                    taskDao.upsertAll(tasksToUpsert)
                    tasksToUpsert.forEach {
                        reminderScheduler.refresh(it.id, it.dueAtMillis, it.status, it.deletedAtMillis)
                    }
                }

                val listsToUpsert = pull.changes.lists
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (listsToUpsert.isNotEmpty()) listDao.upsertLists(listsToUpsert)

                val itemsToUpsert = pull.changes.listItems
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (itemsToUpsert.isNotEmpty()) listDao.upsertItems(itemsToUpsert)

                val labelsToUpsert = pull.changes.labels
                    .filter { !outboxDao.hasPendingForEntity(it.id) }
                    .map { it.toEntity() }
                if (labelsToUpsert.isNotEmpty()) labelDao.upsertAll(labelsToUpsert)

                syncStateDao.upsert(
                    SyncStateEntity(
                        lastServerSeq = pull.nextCursor,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                )
            }
            cursor = pull.nextCursor
        } while (pull.hasMore)
    }

    private suspend fun markEntityVersionSynced(
        entityType: String,
        entityId: String,
        newVersion: Long?
    ) {
        if (outboxDao.hasPendingForEntity(entityId)) return
        when (entityType) {
            "task" -> taskDao.getById(entityId)?.let { row ->
                taskDao.upsert(
                    row.copy(
                        version = newVersion ?: row.version,
                        localSyncState = LocalSyncState.SYNCED.name
                    )
                )
            }
            "list" -> listDao.getListById(entityId)?.let { row ->
                listDao.upsertList(
                    row.copy(
                        version = newVersion ?: row.version,
                        localSyncState = LocalSyncState.SYNCED.name
                    )
                )
            }
            "list_item" -> listDao.getListItemById(entityId)?.let { row ->
                listDao.upsertItem(
                    row.copy(
                        version = newVersion ?: row.version,
                        localSyncState = LocalSyncState.SYNCED.name
                    )
                )
            }
            "label" -> labelDao.getById(entityId)?.let { row ->
                labelDao.upsert(
                    row.copy(
                        version = newVersion ?: row.version,
                        localSyncState = LocalSyncState.SYNCED.name
                    )
                )
            }
            "habit" -> habitTrackerDao.getHabit(entityId)?.let { row ->
                habitTrackerDao.upsertHabit(
                    row.copy(
                        version = newVersion ?: row.version,
                        localSyncState = LocalSyncState.SYNCED.name
                    )
                )
            }
            "habit_category" -> habitTrackerDao.getCategory(entityId)?.let { row ->
                habitTrackerDao.upsertCategory(
                    row.copy(localSyncState = LocalSyncState.SYNCED.name)
                )
            }
            "habit_completion" -> habitTrackerDao.getCompletion(entityId)?.let { row ->
                habitTrackerDao.upsertCompletion(
                    row.copy(localSyncState = LocalSyncState.SYNCED.name)
                )
            }
        }
    }

    private suspend fun applyConflictServerEntity(entityType: String, serverEntity: JsonObject) {
        when (entityType) {
            "task" -> {
                val dto = json.decodeFromJsonElement<TaskDto>(serverEntity)
                val entity = dto.toEntity()
                taskDao.upsert(entity)
                reminderScheduler.refresh(entity.id, entity.dueAtMillis, entity.status, entity.deletedAtMillis)
            }
            "list" -> {
                val dto = json.decodeFromJsonElement<TaskListDto>(serverEntity)
                listDao.upsertList(dto.toEntity())
            }
            "list_item" -> {
                val dto = json.decodeFromJsonElement<ListItemDto>(serverEntity)
                listDao.upsertItem(dto.toEntity())
            }
            "label" -> {
                val dto = json.decodeFromJsonElement<LabelDto>(serverEntity)
                labelDao.upsert(dto.toEntity())
            }
            "habit" -> {
                val dto = json.decodeFromJsonElement<HabitDto>(serverEntity)
                habitTrackerDao.upsertHabit(dto.toEntity())
            }
            "habit_category" -> {
                val dto = json.decodeFromJsonElement<HabitCategoryDto>(serverEntity)
                habitTrackerDao.upsertCategory(dto.toEntity())
            }
        }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncEngine: SyncEngine
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        syncEngine.syncNow().fold(
            onSuccess = { Result.success() },
            onFailure = {
                if (runAttemptCount < 5) Result.retry() else Result.failure()
            }
        )
}

@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val connectedConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun enqueueImmediateSync() {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("neolist_immediate_sync", ExistingWorkPolicy.REPLACE, req)
    }

    fun schedulePeriodicSync() {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(connectedConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("neolist_periodic_sync", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

private fun TaskDto.toEntity(): TaskEntity = TaskEntity(
    id = id,
    workspaceId = workspaceId,
    createdByUserId = createdByUserId,
    assignedToUserId = assignedToUserId,
    updatedByUserId = updatedByUserId,
    title = title,
    notes = notes,
    status = status,
    priority = priority,
    dueAtMillis = dueAt?.let(::parseIsoMillis),
    completedAtMillis = completedAt?.let(::parseIsoMillis),
    completedByUserId = completedByUserId,
    position = position,
    version = version,
    serverSeq = serverSeq,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    localSyncState = LocalSyncState.SYNCED.name,
    labelIds = encodeLabelIds(labelIds),
    parentTaskId = parentTaskId,
    recurrence = recurrence,
    isHabit = isHabit,
    habitKind = habitKind,
    habitTarget = habitTarget,
    habitUnit = habitUnit
)

private fun HabitEntryDto.toEntity(): HabitEntryEntity = HabitEntryEntity(
    id = id,
    workspaceId = workspaceId,
    taskId = taskId,
    entryDate = entryDate,
    amount = amount,
    createdByUserId = createdByUserId,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    serverSeq = serverSeq,
    localSyncState = LocalSyncState.SYNCED.name
)

private fun LabelDto.toEntity(): LabelEntity = LabelEntity(
    id = id,
    workspaceId = workspaceId,
    name = name,
    colorKey = colorKey,
    version = version,
    serverSeq = serverSeq,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    localSyncState = LocalSyncState.SYNCED.name
)

private fun TaskListDto.toEntity(): TaskListEntity = TaskListEntity(
    id = id,
    workspaceId = workspaceId,
    createdByUserId = createdByUserId,
    updatedByUserId = updatedByUserId,
    title = title,
    kind = kind,
    colorKey = colorKey,
    archivedAtMillis = archivedAt?.let(::parseIsoMillis),
    version = version,
    serverSeq = serverSeq,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    localSyncState = LocalSyncState.SYNCED.name
)

private fun ListItemDto.toEntity(): ListItemEntity = ListItemEntity(
    id = id,
    listId = listId,
    workspaceId = workspaceId,
    createdByUserId = createdByUserId,
    updatedByUserId = updatedByUserId,
    label = label,
    quantityText = quantityText,
    category = category,
    isChecked = isChecked,
    checkedAtMillis = checkedAt?.let(::parseIsoMillis),
    checkedByUserId = checkedByUserId,
    position = position,
    version = version,
    serverSeq = serverSeq,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    localSyncState = LocalSyncState.SYNCED.name
)

private fun parseIsoMillis(iso: String): Long =
    runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)

private fun HabitDto.toEntity(): HabitEntity = HabitEntity(
    id = id,
    workspaceId = workspaceId,
    ownerUserId = ownerUserId,
    categoryId = categoryId,
    name = name,
    description = description,
    iconKey = iconKey,
    colorKey = colorKey,
    kind = kind,
    unit = unit,
    target = target,
    goalScope = goalScope,
    frequency = frequency,
    daysOfWeek = encodeDaysOfWeek(daysOfWeek),
    timesPerPeriod = timesPerPeriod,
    intervalDays = intervalDays,
    startsOn = startsOn,
    endsOn = endsOn,
    status = status,
    version = version,
    serverSeq = serverSeq,
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    localSyncState = LocalSyncState.SYNCED.name
)

private fun HabitCategoryDto.toEntity(): HabitCategoryEntity = HabitCategoryEntity(
    id = id,
    workspaceId = workspaceId,
    ownerUserId = ownerUserId,
    name = name,
    colorKey = colorKey,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    serverSeq = serverSeq,
    localSyncState = LocalSyncState.SYNCED.name
)

private fun HabitCompletionDto.toEntity(): HabitCompletionEntity = HabitCompletionEntity(
    id = id,
    habitId = habitId,
    workspaceId = workspaceId,
    userId = userId,
    completedOn = completedOn,
    timezone = timezone,
    amount = amount,
    note = note,
    createdAtMillis = parseIsoMillis(createdAt),
    updatedAtMillis = parseIsoMillis(updatedAt),
    deletedAtMillis = deletedAt?.let(::parseIsoMillis),
    serverSeq = serverSeq,
    localSyncState = LocalSyncState.SYNCED.name
)
