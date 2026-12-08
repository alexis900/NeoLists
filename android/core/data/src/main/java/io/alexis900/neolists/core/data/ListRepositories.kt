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
class ListRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val listDao: ListDao,
    private val outboxDao: SyncOutboxDao,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler
) : ListRepository {
    override fun observeLists(workspaceId: String?): Flow<List<TaskList>> = combine(
        listDao.observeLists(workspaceId),
        listDao.observeListItemCounts()
    ) { lists, counts ->
        val countMap = counts.associateBy { it.listId }
        lists.map { l ->
            val c = countMap[l.id]
            l.toDomain(openCount = c?.openCount ?: 0, totalCount = c?.totalCount ?: 0)
        }
    }

    override fun observeList(listId: String): Flow<TaskList?> =
        listDao.observeList(listId).map { it?.toDomain() }

    override fun observeListItems(listId: String): Flow<List<ListItem>> =
        listDao.observeListItems(listId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun createList(
        workspaceId: String,
        title: String,
        kind: ListKind
    ): Result<String> = runCatching {
        val cleanTitle = Validation.validateListTitle(title).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val payload = buildJsonObject {
            put("title", cleanTitle)
            put("kind", kind.wire)
            put("color_key", "emerald")
        }
        db.withTransaction {
            listDao.upsertList(
                TaskListEntity(
                    id = id,
                    workspaceId = workspaceId,
                    createdByUserId = userId,
                    updatedByUserId = userId,
                    title = cleanTitle,
                    kind = kind.wire,
                    colorKey = "emerald",
                    archivedAtMillis = null,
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
                    entityType = "list",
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

    override suspend fun deleteList(listId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = listDao.getListById(listId) ?: return@withTransaction
            if (current.version == 0L) {
                outboxDao.deletePendingForEntity(current.id)
                listDao.hardDeleteList(current.id)
            } else {
                listDao.upsertList(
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
                        entityType = "list",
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

    override suspend fun addListItem(
        listId: String,
        workspaceId: String,
        label: String,
        quantityText: String?,
        category: String?
    ): Result<String> = runCatching {
        val cleanLabel = Validation.validateListItemLabel(label).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val cleanQty = quantityText?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCat = category?.trim()?.takeIf { it.isNotEmpty() }
        val payload = buildJsonObject {
            put("list_id", listId)
            put("label", cleanLabel)
            put("quantity_text", cleanQty?.let(::JsonPrimitive) ?: JsonNull)
            put("category", cleanCat?.let(::JsonPrimitive) ?: JsonNull)
            put("is_checked", false)
            put("position", now.toDouble())
        }
        db.withTransaction {
            listDao.upsertItem(
                ListItemEntity(
                    id = id,
                    listId = listId,
                    workspaceId = workspaceId,
                    createdByUserId = userId,
                    updatedByUserId = userId,
                    label = cleanLabel,
                    quantityText = cleanQty,
                    category = cleanCat,
                    isChecked = false,
                    checkedAtMillis = null,
                    checkedByUserId = null,
                    position = now.toDouble(),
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
                    entityType = "list_item",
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

    override suspend fun toggleListItemChecked(itemId: String): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = listDao.getListItemById(itemId) ?: error("Item not found")
            val nextChecked = !current.isChecked
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            listDao.upsertItem(
                current.copy(
                    isChecked = nextChecked,
                    checkedAtMillis = if (nextChecked) now else null,
                    checkedByUserId = if (nextChecked) userId else null,
                    updatedByUserId = userId,
                    updatedAtMillis = now,
                    localSyncState = nextState
                )
            )
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "list_item",
                    entityId = current.id,
                    opType = "update",
                    baseVersion = current.version.takeIf { it > 0 },
                    payloadJson = buildJsonObject { put("is_checked", nextChecked) }.toString(),
                    status = "pending",
                    createdAtMillis = now
                )
            )
        }
        syncScheduler.enqueueImmediateSync()
    }

    override suspend fun deleteListItem(itemId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = listDao.getListItemById(itemId) ?: return@withTransaction
            if (current.version == 0L) {
                outboxDao.deletePendingForEntity(current.id)
                listDao.hardDeleteItem(current.id)
            } else {
                listDao.upsertItem(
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
                        entityType = "list_item",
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

