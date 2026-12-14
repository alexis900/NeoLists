package io.alexis900.neolists.core.data

import androidx.room.withTransaction
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.HabitCategoryEntity
import io.alexis900.neolists.core.database.HabitCompletionEntity
import io.alexis900.neolists.core.database.HabitEntity
import io.alexis900.neolists.core.database.HabitReminderEntity
import io.alexis900.neolists.core.database.HabitTrackerDao
import io.alexis900.neolists.core.database.NeoListDatabase
import io.alexis900.neolists.core.database.SyncOperationEntity
import io.alexis900.neolists.core.database.WorkspaceDao
import io.alexis900.neolists.core.database.encodeDaysOfWeek
import io.alexis900.neolists.core.domain.HabitTrackerRepository
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitDraft
import io.alexis900.neolists.core.model.HabitReminderSchedule
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitReminder
import io.alexis900.neolists.core.model.HabitVisibility
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.UuidV7
import io.alexis900.neolists.core.sync.HabitReminderScheduler
import io.alexis900.neolists.core.sync.SyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HabitTrackerRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val habitDao: HabitTrackerDao,
    private val workspaceDao: WorkspaceDao,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler,
    private val reminderScheduler: HabitReminderScheduler
) : HabitTrackerRepository {
    override fun observeHabits(workspaceId: String): Flow<List<Habit>> =
        habitDao.observeForWorkspace(workspaceId).map { rows -> rows.map { it.toDomain() } }

    override fun observeAllHabits(): Flow<List<Habit>> =
        habitDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override fun observeCompletions(
        workspaceId: String,
        from: LocalDate,
        to: LocalDate
    ): Flow<List<HabitCompletion>> =
        habitDao.observeCompletions(workspaceId, from.toString(), to.toString())
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeCompletionsBetween(
        from: LocalDate,
        to: LocalDate
    ): Flow<List<HabitCompletion>> =
        habitDao.observeAllCompletions(from.toString(), to.toString())
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeCompletionsForHabit(habitId: String): Flow<List<HabitCompletion>> =
        habitDao.observeCompletionsForHabit(habitId).map { rows -> rows.map { it.toDomain() } }

    override fun observeCategories(workspaceId: String): Flow<List<HabitCategory>> =
        habitDao.observeCategories(workspaceId).map { rows -> rows.map { it.toDomain() } }

    override fun observeAllCategories(): Flow<List<HabitCategory>> =
        habitDao.observeAllCategories().map { rows -> rows.map { it.toDomain() } }

    override suspend fun createHabit(draft: HabitDraft): Result<String> = runCatching {
        val clean = validated(draft)
        val owner = currentUserId()
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val payload = habitPayload(clean)
        db.withTransaction {
            habitDao.upsertHabit(
                HabitEntity(
                    id = id,
                    workspaceId = clean.workspaceId,
                    ownerUserId = owner,
                    categoryId = clean.categoryId,
                    name = clean.name,
                    description = clean.description,
                    iconKey = clean.iconKey,
                    colorKey = clean.colorKey,
                    kind = clean.kind.wire,
                    unit = clean.unit,
                    target = clean.target,
                    goalScope = clean.goalScope.wire,
                    frequency = clean.frequency.wire,
                    daysOfWeek = encodeDaysOfWeek(clean.daysOfWeek),
                    timesPerPeriod = clean.timesPerPeriod,
                    intervalDays = clean.intervalDays,
                    startsOn = clean.startsOn.toString(),
                    endsOn = clean.endsOn?.toString(),
                    status = "active",
                    visibility = clean.visibility.wire,
                    version = 0L,
                    serverSeq = 0L,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(clean.workspaceId, "habit", id, "create", null, payload, now)
        }
        syncScheduler.enqueueImmediateSync()
        id
    }

    override suspend fun updateHabit(habitId: String, draft: HabitDraft): Result<Unit> =
        runCatching {
            val clean = validated(draft)
            val now = System.currentTimeMillis()
            val current = habitDao.getHabit(habitId) ?: error("Habit not found")
            require(current.deletedAtMillis == null) { "Habit is deleted" }
            require(canManageHabit(current.workspaceId, current.ownerUserId)) {
                "Only the owner or a workspace admin can change a habit"
            }
            val payload = habitPayload(clean)
            db.withTransaction {
                habitDao.upsertHabit(
                    current.copy(
                        workspaceId = clean.workspaceId,
                        categoryId = clean.categoryId,
                        name = clean.name,
                        description = clean.description,
                        iconKey = clean.iconKey,
                        colorKey = clean.colorKey,
                        kind = clean.kind.wire,
                        unit = clean.unit,
                        target = clean.target,
                        goalScope = clean.goalScope.wire,
                        frequency = clean.frequency.wire,
                        daysOfWeek = encodeDaysOfWeek(clean.daysOfWeek),
                        timesPerPeriod = clean.timesPerPeriod,
                        intervalDays = clean.intervalDays,
                        startsOn = clean.startsOn.toString(),
                        endsOn = clean.endsOn?.toString(),
                        status = clean.status.wire,
                        visibility = clean.visibility.wire,
                        updatedAtMillis = now,
                        localSyncState = LocalSyncState.PENDING_UPDATE.name
                    )
                )
                enqueue(
                    clean.workspaceId,
                    "habit",
                    habitId,
                    "update",
                    current.version.takeIf { it > 0 },
                    payload,
                    now
                )
            }
            syncScheduler.enqueueImmediateSync()
        }

    override suspend fun deleteHabit(habitId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        val current = habitDao.getHabit(habitId) ?: error("Habit not found")
        require(canManageHabit(current.workspaceId, current.ownerUserId)) {
            "Only the owner or a workspace admin can delete a habit"
        }
        val workspaceId = current.workspaceId ?: error("Habit has no workspace")
        db.withTransaction {
            habitDao.upsertHabit(
                current.copy(
                    deletedAtMillis = now,
                    updatedAtMillis = now,
                    localSyncState = LocalSyncState.PENDING_DELETE.name
                )
            )
            enqueue(
                workspaceId,
                "habit",
                habitId,
                "delete",
                current.version.takeIf { it > 0 },
                buildJsonObject {},
                now
            )
            habitDao.deleteReminder(habitId)
            // The server tombstones them too; hide them here right away.
            habitDao.tombstoneCompletions(habitId, now)
        }
        reminderScheduler.cancel(habitId)
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun recordCompletion(
        habitId: String,
        amount: Int,
        completedOn: LocalDate,
        note: String?
    ): Result<String> = runCatching {
        require(amount in 1..100_000) { "Amount must be between 1 and 100000" }
        require(note == null || note.length <= 280) { "Note is too long" }
        val today = LocalDate.now()
        require(!completedOn.isAfter(today.plusDays(1))) { "The date is in the future" }
        require(!completedOn.isBefore(today.minusDays(31))) { "The date is too old" }

        val habit = habitDao.getHabit(habitId) ?: error("Habit not found")
        require(habit.deletedAtMillis == null) { "Habit is deleted" }
        val workspaceId = habit.workspaceId ?: error("Habit has no workspace")
        val userId = currentUserId()
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val timezone = ZoneId.systemDefault().id

        db.withTransaction {
            habitDao.upsertCompletion(
                HabitCompletionEntity(
                    id = id,
                    habitId = habitId,
                    workspaceId = workspaceId,
                    userId = userId,
                    completedOn = completedOn.toString(),
                    timezone = timezone,
                    amount = amount,
                    note = note,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    serverSeq = 0L,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            val payload = buildJsonObject {
                put("habit_id", habitId)
                put("completed_on", completedOn.toString())
                put("timezone", timezone)
                put("amount", amount)
                put("note", note?.let(::JsonPrimitive) ?: JsonNull)
            }
            enqueue(workspaceId, "habit_completion", id, "create", null, payload, now)
        }
        syncScheduler.enqueueImmediateSync()
        id
    }

    override suspend fun updateCompletion(
        completionId: String,
        amount: Int,
        note: String?
    ): Result<Unit> = runCatching {
        require(amount in 1..100_000) { "Amount must be between 1 and 100000" }
        require(note == null || note.length <= 280) { "Note is too long" }
        val now = System.currentTimeMillis()
        val current = habitDao.getCompletion(completionId) ?: error("Completion not found")
        require(current.deletedAtMillis == null) { "Completion is deleted" }
        require(current.userId == currentUserId()) {
            "Only the author can correct a completion"
        }
        val workspaceId = current.workspaceId ?: error("Completion has no workspace")
        db.withTransaction {
            habitDao.upsertCompletion(
                current.copy(
                    amount = amount,
                    note = note,
                    updatedAtMillis = now,
                    localSyncState = LocalSyncState.PENDING_UPDATE.name
                )
            )
            val payload = buildJsonObject {
                put("amount", amount)
                put("note", note?.let(::JsonPrimitive) ?: JsonNull)
            }
            enqueue(workspaceId, "habit_completion", completionId, "update", null, payload, now)
        }
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun deleteCompletion(completionId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        val current = habitDao.getCompletion(completionId) ?: error("Completion not found")
        require(current.userId == currentUserId()) {
            "Only the author can delete a completion"
        }
        val workspaceId = current.workspaceId ?: error("Completion has no workspace")
        db.withTransaction {
            habitDao.hardDeleteCompletion(completionId)
            enqueue(
                workspaceId,
                "habit_completion",
                completionId,
                "delete",
                null,
                buildJsonObject {},
                now
            )
        }
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun createCategory(
        workspaceId: String,
        name: String,
        colorKey: String
    ): Result<String> = runCatching {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 40) {
            "Category name must be 1–40 characters"
        }
        val owner = currentUserId()
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val payload = buildJsonObject {
            put("name", cleanName)
            put("color_key", colorKey)
        }
        db.withTransaction {
            habitDao.upsertCategory(
                HabitCategoryEntity(
                    id = id,
                    workspaceId = workspaceId,
                    ownerUserId = owner,
                    name = cleanName,
                    colorKey = colorKey,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    serverSeq = 0L,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            enqueue(workspaceId, "habit_category", id, "create", null, payload, now)
        }
        syncScheduler.enqueueImmediateSync()
        id
    }

    override fun observeReminder(habitId: String): Flow<HabitReminder?> = flow {
        val userId = sessionStore.getStoredSession()?.userId
        if (userId == null) {
            emit(null)
        } else {
            emitAll(habitDao.observeReminder(habitId, userId).map { it?.toDomain() })
        }
    }

    override suspend fun setReminder(
        habitId: String,
        hour: Int,
        minute: Int,
        days: Set<Int>,
        enabled: Boolean
    ): Result<Unit> = runCatching {
        require(HabitReminderSchedule.isValid(hour, minute, days)) {
            "Invalid reminder time or weekdays"
        }
        val habit = habitDao.getHabit(habitId) ?: error("Habit not found")
        require(habit.deletedAtMillis == null) { "Habit is deleted" }
        val workspaceId = habit.workspaceId ?: error("Habit has no workspace")
        val now = System.currentTimeMillis()
        val userId = currentUserId()
        val existing = habitDao.getReminder(habitId, userId)
        val payload = buildJsonObject {
            put("hour", hour)
            put("minute", minute)
            put("days", kotlinx.serialization.json.JsonArray(days.sorted().map(::JsonPrimitive)))
            put("enabled", enabled)
        }
        db.withTransaction {
            habitDao.upsertReminder(
                HabitReminderEntity(
                    habitId = habitId,
                    userId = userId,
                    hour = hour,
                    minute = minute,
                    days = encodeDaysOfWeek(days.toList()),
                    enabled = enabled,
                    updatedAtMillis = now,
                    serverSeq = existing?.serverSeq ?: 0L,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_UPDATE.name
                )
            )
            enqueue(
                workspaceId,
                "habit_reminder",
                habitId,
                if (existing == null) "create" else "update",
                null,
                payload,
                now
            )
        }
        syncScheduler.enqueueImmediateSync()
        reminderScheduler.refresh(habitId)
    }

    override suspend fun clearReminder(habitId: String): Result<Unit> = runCatching {
        val habit = habitDao.getHabit(habitId) ?: error("Habit not found")
        val workspaceId = habit.workspaceId ?: error("Habit has no workspace")
        val now = System.currentTimeMillis()
        val userId = currentUserId()
        db.withTransaction {
            habitDao.tombstoneReminder(habitId, userId, now)
            enqueue(
                workspaceId,
                "habit_reminder",
                habitId,
                "delete",
                null,
                buildJsonObject {},
                now
            )
        }
        syncScheduler.enqueueImmediateSync()
        reminderScheduler.cancel(habitId)
    }

    override suspend fun updateCategory(
        categoryId: String,
        name: String,
        colorKey: String
    ): Result<Unit> = runCatching {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 40) {
            "Category name must be 1–40 characters"
        }
        val now = System.currentTimeMillis()
        val current = habitDao.getCategory(categoryId) ?: error("Category not found")
        require(current.deletedAtMillis == null) { "Category is deleted" }
        require(current.ownerUserId == currentUserId()) {
            "Only the owner can change a category"
        }
        val workspaceId = current.workspaceId ?: error("Category has no workspace")
        db.withTransaction {
            habitDao.upsertCategory(
                current.copy(
                    name = cleanName,
                    colorKey = colorKey,
                    updatedAtMillis = now,
                    localSyncState = LocalSyncState.PENDING_UPDATE.name
                )
            )
            val payload = buildJsonObject {
                put("name", cleanName)
                put("color_key", colorKey)
            }
            enqueue(workspaceId, "habit_category", categoryId, "update", null, payload, now)
        }
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun deleteCategory(categoryId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        val current = habitDao.getCategory(categoryId) ?: error("Category not found")
        require(current.ownerUserId == currentUserId()) {
            "Only the owner can delete a category"
        }
        val workspaceId = current.workspaceId ?: error("Category has no workspace")
        db.withTransaction {
            habitDao.upsertCategory(
                current.copy(
                    deletedAtMillis = now,
                    updatedAtMillis = now,
                    localSyncState = LocalSyncState.PENDING_DELETE.name
                )
            )
            enqueue(
                workspaceId,
                "habit_category",
                categoryId,
                "delete",
                null,
                buildJsonObject {},
                now
            )
        }
        syncScheduler.enqueueImmediateSync()
    }

    private suspend fun enqueue(
        workspaceId: String,
        entityType: String,
        entityId: String,
        opType: String,
        baseVersion: Long?,
        payload: kotlinx.serialization.json.JsonObject,
        now: Long
    ) {
        db.syncOutboxDao().insert(
            SyncOperationEntity(
                operationId = UuidV7.generate(now),
                workspaceId = workspaceId,
                entityType = entityType,
                entityId = entityId,
                opType = opType,
                baseVersion = baseVersion,
                payloadJson = payload.toString(),
                status = "pending",
                createdAtMillis = now
            )
        )
    }

    private suspend fun currentUserId(): String =
        sessionStore.getStoredSession()?.userId ?: "local"

    /** Mirrors the server: the habit owner or an owner/admin of its workspace. */
    private suspend fun canManageHabit(workspaceId: String?, ownerUserId: String): Boolean {
        if (ownerUserId == currentUserId()) return true
        val workspace = workspaceId?.let { workspaceDao.getWorkspaceById(it) } ?: return false
        return workspace.myRole == "owner" || workspace.myRole == "admin"
    }

    private fun validated(draft: HabitDraft): HabitDraft {
        val name = draft.name.trim()
        require(name.isNotEmpty() && name.length <= 120) {
            "Habit name must be 1–120 characters"
        }
        val unit = draft.unit
        require(unit == null || unit.length <= 24) { "Unit is too long" }
        require(draft.target == null || draft.target in 1..100_000) {
            "Target must be between 1 and 100000"
        }
        require(draft.daysOfWeek.all { it in 1..7 }) { "Weekdays must be between 1 and 7" }
        require(draft.timesPerPeriod == null || draft.timesPerPeriod in 1..31) {
            "Times per period must be between 1 and 31"
        }
        require(draft.intervalDays == null || draft.intervalDays in 1..365) {
            "Interval must be between 1 and 365 days"
        }
        val endsOn = draft.endsOn
        require(endsOn == null || !endsOn.isBefore(draft.startsOn)) {
            "The end date is before the start date"
        }
        return draft.copy(name = name)
    }

    private fun habitPayload(draft: HabitDraft) = buildJsonObject {
        put("name", draft.name)
        put("description", draft.description)
        put("icon_key", draft.iconKey)
        put("color_key", draft.colorKey)
        put("kind", draft.kind.wire)
        put("unit", draft.unit?.let(::JsonPrimitive) ?: JsonNull)
        put("target", draft.target?.let(::JsonPrimitive) ?: JsonNull)
        put("goal_scope", draft.goalScope.wire)
        put("frequency", draft.frequency.wire)
        put("days_of_week", kotlinx.serialization.json.JsonArray(draft.daysOfWeek.map(::JsonPrimitive)))
        put("times_per_period", draft.timesPerPeriod?.let(::JsonPrimitive) ?: JsonNull)
        put("interval_days", draft.intervalDays?.let(::JsonPrimitive) ?: JsonNull)
        put("starts_on", draft.startsOn.toString())
        put("ends_on", draft.endsOn?.toString()?.let(::JsonPrimitive) ?: JsonNull)
        put("category_id", draft.categoryId?.let(::JsonPrimitive) ?: JsonNull)
        put("status", draft.status.wire)
        put("visibility", draft.visibility.wire)
    }
}

private val HabitKind.wire: String
    get() = if (this == HabitKind.QUIT) "quit" else "build"

private val io.alexis900.neolists.core.model.GoalScope.wire: String
    get() = if (this == io.alexis900.neolists.core.model.GoalScope.COLLECTIVE) "collective" else "individual"

private val io.alexis900.neolists.core.model.HabitFrequency.wire: String
    get() = name.lowercase()

private val io.alexis900.neolists.core.model.HabitStatus.wire: String
    get() = name.lowercase()

private val HabitVisibility.wire: String
    get() = if (this == HabitVisibility.PRIVATE) "private" else "shared"
