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
        SyncConflictEntity::class
    ],
    version = 7,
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
                MIGRATION_6_7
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
