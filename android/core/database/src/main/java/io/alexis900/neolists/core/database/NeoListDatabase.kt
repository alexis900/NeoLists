package io.alexis900.neolists.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        WorkspaceEntity::class,
        WorkspaceMemberEntity::class,
        TaskEntity::class,
        TaskListEntity::class,
        ListItemEntity::class,
        LabelEntity::class,
        SyncOperationEntity::class,
        SyncStateEntity::class,
        SyncConflictEntity::class,
        HabitEntity::class,
        HabitCategoryEntity::class,
        HabitCompletionEntity::class,
        HabitReminderEntity::class
    ],
    version = 14,
    exportSchema = false
)
abstract class NeoListDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun taskDao(): TaskDao
    abstract fun listDao(): ListDao
    abstract fun labelDao(): LabelDao
    abstract fun syncOutboxDao(): SyncOutboxDao
    abstract fun syncStateDao(): SyncStateDao

    abstract fun syncResetDao(): SyncResetDao

    abstract fun exportDao(): ExportDao

    abstract fun habitTrackerDao(): HabitTrackerDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NeoListDatabase =
        Room.databaseBuilder(context, NeoListDatabase::class.java, "neolist.db")
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14
            )
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideWorkspaceDao(db: NeoListDatabase): WorkspaceDao = db.workspaceDao()

    @Provides
    fun provideTaskDao(db: NeoListDatabase): TaskDao = db.taskDao()

    @Provides
    fun provideListDao(db: NeoListDatabase): ListDao = db.listDao()

    @Provides
    fun provideLabelDao(db: NeoListDatabase): LabelDao = db.labelDao()

    @Provides
    fun provideSyncOutboxDao(db: NeoListDatabase): SyncOutboxDao = db.syncOutboxDao()

    @Provides
    fun provideSyncStateDao(db: NeoListDatabase): SyncStateDao = db.syncStateDao()

    @Provides
    fun provideSyncResetDao(db: NeoListDatabase): SyncResetDao = db.syncResetDao()

    @Provides
    fun provideExportDao(db: NeoListDatabase): ExportDao = db.exportDao()

    @Provides
    fun provideHabitTrackerDao(db: NeoListDatabase): HabitTrackerDao = db.habitTrackerDao()
}

/** Adds workspace labels and the task label-id column without discarding local data. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `labels` (
                `id` TEXT NOT NULL,
                `workspaceId` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `colorKey` TEXT NOT NULL,
                `version` INTEGER NOT NULL,
                `serverSeq` INTEGER NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_labels_workspaceId` ON `labels` (`workspaceId`)"
        )
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `labelIds` TEXT NOT NULL DEFAULT ''")
    }
}

/** Adds an optional parent task so tasks can have one level of subtasks. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `parentTaskId` TEXT")
    }
}

/** Adds the optional recurrence rule to tasks. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `recurrence` TEXT")
    }
}

/** Adds indices for completed-task pagination and subtask lookups. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP INDEX IF EXISTS `index_tasks_workspaceId_status`")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_status_completedAtMillis` " +
                "ON `tasks` (`workspaceId`, `status`, `completedAtMillis`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_parentTaskId` " +
                "ON `tasks` (`workspaceId`, `parentTaskId`)"
        )
    }
}

/** Adds the due-date index used by the calendar range queries. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_dueAtMillis` " +
                "ON `tasks` (`workspaceId`, `dueAtMillis`)"
        )
    }
}

/** Adds the member avatar flag used by the shared-space member row. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `workspace_members` ADD COLUMN `hasAvatar` INTEGER NOT NULL DEFAULT 0"
        )
    }
}

/** Adds habits: the task flags plus the append-only progress entries. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `isHabit` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `habitKind` TEXT NOT NULL DEFAULT 'build'")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `habitTarget` INTEGER")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `habitUnit` TEXT")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_entries` (
                `id` TEXT NOT NULL,
                `workspaceId` TEXT NOT NULL,
                `taskId` TEXT NOT NULL,
                `entryDate` TEXT NOT NULL,
                `amount` INTEGER NOT NULL,
                `createdByUserId` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `serverSeq` INTEGER NOT NULL,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_entries_taskId_entryDate` " +
                "ON `habit_entries` (`taskId`, `entryDate`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_entries_workspaceId` " +
                "ON `habit_entries` (`workspaceId`)"
        )
    }
}

/** Adds the first-class habit model: habits, categories and additive completions. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habits` (
                `id` TEXT NOT NULL,
                `workspaceId` TEXT,
                `ownerUserId` TEXT NOT NULL,
                `categoryId` TEXT,
                `name` TEXT NOT NULL,
                `description` TEXT NOT NULL,
                `iconKey` TEXT NOT NULL,
                `colorKey` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `unit` TEXT,
                `target` INTEGER,
                `goalScope` TEXT NOT NULL,
                `frequency` TEXT NOT NULL,
                `daysOfWeek` TEXT NOT NULL,
                `timesPerPeriod` INTEGER,
                `intervalDays` INTEGER,
                `startsOn` TEXT NOT NULL,
                `endsOn` TEXT,
                `status` TEXT NOT NULL,
                `version` INTEGER NOT NULL,
                `serverSeq` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_habits_workspaceId` ON `habits` (`workspaceId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_habits_ownerUserId` ON `habits` (`ownerUserId`)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_categories` (
                `id` TEXT NOT NULL,
                `workspaceId` TEXT,
                `ownerUserId` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `colorKey` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `serverSeq` INTEGER NOT NULL,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_categories_workspaceId` " +
                "ON `habit_categories` (`workspaceId`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_categories_ownerUserId` " +
                "ON `habit_categories` (`ownerUserId`)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_completions` (
                `id` TEXT NOT NULL,
                `habitId` TEXT NOT NULL,
                `workspaceId` TEXT,
                `userId` TEXT NOT NULL,
                `completedOn` TEXT NOT NULL,
                `timezone` TEXT NOT NULL,
                `amount` INTEGER NOT NULL,
                `note` TEXT,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `serverSeq` INTEGER NOT NULL,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_completions_habitId_completedOn` " +
                "ON `habit_completions` (`habitId`, `completedOn`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_completions_workspaceId_completedOn` " +
                "ON `habit_completions` (`workspaceId`, `completedOn`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_habit_completions_userId` " +
                "ON `habit_completions` (`userId`)"
        )
    }
}

/** Adds the per-device habit reminders; they are not synced. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_reminders` (
                `habitId` TEXT NOT NULL,
                `hour` INTEGER NOT NULL,
                `minute` INTEGER NOT NULL,
                `days` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                PRIMARY KEY(`habitId`)
            )
            """.trimIndent()
        )
    }
}

/**
 * Drops the task-based habit progress and rebuilds `tasks` without the habit
 * columns: SQLite cannot drop them in place, and Room validates the exact shape.
 */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `habit_entries`")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tasks_new` (
                `id` TEXT NOT NULL,
                `workspaceId` TEXT NOT NULL,
                `createdByUserId` TEXT NOT NULL,
                `assignedToUserId` TEXT,
                `updatedByUserId` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `notes` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `priority` TEXT NOT NULL,
                `dueAtMillis` INTEGER,
                `completedAtMillis` INTEGER,
                `completedByUserId` TEXT,
                `position` REAL NOT NULL,
                `version` INTEGER NOT NULL,
                `serverSeq` INTEGER NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `localSyncState` TEXT NOT NULL,
                `labelIds` TEXT NOT NULL DEFAULT '',
                `parentTaskId` TEXT,
                `recurrence` TEXT,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `tasks_new` (
                `id`, `workspaceId`, `createdByUserId`, `assignedToUserId`, `updatedByUserId`,
                `title`, `notes`, `status`, `priority`, `dueAtMillis`, `completedAtMillis`,
                `completedByUserId`, `position`, `version`, `serverSeq`, `createdAtMillis`,
                `updatedAtMillis`, `deletedAtMillis`, `localSyncState`, `labelIds`,
                `parentTaskId`, `recurrence`
            )
            SELECT
                `id`, `workspaceId`, `createdByUserId`, `assignedToUserId`, `updatedByUserId`,
                `title`, `notes`, `status`, `priority`, `dueAtMillis`, `completedAtMillis`,
                `completedByUserId`, `position`, `version`, `serverSeq`, `createdAtMillis`,
                `updatedAtMillis`, `deletedAtMillis`, `localSyncState`, `labelIds`,
                `parentTaskId`, `recurrence`
            FROM `tasks`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `tasks`")
        db.execSQL("ALTER TABLE `tasks_new` RENAME TO `tasks`")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_status_completedAtMillis` " +
                "ON `tasks` (`workspaceId`, `status`, `completedAtMillis`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_parentTaskId` " +
                "ON `tasks` (`workspaceId`, `parentTaskId`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_workspaceId_dueAtMillis` " +
                "ON `tasks` (`workspaceId`, `dueAtMillis`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_tasks_deletedAtMillis` " +
                "ON `tasks` (`deletedAtMillis`)"
        )
    }
}

/** Adds the sync columns to the habit reminders so they travel between devices. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_reminders_new` (
                `habitId` TEXT NOT NULL,
                `hour` INTEGER NOT NULL,
                `minute` INTEGER NOT NULL,
                `days` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `serverSeq` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`habitId`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `habit_reminders_new` (
                `habitId`, `hour`, `minute`, `days`, `enabled`, `updatedAtMillis`,
                `serverSeq`, `deletedAtMillis`, `localSyncState`
            )
            SELECT `habitId`, `hour`, `minute`, `days`, `enabled`, `updatedAtMillis`,
                   0, NULL, 'SYNCED'
            FROM `habit_reminders`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `habit_reminders`")
        db.execSQL("ALTER TABLE `habit_reminders_new` RENAME TO `habit_reminders`")
    }
}

/** Adds habit visibility and moves reminders to one row per habit and member. */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE `habits` ADD COLUMN `visibility` TEXT NOT NULL DEFAULT 'shared'"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `habit_reminders_new` (
                `habitId` TEXT NOT NULL,
                `userId` TEXT NOT NULL,
                `hour` INTEGER NOT NULL,
                `minute` INTEGER NOT NULL,
                `days` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `serverSeq` INTEGER NOT NULL,
                `deletedAtMillis` INTEGER,
                `localSyncState` TEXT NOT NULL,
                PRIMARY KEY(`habitId`, `userId`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `habit_reminders_new` (
                `habitId`, `userId`, `hour`, `minute`, `days`, `enabled`, `updatedAtMillis`,
                `serverSeq`, `deletedAtMillis`, `localSyncState`
            )
            SELECT r.`habitId`, h.`ownerUserId`, r.`hour`, r.`minute`, r.`days`, r.`enabled`,
                   r.`updatedAtMillis`, r.`serverSeq`, r.`deletedAtMillis`, r.`localSyncState`
            FROM `habit_reminders` r
            JOIN `habits` h ON h.`id` = r.`habitId`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `habit_reminders`")
        db.execSQL("ALTER TABLE `habit_reminders_new` RENAME TO `habit_reminders`")
    }
}

/** Adds deadline, reminder, location and attachment fields to tasks. */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `deadlineAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `reminderAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `locationName` TEXT")
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `attachmentUrl` TEXT")
    }
}
