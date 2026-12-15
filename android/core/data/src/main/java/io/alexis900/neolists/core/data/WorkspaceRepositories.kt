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
import io.alexis900.neolists.core.database.WorkspaceMemberEntity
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
import io.alexis900.neolists.core.model.PendingInvitation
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
import io.alexis900.neolists.core.network.UpdateWorkspaceRequestDto
import io.alexis900.neolists.core.network.TransferOwnershipRequestDto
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
class WorkspaceRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val avatarClient: AvatarClient,
    private val workspaceDao: WorkspaceDao,
    private val syncEngine: SyncEngine
) : WorkspaceRepository {
    override fun observeWorkspaces(): Flow<List<Workspace>> =
        workspaceDao.observeWorkspaces().map { rows -> rows.map { it.toDomain() } }

    override fun observeMembers(workspaceId: String): Flow<List<WorkspaceMember>> =
        workspaceDao.observeMembers(workspaceId).map { rows -> rows.map { it.toDomain() } }

    override fun observeAllMembers(): Flow<List<WorkspaceMember>> =
        workspaceDao.observeAllMembers().map { rows -> rows.map { it.toDomain() } }

    override suspend fun loadMemberAvatar(
        workspaceId: String,
        userId: String
    ): Result<ByteArray?> = runCatching {
        avatarClient.loadMember(workspaceId, userId)
    }

    override suspend fun refreshMembers(workspaceId: String): Result<Unit> = runCatching {
        val members = api.listMembers(workspaceId).members
        workspaceDao.upsertMembers(
            members.map { m ->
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
                    updatedAtMillis = Instant.parse(m.updatedAt).toEpochMilli(),
                    deletedAtMillis = m.deletedAt?.let { Instant.parse(it).toEpochMilli() },
                    hasAvatar = m.hasAvatar
                )
            }
        )
    }

    override suspend fun createSharedWorkspace(name: String, iconKey: String): Result<Workspace> =
        runCatching {
            val cleanName = Validation.validateWorkspaceName(name).getOrThrow()
            val id = UuidV7.generate()
            val dto = api.createWorkspace(CreateWorkspaceRequestDto(id = id, name = cleanName, iconKey = iconKey))
            val entity = dto.toEntity()
            workspaceDao.upsertWorkspaces(listOf(entity))
            syncEngine.syncNow()
            entity.toDomain()
        }

    override suspend fun createInvitation(
        workspaceId: String,
        invitedEmail: String?,
        role: WorkspaceRole
    ): Result<CreatedInvite> = runCatching {
        val resp = api.createInvitation(
            workspaceId = workspaceId,
            body = CreateInvitationRequestDto(
                invitedEmail = invitedEmail?.trim()?.takeIf { it.isNotEmpty() },
                role = role.wire
            )
        )
        CreatedInvite(
            invitationId = resp.invitationId,
            workspaceId = resp.workspaceId,
            inviteCode = resp.inviteCode,
            expiresAtIso = resp.expiresAt
        )
    }

    override suspend fun acceptInvitation(inviteCode: String): Result<Workspace> = runCatching {
        val dto = api.acceptInvitation(AcceptInvitationRequestDto(inviteCode.trim()))
        val entity = dto.toEntity()
        workspaceDao.upsertWorkspaces(listOf(entity))
        syncEngine.syncNow()
        entity.toDomain()
    }

    override suspend fun deleteWorkspace(workspaceId: String): Result<Unit> = runCatching {
        api.deleteWorkspace(workspaceId)
        workspaceDao.purgeWorkspace(workspaceId)
        syncEngine.syncNow()
    }

    override suspend fun renameWorkspace(workspaceId: String, name: String): Result<Workspace> =
        runCatching {
            val dto = api.updateWorkspace(
                workspaceId,
                UpdateWorkspaceRequestDto(name = name.trim())
            )
            val entity = dto.toEntity()
            workspaceDao.upsertWorkspaces(listOf(entity))
            syncEngine.syncNow()
            entity.toDomain()
        }

    override suspend fun listInvitations(
        workspaceId: String
    ): Result<List<PendingInvitation>> = runCatching {
        api.listInvitations(workspaceId).invitations.map { dto ->
            PendingInvitation(
                id = dto.id,
                workspaceId = dto.workspaceId,
                invitedEmail = dto.invitedEmail,
                role = WorkspaceRole.fromWire(dto.role),
                expiresAtMillis = Instant.parse(dto.expiresAt).toEpochMilli(),
                createdAtMillis = Instant.parse(dto.createdAt).toEpochMilli()
            )
        }
    }

    override suspend fun revokeInvitation(
        workspaceId: String,
        invitationId: String
    ): Result<Unit> = runCatching {
        api.revokeInvitation(workspaceId, invitationId)
    }

    override suspend fun transferOwnership(
        workspaceId: String,
        targetUserId: String
    ): Result<Workspace> = runCatching {
        val dto = api.transferOwnership(
            workspaceId,
            TransferOwnershipRequestDto(userId = targetUserId)
        )
        val entity = dto.toEntity()
        workspaceDao.upsertWorkspaces(listOf(entity))
        syncEngine.syncNow()
        entity.toDomain()
    }

    override suspend fun removeMember(workspaceId: String, targetUserId: String): Result<Unit> =
        runCatching {
            api.removeMember(workspaceId, targetUserId)
            syncEngine.syncNow()
        }

    override suspend fun purge(
        workspaceId: String,
        scope: io.alexis900.neolists.core.model.PurgeScope
    ): Result<Int> = runCatching {
        val deleted = api.purgeWorkspace(
            workspaceId,
            io.alexis900.neolists.core.network.PurgeWorkspaceRequestDto(scope.wire)
        ).deleted
        runCatching { syncEngine.syncNow() }
        deleted.toInt()
    }

    override suspend fun refreshWorkspacesFromServer(): Result<Unit> = runCatching {
        val dtos = api.listWorkspaces().workspaces
        workspaceDao.upsertWorkspaces(dtos.map { it.toEntity() })
    }

    private fun WorkspaceSummaryDto.toEntity(): WorkspaceEntity = WorkspaceEntity(
        id = id,
        kind = kind,
        name = name,
        iconKey = iconKey,
        ownerUserId = ownerUserId,
        myRole = myRole,
        version = version,
        serverSeq = serverSeq,
        createdAtMillis = runCatching { Instant.parse(createdAt).toEpochMilli() }.getOrDefault(0L),
        updatedAtMillis = runCatching { Instant.parse(updatedAt).toEpochMilli() }.getOrDefault(0L),
        deletedAtMillis = null,
        localSyncState = LocalSyncState.SYNCED.name
    )
}

