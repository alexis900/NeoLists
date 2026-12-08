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
class LabelRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val labelDao: LabelDao,
    private val outboxDao: SyncOutboxDao,
    private val syncScheduler: SyncScheduler
) : LabelRepository {
    override fun observeLabels(workspaceId: String?): Flow<List<Label>> =
        labelDao.observeLabels(workspaceId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun createLabel(
        workspaceId: String,
        name: String,
        colorKey: String
    ): Result<String> = runCatching {
        val cleanName = validateLabelName(name)
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val payload = buildJsonObject {
            put("name", cleanName)
            put("color_key", colorKey)
        }
        db.withTransaction {
            labelDao.upsert(
                LabelEntity(
                    id = id,
                    workspaceId = workspaceId,
                    name = cleanName,
                    colorKey = colorKey,
                    version = 0L,
                    serverSeq = 0L,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    deletedAtMillis = null,
                    localSyncState = LocalSyncState.PENDING_CREATE.name
                )
            )
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = workspaceId,
                    entityType = "label",
                    entityId = id,
                    opType = "create",
                    baseVersion = null,
                    payloadJson = payload.toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
        }
        syncScheduler.enqueueImmediateSync()
        id
    }

    override suspend fun updateLabel(
        labelId: String,
        name: String,
        colorKey: String
    ): Result<Unit> = runCatching {
        val cleanName = validateLabelName(name)
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = labelDao.getById(labelId) ?: error("Label not found")
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            labelDao.upsert(
                current.copy(
                    name = cleanName,
                    colorKey = colorKey,
                    updatedAtMillis = now,
                    localSyncState = nextState
                )
            )
            val payload = buildJsonObject {
                put("name", cleanName)
                put("color_key", colorKey)
            }
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "label",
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
    }

    override suspend fun deleteLabel(labelId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = labelDao.getById(labelId) ?: return@withTransaction
            if (current.version == 0L) {
                outboxDao.deletePendingForEntity(current.id)
                labelDao.hardDelete(current.id)
            } else {
                labelDao.upsert(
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
                        entityType = "label",
                        entityId = current.id,
                        opType = "delete",
                        baseVersion = current.version,
                        payloadJson = JsonObject(emptyMap()).toString(),
                        status = "pending",
                        createdAtMillis = now
                    )
                )
            }
        }
        syncScheduler.enqueueImmediateSync()
    }
}

private fun validateLabelName(raw: String): String {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty() && trimmed.length <= 40) {
        "Label name must be between 1 and 40 characters"
    }
    return trimmed
}
