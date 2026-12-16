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
import io.alexis900.neolists.core.domain.HelpRepository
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
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskStatus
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
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncRepositoryImpl @Inject constructor(
    private val syncEngine: SyncEngine,
    private val syncScheduler: SyncScheduler,
    private val syncStateDao: SyncStateDao
) : SyncRepository {
    override val syncSummaryFlow: Flow<SyncSummary> = syncEngine.syncSummaryFlow
    override val pendingCountFlow: Flow<Int> = syncEngine.pendingCountFlow

    override fun observeConflicts(): Flow<List<SyncConflictNotice>> =
        syncStateDao.observeConflicts().map { list ->
            list.map {
                SyncConflictNotice(
                    id = it.id,
                    workspaceId = it.workspaceId,
                    entityType = it.entityType,
                    entityId = it.entityId,
                    reason = it.reason,
                    createdAtMillis = it.createdAtMillis
                )
            }
        }

    override suspend fun dismissConflict(conflictId: String) {
        syncStateDao.deleteConflict(conflictId)
    }

    override fun observeLastSyncedAtMillis(): Flow<Long?> =
        syncStateDao.observeGlobal().map { it?.lastSyncedAtMillis }

    override suspend fun triggerSyncNow(): Result<Unit> = syncEngine.syncNow()

    override suspend fun resyncFromScratch(): Result<Unit> = syncEngine.resyncFromScratch()

    override fun scheduleBackgroundSync() {
        syncScheduler.schedulePeriodicSync()
        syncScheduler.enqueueImmediateSync()
    }
}

@Singleton
class ServerInfoRepositoryImpl @Inject constructor(
    private val api: NeoListApi
) : ServerInfoRepository {
    override suspend fun fetchServerInfo(): Result<ServerInfo> = runCatching {
        val meta = api.serverMeta()
        ServerInfo(
            service = meta.service,
            version = meta.version,
            authProviders = meta.authProviders,
            maxSyncBatchSize = meta.maxSyncBatchSize
        )
    }
}

@Singleton
class HelpRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val sessionStore: SessionStore
) : HelpRepository {
    override suspend fun cachedHelp(lang: String): String? =
        sessionStore.getHelpMarkdown(if (lang == "es") "es" else "en")

    override suspend fun refreshHelp(lang: String): Result<String> = runCatching {
        val normalized = if (lang == "es") "es" else "en"
        val body = withContext(Dispatchers.IO) { api.help(normalized).string() }
        if (body.isBlank()) error("empty help document")
        sessionStore.setHelpMarkdown(normalized, body)
        body
    }
}
