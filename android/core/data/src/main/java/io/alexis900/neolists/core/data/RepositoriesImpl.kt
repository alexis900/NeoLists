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
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.ListRepository
import io.alexis900.neolists.core.domain.PreferencesRepository
import io.alexis900.neolists.core.domain.ServerInfoRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.Validation
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.CreatedInvite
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
class AuthRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val sessionStore: SessionStore,
    private val dynamicBaseUrl: DynamicBaseUrlInterceptor,
    private val avatarClient: AvatarClient,
    private val db: NeoListDatabase,
    private val syncEngine: SyncEngine,
    private val syncScheduler: SyncScheduler
) : AuthRepository {
    override val sessionFlow: Flow<UserSession?> = sessionStore.sessionFlow
    override val configuredServerUrlFlow: Flow<String?> = sessionStore.serverUrlFlow

    override suspend fun setConfiguredServerUrl(raw: String): Result<String> = runCatching {
        val serverUrl = Validation.normalizeServerUrl(raw).getOrThrow()
        sessionStore.saveServerUrl(serverUrl)
        serverUrl
    }

    override suspend fun register(
        serverUrl: String,
        email: String,
        password: String,
        displayName: String
    ): Result<UserSession> = runCatching {
        val baseUrl = Validation.normalizeServerUrl(serverUrl).getOrThrow()
        val deviceId = sessionStore.getOrCreateDeviceId()
        val previousUser = sessionStore.getStoredSession()?.userId
        dynamicBaseUrl.setBaseUrl(baseUrl)

        val resp = api.register(
            RegisterRequestDto(
                email = email.trim(),
                password = password,
                displayName = displayName.trim(),
                device = DevicePayloadDto(id = deviceId, name = deviceDisplayName())
            )
        )
        if (previousUser != null && previousUser != resp.user.id) {
            withContext(Dispatchers.IO) { db.clearAllTables() }
        }
        val stored = StoredSession(
            serverUrl = baseUrl,
            userId = resp.user.id,
            email = resp.user.email,
            displayName = resp.user.displayName,
            avatarColor = resp.user.avatarColor,
            avatarUrl = resp.user.avatarUrl,
            deviceId = deviceId,
            accessToken = resp.tokens.accessToken,
            refreshToken = resp.tokens.refreshToken,
            isExpired = false
        )
        sessionStore.saveSession(stored)
        syncScheduler.schedulePeriodicSync()
        syncEngine.syncNow()
        stored.toDomain()
    }

    override suspend fun login(
        serverUrl: String,
        email: String,
        password: String
    ): Result<UserSession> = runCatching {
        val baseUrl = Validation.normalizeServerUrl(serverUrl).getOrThrow()
        val deviceId = sessionStore.getOrCreateDeviceId()
        val previousUser = sessionStore.getStoredSession()?.userId
        dynamicBaseUrl.setBaseUrl(baseUrl)

        val resp = api.login(
            LoginRequestDto(
                email = email.trim(),
                password = password,
                device = DevicePayloadDto(id = deviceId, name = deviceDisplayName())
            )
        )
        // Preserve offline edits when re-authenticating same user; clear only if switching accounts
        if (previousUser != null && previousUser != resp.user.id) {
            withContext(Dispatchers.IO) { db.clearAllTables() }
        }
        val stored = StoredSession(
            serverUrl = baseUrl,
            userId = resp.user.id,
            email = resp.user.email,
            displayName = resp.user.displayName,
            avatarColor = resp.user.avatarColor,
            avatarUrl = resp.user.avatarUrl,
            deviceId = deviceId,
            accessToken = resp.tokens.accessToken,
            refreshToken = resp.tokens.refreshToken,
            isExpired = false
        )
        sessionStore.saveSession(stored)
        syncScheduler.schedulePeriodicSync()
        syncEngine.syncNow()
        stored.toDomain()
    }

    override suspend fun isNeoIdEnabled(serverUrl: String): Result<Boolean> = runCatching {
        val baseUrl = Validation.normalizeServerUrl(serverUrl).getOrThrow()
        dynamicBaseUrl.setBaseUrl(baseUrl)
        api.neoidConfig().enabled
    }

    override suspend fun linkedAuthProviders(): Result<List<String>> = runCatching {
        api.authMethods().providers
    }

    override suspend fun loadAvatar(): Result<ByteArray?> = runCatching {
        avatarClient.load()
    }

    override suspend fun loginWithNeoId(
        serverUrl: String,
        launchBrowser: (String) -> Unit
    ): Result<UserSession> = runCatching {
        val baseUrl = Validation.normalizeServerUrl(serverUrl).getOrThrow()
        dynamicBaseUrl.setBaseUrl(baseUrl)

        val config = api.neoidConfig()
        if (!config.enabled) error("NeoID is not enabled on this server")
        val issuer = config.issuer?.takeIf { it.isNotBlank() }
            ?: error("NeoID issuer is not configured")
        val clientId = config.clientId?.takeIf { it.isNotBlank() }
            ?: error("NeoID client is not configured")
        val redirectUri = config.redirectUri?.takeIf { it.isNotBlank() }
            ?: error("NeoID redirect URI is not configured")
        val scopes = config.scopes?.takeIf { it.isNotBlank() } ?: "openid profile email"

        val state = randomUrlSafe(24)
        val nonce = randomUrlSafe(24)
        val verifier = randomUrlSafe(32)
        val challenge = pkceChallenge(verifier)

        val authorizeUrl = buildString {
            append(issuer.trimEnd('/')).append("/oauth2/authorize")
            append("?response_type=code")
            append("&client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(redirectUri, "UTF-8"))
            append("&scope=").append(URLEncoder.encode(scopes, "UTF-8"))
            append("&state=").append(URLEncoder.encode(state, "UTF-8"))
            append("&nonce=").append(URLEncoder.encode(nonce, "UTF-8"))
            append("&code_challenge=").append(URLEncoder.encode(challenge, "UTF-8"))
            append("&code_challenge_method=S256")
        }

        val redirect = URI(redirectUri)
        val host = redirect.host ?: error("Invalid NeoID redirect URI")
        val port = if (redirect.port > 0) redirect.port else 80
        val path = redirect.path?.ifBlank { "/" } ?: "/"

        val server = withContext(Dispatchers.IO) {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(host, port))
            }
        }

        try {
            launchBrowser(authorizeUrl)
            val code = withTimeout(300_000) {
                acceptNeoIdCallback(server, path, state)
            }

            val deviceId = sessionStore.getOrCreateDeviceId()
            val resp = api.neoidExchange(
                NeoIdExchangeRequestDto(
                    code = code,
                    codeVerifier = verifier,
                    nonce = nonce,
                    device = DevicePayloadDto(
                        id = deviceId,
                        name = deviceDisplayName(),
                        platform = "android",
                        appVersion = "0.1.0"
                    )
                )
            )

            val previousUser = sessionStore.getStoredSession()?.userId
            if (previousUser != null && previousUser != resp.user.id) {
                withContext(Dispatchers.IO) { db.clearAllTables() }
            }

            val stored = StoredSession(
                serverUrl = baseUrl,
                userId = resp.user.id,
                email = resp.user.email,
                displayName = resp.user.displayName,
                avatarColor = resp.user.avatarColor,
                avatarUrl = resp.user.avatarUrl,
                deviceId = deviceId,
                accessToken = resp.tokens.accessToken,
                refreshToken = resp.tokens.refreshToken,
                isExpired = false
            )
            sessionStore.saveSession(stored)
            syncScheduler.schedulePeriodicSync()
            syncEngine.syncNow()
            stored.toDomain()
        } finally {
            withContext(Dispatchers.IO) { runCatching { server.close() } }
        }
    }

    override suspend fun logout() {
        // The lock screen can sign out while the session is still encrypted, so
        // fall back to the persisted device id and server URL to revoke it.
        val session = sessionStore.getStoredSession()
        val deviceId = session?.deviceId ?: sessionStore.getOrCreateDeviceId()
        val serverUrl = session?.serverUrl ?: sessionStore.getServerUrl()
        if (!serverUrl.isNullOrBlank()) dynamicBaseUrl.setBaseUrl(serverUrl)
        runCatching { api.logout(LogoutRequestDto(deviceId)) }
        sessionStore.clearSession()
        withContext(Dispatchers.IO) { db.clearAllTables() }
    }

    private fun deviceDisplayName(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(90).ifEmpty { "Android" }
}

@Singleton
class PreferencesRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val sessionStore: SessionStore
) : PreferencesRepository {
    override val themeFlow: Flow<String> = sessionStore.themeFlow

    override suspend fun setTheme(theme: String): Result<Unit> = runCatching {
        sessionStore.setTheme(theme)
        api.updatePreferences(UpdatePreferencesRequestDto(theme))
        Unit
    }

    override suspend fun refresh(): Result<Unit> = runCatching {
        val remote = api.preferences()
        sessionStore.setTheme(remote.theme)
        Unit
    }
}

@Singleton
class WorkspaceRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val workspaceDao: WorkspaceDao,
    private val syncEngine: SyncEngine
) : WorkspaceRepository {
    override fun observeWorkspaces(): Flow<List<Workspace>> =
        workspaceDao.observeWorkspaces().map { rows -> rows.map { it.toDomain() } }

    override fun observeMembers(workspaceId: String): Flow<List<WorkspaceMember>> =
        workspaceDao.observeMembers(workspaceId).map { rows -> rows.map { it.toDomain() } }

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

    override suspend fun removeMember(workspaceId: String, targetUserId: String): Result<Unit> =
        runCatching {
            api.removeMember(workspaceId, targetUserId)
            syncEngine.syncNow()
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

@Singleton
class TaskRepositoryImpl @Inject constructor(
    private val db: NeoListDatabase,
    private val taskDao: TaskDao,
    private val outboxDao: SyncOutboxDao,
    private val sessionStore: SessionStore,
    private val syncScheduler: SyncScheduler,
    private val reminderScheduler: TaskReminderScheduler
) : TaskRepository {
    override fun observeTasks(workspaceId: String?): Flow<List<Task>> =
        taskDao.observeTasks(workspaceId).map { list -> list.map { it.toDomain() } }

    override suspend fun createTask(
        workspaceId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?
    ): Result<String> = runCatching {
        val cleanTitle = Validation.validateTaskTitle(title).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        val id = UuidV7.generate(now)
        val payload = buildJsonObject {
            put("title", cleanTitle)
            put("notes", notes)
            put("status", TaskStatus.OPEN.wire)
            put("priority", priority.wire)
            put("due_at", dueAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
            put("assigned_to_user_id", assignedToUserId?.let(::JsonPrimitive) ?: JsonNull)
            put("position", now.toDouble())
        }

        db.withTransaction {
            taskDao.upsert(
                TaskEntity(
                    id = id,
                    workspaceId = workspaceId,
                    createdByUserId = userId,
                    assignedToUserId = assignedToUserId,
                    updatedByUserId = userId,
                    title = cleanTitle,
                    notes = notes,
                    status = TaskStatus.OPEN.wire,
                    priority = priority.wire,
                    dueAtMillis = dueAtMillis,
                    completedAtMillis = null,
                    completedByUserId = null,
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
                    entityType = "task",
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
        if (dueAtMillis != null) reminderScheduler.schedule(id, dueAtMillis)
        id
    }

    override suspend fun toggleTaskCompleted(taskId: String): Result<Unit> = runCatching {
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: error("Task not found")
            val nextStatus = if (current.status == TaskStatus.OPEN.wire) {
                TaskStatus.COMPLETED.wire
            } else {
                TaskStatus.OPEN.wire
            }
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            taskDao.upsert(
                current.copy(
                    status = nextStatus,
                    completedAtMillis = if (nextStatus == TaskStatus.COMPLETED.wire) now else null,
                    completedByUserId = if (nextStatus == TaskStatus.COMPLETED.wire) userId else null,
                    updatedByUserId = userId,
                    updatedAtMillis = now,
                    localSyncState = nextState
                )
            )
            val payload = buildJsonObject { put("status", nextStatus) }
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "task",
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
        taskDao.getById(taskId)?.let { task ->
            reminderScheduler.refresh(task.id, task.dueAtMillis, task.status, task.deletedAtMillis)
        }
    }

    override suspend fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?
    ): Result<Unit> = runCatching {
        val cleanTitle = Validation.validateTaskTitle(title).getOrThrow()
        val userId = sessionStore.getStoredSession()?.userId ?: "local"
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: error("Task not found")
            val nextState = if (current.localSyncState == LocalSyncState.PENDING_CREATE.name) {
                LocalSyncState.PENDING_CREATE.name
            } else {
                LocalSyncState.PENDING_UPDATE.name
            }
            taskDao.upsert(
                current.copy(
                    title = cleanTitle,
                    notes = notes,
                    priority = priority.wire,
                    dueAtMillis = dueAtMillis,
                    assignedToUserId = assignedToUserId,
                    updatedByUserId = userId,
                    updatedAtMillis = now,
                    localSyncState = nextState
                )
            )
            val payload = buildJsonObject {
                put("title", cleanTitle)
                put("notes", notes)
                put("priority", priority.wire)
                put("due_at", dueAtMillis?.let { JsonPrimitive(Instant.ofEpochMilli(it).toString()) } ?: JsonNull)
                put("assigned_to_user_id", assignedToUserId?.let(::JsonPrimitive) ?: JsonNull)
            }
            outboxDao.insert(
                SyncOperationEntity(
                    operationId = UuidV7.generate(),
                    workspaceId = current.workspaceId,
                    entityType = "task",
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
        taskDao.getById(taskId)?.let { task ->
            reminderScheduler.refresh(task.id, task.dueAtMillis, task.status, task.deletedAtMillis)
        }
    }

    override suspend fun deleteTask(taskId: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val current = taskDao.getById(taskId) ?: return@withTransaction
            if (current.version == 0L) {
                // Never synced to server: delete locally and cancel pending outbox ops
                outboxDao.deletePendingForEntity(current.id)
                taskDao.hardDelete(current.id)
            } else {
                taskDao.upsert(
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
                        entityType = "task",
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
        reminderScheduler.cancel(taskId)
    }
}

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

@Singleton
class SyncRepositoryImpl @Inject constructor(
    private val syncEngine: SyncEngine,
    private val syncScheduler: SyncScheduler,
    private val syncStateDao: SyncStateDao
) : SyncRepository {
    override val syncSummaryFlow: Flow<SyncSummary> = syncEngine.syncSummaryFlow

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

    override suspend fun triggerSyncNow(): Result<Unit> = syncEngine.syncNow()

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

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun bindAuthRepository(impl: AuthRepositoryImpl): AuthRepository

    @Binds
    abstract fun bindPreferencesRepository(impl: PreferencesRepositoryImpl): PreferencesRepository

    @Binds
    abstract fun bindServerInfoRepository(impl: ServerInfoRepositoryImpl): ServerInfoRepository

    @Binds
    abstract fun bindWorkspaceRepository(impl: WorkspaceRepositoryImpl): WorkspaceRepository

    @Binds
    abstract fun bindTaskRepository(impl: TaskRepositoryImpl): TaskRepository

    @Binds
    abstract fun bindListRepository(impl: ListRepositoryImpl): ListRepository

    @Binds
    abstract fun bindSyncRepository(impl: SyncRepositoryImpl): SyncRepository
}

private val neoIdRandom = SecureRandom()

private suspend fun acceptNeoIdCallback(
    server: ServerSocket,
    path: String,
    expectedState: String
): String = withContext(Dispatchers.IO) {
    server.soTimeout = 300_000
    while (true) {
        val client = server.accept()
        val code = handleNeoIdRequest(client, path, expectedState)
        if (code != null) {
            return@withContext code
        }
    }
    @Suppress("UNREACHABLE_CODE")
    error("unreachable")
}

private fun handleNeoIdRequest(socket: Socket, path: String, expectedState: String): String? =
    socket.use { client ->
        client.soTimeout = 10_000
        val requestLine = client.getInputStream().bufferedReader().readLine()
            ?: return@use null
        val target = requestLine.split(' ').getOrNull(1)
            ?: return@use null
        val parsed = if (target.startsWith("http")) {
            Uri.parse(target)
        } else {
            Uri.parse("http://127.0.0.1$target")
        }

        if (parsed.path != path) {
            writeNeoIdResponse(client, 404, "Not found")
            return@use null
        }

        val error = parsed.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            writeNeoIdResponse(client, 400, "NeoID rejected the authorization request.")
            throw IllegalStateException("NeoID authorization failed: $error")
        }
        if (parsed.getQueryParameter("state") != expectedState) {
            writeNeoIdResponse(client, 400, "Invalid authorization response.")
            throw IllegalStateException("Invalid NeoID state")
        }
        val code = parsed.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            writeNeoIdResponse(client, 400, "Missing authorization code.")
            throw IllegalStateException("Missing NeoID authorization code")
        }

        writeNeoIdResponse(client, 200, "NeoID connected. You can return to NeoList.")
        code
    }

private fun writeNeoIdResponse(socket: Socket, status: Int, message: String) {
    val body = """
        <!doctype html>
        <html><body style="font-family:sans-serif;padding:24px">
        <h2>$message</h2><p>NeoList</p>
        </body></html>
    """.trimIndent()
    val bytes = body.toByteArray(Charsets.UTF_8)
    val reason = if (status == 200) "OK" else "Bad Request"
    val head = "HTTP/1.1 $status $reason\r\n" +
        "Content-Type: text/html; charset=utf-8\r\n" +
        "Content-Length: ${bytes.size}\r\n" +
        "Connection: close\r\n\r\n"
    socket.getOutputStream().apply {
        write(head.toByteArray(Charsets.UTF_8))
        write(bytes)
        flush()
    }
}

private fun randomUrlSafe(size: Int): String {
    val bytes = ByteArray(size)
    neoIdRandom.nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun pkceChallenge(verifier: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(verifier.toByteArray(Charsets.US_ASCII))
    return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
}
