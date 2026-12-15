package io.alexis900.neolists.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class ListItemCountTuple(
    val listId: String,
    val totalCount: Int,
    val openCount: Int
)

@Dao
interface WorkspaceDao {
    @Query(
        """
        SELECT * FROM workspaces
        WHERE deletedAtMillis IS NULL
        ORDER BY (kind = 'personal') DESC, createdAtMillis ASC
        """
    )
    fun observeWorkspaces(): Flow<List<WorkspaceEntity>>

    @Query(
        """
        SELECT * FROM workspace_members
        WHERE workspaceId = :workspaceId AND status = 'active' AND deletedAtMillis IS NULL
        ORDER BY displayName ASC
        """
    )
    fun observeMembers(workspaceId: String): Flow<List<WorkspaceMemberEntity>>

    @Query(
        """
        SELECT * FROM workspace_members
        WHERE status = 'active' AND deletedAtMillis IS NULL
        ORDER BY displayName ASC
        """
    )
    fun observeAllMembers(): Flow<List<WorkspaceMemberEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkspaces(items: List<WorkspaceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(items: List<WorkspaceMemberEntity>)

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun getWorkspaceById(id: String): WorkspaceEntity?

    @Query("DELETE FROM tasks WHERE workspaceId = :workspaceId")
    suspend fun deleteTasksByWorkspace(workspaceId: String)

    @Query("DELETE FROM list_items WHERE workspaceId = :workspaceId")
    suspend fun deleteListItemsByWorkspace(workspaceId: String)

    @Query("DELETE FROM lists WHERE workspaceId = :workspaceId")
    suspend fun deleteListsByWorkspace(workspaceId: String)

    @Query("DELETE FROM workspace_members WHERE workspaceId = :workspaceId")
    suspend fun deleteMembersByWorkspace(workspaceId: String)

    @Query("DELETE FROM labels WHERE workspaceId = :workspaceId")
    suspend fun deleteLabelsByWorkspace(workspaceId: String)

    @Query("DELETE FROM sync_operations WHERE workspaceId = :workspaceId")
    suspend fun deleteOutboxByWorkspace(workspaceId: String)

    @Query("DELETE FROM workspaces WHERE id = :workspaceId")
    suspend fun deleteWorkspaceRow(workspaceId: String)

    @Transaction
    suspend fun purgeWorkspace(workspaceId: String) {
        deleteOutboxByWorkspace(workspaceId)
        deleteListItemsByWorkspace(workspaceId)
        deleteListsByWorkspace(workspaceId)
        deleteTasksByWorkspace(workspaceId)
        deleteLabelsByWorkspace(workspaceId)
        deleteMembersByWorkspace(workspaceId)
        deleteWorkspaceRow(workspaceId)
    }
}

@Dao
interface TaskDao {
    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
          AND status = 'open'
          AND parentTaskId IS NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY position ASC, updatedAtMillis DESC
        """
    )
    fun observeOpenTasks(workspaceId: String?): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
        ORDER BY createdAtMillis ASC
        """
    )
    fun observeAllTasks(): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
          AND status = 'completed'
          AND completedAtMillis IS NOT NULL
          AND parentTaskId IS NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY completedAtMillis DESC
        LIMIT :limit
        """
    )
    fun observeCompletedTasks(
        workspaceId: String?,
        limit: Int
    ): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NOT NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY deletedAtMillis DESC
        LIMIT 200
        """
    )
    fun observeDeletedTasks(workspaceId: String?): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
          AND parentTaskId IS NOT NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY position ASC, createdAtMillis ASC
        """
    )
    fun observeSubtasks(workspaceId: String?): Flow<List<TaskEntity>>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
          AND parentTaskId IS NULL
          AND dueAtMillis IS NOT NULL
          AND dueAtMillis >= :startMillis
          AND dueAtMillis < :endMillis
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY dueAtMillis ASC, position ASC
        """
    )
    fun observeTasksDueBetween(
        workspaceId: String?,
        startMillis: Long,
        endMillis: Long
    ): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :taskId LIMIT 1")
    suspend fun getById(taskId: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE parentTaskId = :parentId AND deletedAtMillis IS NULL")
    suspend fun getSubtasks(parentId: String): List<TaskEntity>

    @Query(
        """
        SELECT * FROM tasks
        WHERE deletedAtMillis IS NULL
          AND status = 'open'
          AND (dueAtMillis IS NOT NULL OR reminderAtMillis IS NOT NULL)
        """
    )
    suspend fun openWithDueAt(): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<TaskEntity>)

    @Query("DELETE FROM tasks WHERE id = :taskId")
    suspend fun hardDelete(taskId: String)

    /** Completed since local midnight, recomputed on every emission. */
    @Query(
        """
        SELECT COUNT(*) FROM tasks
        WHERE deletedAtMillis IS NULL
          AND status = 'completed'
          AND completedAtMillis >=
              (CAST(strftime('%s', 'now', 'localtime', 'start of day') AS INTEGER) * 1000)
        """
    )
    fun observeCompletedToday(): Flow<Int>

    /** Completed in the last [windowMillis]. */
    @Query(
        """
        SELECT COUNT(*) FROM tasks
        WHERE deletedAtMillis IS NULL
          AND status = 'completed'
          AND completedAtMillis >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000) - :windowMillis
        """
    )
    fun observeCompletedSince(windowMillis: Long): Flow<Int>
}

@Dao
interface ListDao {
    @Query(
        """
        SELECT * FROM lists
        WHERE deletedAtMillis IS NULL AND archivedAtMillis IS NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY updatedAtMillis DESC
        """
    )
    fun observeLists(workspaceId: String?): Flow<List<TaskListEntity>>

    @Query("SELECT * FROM lists WHERE id = :listId AND deletedAtMillis IS NULL LIMIT 1")
    fun observeList(listId: String): Flow<TaskListEntity?>

    @Query("SELECT * FROM lists WHERE id = :listId LIMIT 1")
    suspend fun getListById(listId: String): TaskListEntity?

    @Query(
        """
        SELECT listId, COUNT(*) AS totalCount,
               SUM(CASE WHEN isChecked = 0 THEN 1 ELSE 0 END) AS openCount
        FROM list_items
        WHERE deletedAtMillis IS NULL
        GROUP BY listId
        """
    )
    fun observeListItemCounts(): Flow<List<ListItemCountTuple>>

    @Query(
        """
        SELECT * FROM list_items
        WHERE listId = :listId AND deletedAtMillis IS NULL
        ORDER BY isChecked ASC, position ASC, createdAtMillis ASC
        """
    )
    fun observeListItems(listId: String): Flow<List<ListItemEntity>>

    @Query("SELECT * FROM list_items WHERE id = :itemId LIMIT 1")
    suspend fun getListItemById(itemId: String): ListItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertList(list: TaskListEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLists(lists: List<TaskListEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: ListItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<ListItemEntity>)

    @Query("DELETE FROM lists WHERE id = :listId")
    suspend fun hardDeleteList(listId: String)

    @Query("DELETE FROM list_items WHERE id = :itemId")
    suspend fun hardDeleteItem(itemId: String)
}

@Dao
interface LabelDao {
    @Query(
        """
        SELECT * FROM labels
        WHERE deletedAtMillis IS NULL
          AND (:workspaceId IS NULL OR workspaceId = :workspaceId)
        ORDER BY name COLLATE NOCASE ASC
        """
    )
    fun observeLabels(workspaceId: String?): Flow<List<LabelEntity>>

    @Query("SELECT * FROM labels WHERE id = :labelId LIMIT 1")
    suspend fun getById(labelId: String): LabelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(label: LabelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(labels: List<LabelEntity>)

    @Query("DELETE FROM labels WHERE id = :labelId")
    suspend fun hardDelete(labelId: String)
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_operations WHERE status = 'pending' ORDER BY createdAtMillis ASC LIMIT :limit")
    suspend fun getPendingBatch(limit: Int): List<SyncOperationEntity>

    @Query("SELECT COUNT(*) FROM sync_operations WHERE status = 'pending'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_operations WHERE status = 'failed_permanent'")
    fun observePermanentFailureCount(): Flow<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM sync_operations WHERE entityId = :entityId AND status = 'pending')")
    suspend fun hasPendingForEntity(entityId: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM sync_operations " +
            "WHERE entityType = :entityType AND entityId = :entityId AND status = 'pending')"
    )
    suspend fun hasPendingForEntityType(entityType: String, entityId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(op: SyncOperationEntity)

    @Query("DELETE FROM sync_operations WHERE operationId = :operationId")
    suspend fun deleteById(operationId: String)

    @Query("DELETE FROM sync_operations WHERE entityId = :entityId AND status = 'pending'")
    suspend fun deletePendingForEntity(entityId: String)

    @Query(
        """
        UPDATE sync_operations
        SET status = 'failed_permanent', lastError = :error, retryCount = retryCount + 1
        WHERE operationId = :operationId
        """
    )
    suspend fun markPermanentFailure(operationId: String, error: String)

    @Query(
        """
        UPDATE sync_operations
        SET retryCount = retryCount + 1, lastError = :error
        WHERE operationId = :operationId
        """
    )
    suspend fun incrementRetry(operationId: String, error: String)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE `key` = 'global' LIMIT 1")
    suspend fun getGlobal(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE `key` = 'global' LIMIT 1")
    fun observeGlobal(): Flow<SyncStateEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_conflicts ORDER BY createdAtMillis DESC")
    fun observeConflicts(): Flow<List<SyncConflictEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConflict(conflict: SyncConflictEntity)

    @Query("DELETE FROM sync_conflicts WHERE id = :conflictId")
    suspend fun deleteConflict(conflictId: String)
}

/**
 * Wipes the synced copy without touching the outbox: a `full_resync_required`
 * means the server purged tombstones this device never saw, so the safest base
 * is an empty database plus a pull from zero.
 */
@Dao
interface SyncResetDao {
    @Query("DELETE FROM tasks") suspend fun clearTasks()

    @Query("DELETE FROM list_items") suspend fun clearListItems()

    @Query("DELETE FROM lists") suspend fun clearLists()

    @Query("DELETE FROM labels") suspend fun clearLabels()

    @Query("DELETE FROM workspace_members") suspend fun clearMembers()

    @Query("DELETE FROM workspaces") suspend fun clearWorkspaces()

    @Query("DELETE FROM sync_conflicts") suspend fun clearConflicts()

    @Query("DELETE FROM habits") suspend fun clearHabits()

    @Query("DELETE FROM habit_categories") suspend fun clearHabitCategories()

    @Query("DELETE FROM habit_completions") suspend fun clearHabitCompletions()

    @Query("DELETE FROM habit_reminders") suspend fun clearHabitReminders()

    @Transaction
    suspend fun purgeSyncedData() {
        clearTasks()
        clearListItems()
        clearLists()
        clearLabels()
        clearMembers()
        clearWorkspaces()
        clearConflicts()
        clearHabits()
        clearHabitCategories()
        clearHabitCompletions()
        clearHabitReminders()
    }
}

/** Read-only snapshot for the export feature. */
@Dao
interface ExportDao {
    @Query("SELECT * FROM workspaces WHERE deletedAtMillis IS NULL")
    suspend fun workspaces(): List<WorkspaceEntity>

    @Query("SELECT * FROM workspace_members WHERE deletedAtMillis IS NULL")
    suspend fun members(): List<WorkspaceMemberEntity>

    @Query("SELECT * FROM tasks WHERE deletedAtMillis IS NULL")
    suspend fun tasks(): List<TaskEntity>

    @Query("SELECT * FROM lists WHERE deletedAtMillis IS NULL")
    suspend fun lists(): List<TaskListEntity>

    @Query("SELECT * FROM list_items WHERE deletedAtMillis IS NULL")
    suspend fun listItems(): List<ListItemEntity>

    @Query("SELECT * FROM labels WHERE deletedAtMillis IS NULL")
    suspend fun labels(): List<LabelEntity>

    @Query("SELECT * FROM habits WHERE deletedAtMillis IS NULL")
    suspend fun habits(): List<HabitEntity>

    @Query("SELECT * FROM habit_categories WHERE deletedAtMillis IS NULL")
    suspend fun habitCategories(): List<HabitCategoryEntity>

    @Query("SELECT * FROM habit_completions WHERE deletedAtMillis IS NULL")
    suspend fun habitCompletions(): List<HabitCompletionEntity>
}

@Dao
interface HabitTrackerDao {
    @Query("SELECT * FROM habits WHERE deletedAtMillis IS NULL ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<HabitEntity>>

    @Query(
        "SELECT * FROM habits " +
            "WHERE workspaceId = :workspaceId AND deletedAtMillis IS NULL " +
            "ORDER BY name COLLATE NOCASE"
    )
    fun observeForWorkspace(workspaceId: String): Flow<List<HabitEntity>>

    @Query("SELECT * FROM habits WHERE id = :id LIMIT 1")
    suspend fun getHabit(id: String): HabitEntity?

    @Query("SELECT * FROM habit_categories WHERE id = :id LIMIT 1")
    suspend fun getCategory(id: String): HabitCategoryEntity?

    @Query("SELECT * FROM habit_completions WHERE id = :id LIMIT 1")
    suspend fun getCompletion(id: String): HabitCompletionEntity?

    @Query(
        "SELECT * FROM habit_categories " +
            "WHERE workspaceId = :workspaceId AND deletedAtMillis IS NULL " +
            "ORDER BY name COLLATE NOCASE"
    )
    fun observeCategories(workspaceId: String): Flow<List<HabitCategoryEntity>>

    @Query("SELECT * FROM habit_categories WHERE deletedAtMillis IS NULL ORDER BY name COLLATE NOCASE")
    fun observeAllCategories(): Flow<List<HabitCategoryEntity>>

    @Query(
        "SELECT * FROM habit_completions " +
            "WHERE workspaceId = :workspaceId AND deletedAtMillis IS NULL " +
            "AND completedOn BETWEEN :from AND :to " +
            "ORDER BY completedOn DESC, createdAtMillis DESC"
    )
    fun observeCompletions(workspaceId: String, from: String, to: String): Flow<List<HabitCompletionEntity>>

    @Query(
        "SELECT * FROM habit_completions " +
            "WHERE deletedAtMillis IS NULL AND completedOn BETWEEN :from AND :to " +
            "ORDER BY completedOn DESC, createdAtMillis DESC"
    )
    fun observeAllCompletions(from: String, to: String): Flow<List<HabitCompletionEntity>>

    @Query(
        "SELECT * FROM habit_completions " +
            "WHERE habitId = :habitId AND deletedAtMillis IS NULL " +
            "ORDER BY completedOn DESC, createdAtMillis DESC"
    )
    fun observeCompletionsForHabit(habitId: String): Flow<List<HabitCompletionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHabit(habit: HabitEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHabits(habits: List<HabitEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategory(category: HabitCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCategories(categories: List<HabitCategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompletion(completion: HabitCompletionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompletions(completions: List<HabitCompletionEntity>)

    @Query("DELETE FROM habit_completions WHERE id = :id")
    suspend fun hardDeleteCompletion(id: String)

    /** Amount recorded on a day; pass a user id for a personal goal, null for the whole space. */
    @Query(
        "SELECT COALESCE(SUM(amount), 0) FROM habit_completions " +
            "WHERE habitId = :habitId AND completedOn = :date AND deletedAtMillis IS NULL " +
            "AND (:userId IS NULL OR userId = :userId)"
    )
    suspend fun amountForDay(habitId: String, date: String, userId: String?): Int

    /** Hides every live record of a deleted habit until the tombstone arrives. */
    @Query(
        "UPDATE habit_completions SET deletedAtMillis = :now, localSyncState = 'SYNCED' " +
            "WHERE habitId = :habitId AND deletedAtMillis IS NULL"
    )
    suspend fun tombstoneCompletions(habitId: String, now: Long)

    @Query(
        "SELECT * FROM habit_reminders " +
            "WHERE habitId = :habitId AND userId = :userId AND deletedAtMillis IS NULL"
    )
    suspend fun getReminder(habitId: String, userId: String): HabitReminderEntity?

    @Query(
        "SELECT * FROM habit_reminders " +
            "WHERE habitId = :habitId AND userId = :userId AND deletedAtMillis IS NULL"
    )
    fun observeReminder(habitId: String, userId: String): Flow<HabitReminderEntity?>

    @Query(
        "SELECT * FROM habit_reminders " +
            "WHERE userId = :userId AND enabled = 1 AND deletedAtMillis IS NULL"
    )
    suspend fun enabledReminders(userId: String): List<HabitReminderEntity>

    @Query(
        "UPDATE habit_reminders SET deletedAtMillis = :now, localSyncState = 'SYNCED' " +
            "WHERE habitId = :habitId AND userId = :userId AND deletedAtMillis IS NULL"
    )
    suspend fun tombstoneReminder(habitId: String, userId: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReminder(reminder: HabitReminderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReminders(reminders: List<HabitReminderEntity>)

    @Query("DELETE FROM habit_reminders WHERE habitId = :habitId")
    suspend fun deleteReminder(habitId: String)
}
