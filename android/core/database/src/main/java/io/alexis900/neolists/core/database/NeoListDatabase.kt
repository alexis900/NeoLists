package io.alexis900.neolists.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
        SyncOperationEntity::class,
        SyncStateEntity::class,
        SyncConflictEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class NeoListDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun taskDao(): TaskDao
    abstract fun listDao(): ListDao
    abstract fun syncOutboxDao(): SyncOutboxDao
    abstract fun syncStateDao(): SyncStateDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NeoListDatabase =
        Room.databaseBuilder(context, NeoListDatabase::class.java, "neolist.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideWorkspaceDao(db: NeoListDatabase): WorkspaceDao = db.workspaceDao()

    @Provides
    fun provideTaskDao(db: NeoListDatabase): TaskDao = db.taskDao()

    @Provides
    fun provideListDao(db: NeoListDatabase): ListDao = db.listDao()

    @Provides
    fun provideSyncOutboxDao(db: NeoListDatabase): SyncOutboxDao = db.syncOutboxDao()

    @Provides
    fun provideSyncStateDao(db: NeoListDatabase): SyncStateDao = db.syncStateDao()
}
