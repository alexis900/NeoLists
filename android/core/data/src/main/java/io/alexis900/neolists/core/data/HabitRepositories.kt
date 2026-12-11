package io.alexis900.neolists.core.data

import androidx.room.withTransaction
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.HabitDao
import io.alexis900.neolists.core.database.HabitEntryEntity
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.database.SyncOperationEntity
import io.alexis900.neolists.core.database.TaskDao
import io.alexis900.neolists.core.database.TaskEntity
import io.alexis900.neolists.core.domain.HabitRepository
import io.alexis900.neolists.core.sync.SyncScheduler
import io.alexis900.neolists.core.model.HabitEntry
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.UuidV7
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HabitRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val habitDao: HabitDao,
    private val taskDao: TaskDao,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler
) : HabitRepository {
    override fun observeHabits(workspaceId: String?): Flow<List<Task>> =
        taskDao.observeHabits().map { rows ->
            rows.filter { workspaceId == null || it.workspaceId == workspaceId }.map { it.toDomain() }
        }

    override fun observeEntries(taskId: String): Flow<List<HabitEntry>> =
        habitDao.observeForTask(taskId).map { rows -> rows.map { it.toDomain() } }

    override fun observeAllEntries(): Flow<List<HabitEntry>> =
        habitDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun recordEntry(taskId: String, amount: Int): Result<Unit> = runCatching {
        require(amount > 0) { "amount must be positive" }
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val entryId = UuidV7.generate(now)
        val today = LocalDate.now().toString()

        db.withTransaction {
            val habit = taskDao.getById(taskId) ?: error("Habit not found")
            require(habit.isHabit) { "Task is not a habit" }

            // At most one entry per day: recording again corrects it.
            val existing = habitDao.entryForDay(taskId, today)
            if (existing != null) {
                habitDao.upsert(
                    existing.copy(
                        amount = amount,
                        updatedAtMillis = now,
                        localSyncState = LocalSyncState.PENDING_UPDATE.name
                    )
                )
                db.syncOutboxDao().insert(
                    SyncOperationEntity(
                        operationId = UuidV7.generate(now),
                        workspaceId = habit.workspaceId,
                        entityType = "habit_entry",
                        entityId = existing.id,
                        opType = "update",
                        baseVersion = 0,
                        payloadJson = buildJsonObject { put("amount", amount) }.toString(),
                        status = "pending",
                        retryCount = 0,
                        lastError = null,
                        createdAtMillis = now
                    )
                )
                syncScheduler.enqueueImmediateSync()
                return@withTransaction
            }

            habitDao.upsert(
                HabitEntryEntity(
                    id = entryId,
                    workspaceId = habit.workspaceId,
                    taskId = taskId,
                    entryDate = today,
                    amount = amount,
                    createdByUserId = userId,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    serverSeq = 0,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            val payload = buildJsonObject {
                put("task_id", habit.id)
                put("entry_date", today)
                put("amount", amount)
            }
            db.syncOutboxDao().insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(now),
                    workspaceId = habit.workspaceId,
                    entityType = "habit_entry",
                    entityId = entryId,
                    opType = "create",
                    baseVersion = 0,
                    payloadJson = payload.toString(),
                    status = "pending",
                    retryCount = 0,
                    lastError = null,
                    createdAtMillis = now
                )
            )
        }
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun removeEntry(entryId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val entry = habitDao.getById(entryId) ?: error("Entry not found")
            habitDao.hardDelete(entryId)
            db.syncOutboxDao().insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(now),
                    workspaceId = entry.workspaceId,
                    entityType = "habit_entry",
                    entityId = entryId,
                    opType = "delete",
                    baseVersion = 0,
                    payloadJson = "{}",
                    status = "pending",
                    retryCount = 0,
                    lastError = null,
                    createdAtMillis = now
                )
            )
        }
        syncScheduler.enqueueImmediateSync()
    }
}
