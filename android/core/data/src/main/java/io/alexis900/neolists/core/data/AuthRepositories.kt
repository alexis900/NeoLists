package io.alexis900.neolists.core.data

import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.room.withTransaction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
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
import io.alexis900.neolists.core.network.HttpCache
import io.alexis900.neolists.core.network.LoginRequestDto
import io.alexis900.neolists.core.network.LogoutRequestDto
import io.alexis900.neolists.core.network.NeoIdExchangeRequestDto
import io.alexis900.neolists.core.network.NeoListApi
import io.alexis900.neolists.core.network.RegisterRequestDto
import io.alexis900.neolists.core.network.UpdatePreferencesRequestDto
import io.alexis900.neolists.core.network.UserCaTrust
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
import java.io.File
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
    private val httpCache: HttpCache,
    private val userCaTrust: UserCaTrust,
    private val okHttpClient: okhttp3.OkHttpClient,
    @ApplicationContext private val context: Context,
    private val db: NeoListDatabase,
    private val syncEngine: SyncEngine,
    private val syncScheduler: SyncScheduler
) : AuthRepository {
    override val sessionFlow: Flow<UserSession?> = sessionStore.sessionFlow
    override val configuredServerUrlFlow: Flow<String?> = sessionStore.serverUrlFlow
    override val trustUserCaFlow: Flow<Boolean> = sessionStore.trustUserCaFlow

    override suspend fun setTrustUserCa(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            sessionStore.setTrustUserCAs(enabled)
            userCaTrust.setEnabled(enabled)
            httpCache.clear()
            // Closing TLS sockets performs network I/O; never do it on the main thread.
            runCatching { okHttpClient.connectionPool.evictAll() }
        }
    }

    /** Probes `/v1/meta` and rejects hosts that are down or not NeoList. */
    private suspend fun probeNeoListServer(baseUrl: String) {
        val previous = sessionStore.getStoredSession()?.serverUrl ?: sessionStore.getServerUrl()
        dynamicBaseUrl.setBaseUrl(baseUrl)
        try {
            val meta = withTimeout(15_000) { api.serverMeta() }
            check(
                Validation.isValidServerMeta(
                    meta.service,
                    meta.version,
                    meta.maxSyncBatchSize
                )
            ) { "That server does not respond as NeoList" }
        } catch (error: Throwable) {
            dynamicBaseUrl.setBaseUrl(previous)
            throw error
        }
    }

    override suspend fun setConfiguredServerUrl(raw: String): Result<String> = runCatching {
        val serverUrl = Validation.normalizeServerUrl(raw).getOrThrow()
        probeNeoListServer(serverUrl)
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
            clearIdentityCaches()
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
            clearIdentityCaches()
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

    override suspend fun availableAuthProviders(serverUrl: String): Result<List<String>> =
        runCatching {
            val baseUrl = Validation.normalizeServerUrl(serverUrl).getOrThrow()
            dynamicBaseUrl.setBaseUrl(baseUrl)
            val meta = withTimeout(15_000) { api.serverMeta() }
            check(
                Validation.isValidServerMeta(
                    meta.service,
                    meta.version,
                    meta.maxSyncBatchSize
                )
            ) { "That server does not respond as NeoList" }
            meta.authProviders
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

        val issuerUrl = Validation.normalizeNeoIdIssuer(issuer).getOrThrow()
        val redirect = Validation.validateNeoIdRedirectUri(redirectUri).getOrThrow()
        val state = randomUrlSafe(24)
        val nonce = randomUrlSafe(24)
        val verifier = randomUrlSafe(32)
        val challenge = pkceChallenge(verifier)

        val authorizeUrl = buildString {
            append(issuerUrl).append("/oauth2/authorize")
            append("?response_type=code")
            append("&client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(redirectUri, "UTF-8"))
            append("&scope=").append(URLEncoder.encode(scopes, "UTF-8"))
            append("&state=").append(URLEncoder.encode(state, "UTF-8"))
            append("&nonce=").append(URLEncoder.encode(nonce, "UTF-8"))
            append("&code_challenge=").append(URLEncoder.encode(challenge, "UTF-8"))
            append("&code_challenge_method=S256")
        }

        val host = redirect.host.removePrefix("[").removeSuffix("]")
        val port = redirect.port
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
                clearIdentityCaches()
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

    override suspend fun changeServer(raw: String): Result<Unit> = runCatching {
        val baseUrl = Validation.normalizeServerUrl(raw).getOrThrow()
        val current = sessionStore.getStoredSession()
        if (current?.serverUrl == baseUrl) return@runCatching
        // Validate the new host before touching the current session; public
        // /v1/meta never receives the old tokens.
        probeNeoListServer(baseUrl)
        // Revoke the old session when it is unlocked; never send its tokens to
        // the new host. The user signs in again on the new server.
        if (current != null) {
            dynamicBaseUrl.setBaseUrl(current.serverUrl)
            runCatching { api.logout(LogoutRequestDto(current.deviceId)) }
        }
        wipeLocalSession()
        sessionStore.saveServerUrl(baseUrl)
        dynamicBaseUrl.setBaseUrl(baseUrl)
        Unit
    }

    override suspend fun logout() {
        // The lock screen can sign out while the session is still encrypted, so
        // there is no access token to revoke remotely; local data is always wiped.
        val session = sessionStore.getStoredSession()
        if (session != null) {
            dynamicBaseUrl.setBaseUrl(session.serverUrl)
            runCatching { api.logout(LogoutRequestDto(session.deviceId)) }
        }
        wipeLocalSession()
    }

    private suspend fun wipeLocalSession() {
        syncScheduler.cancelAll()
        sessionStore.clearSession()
        syncEngine.clearLocalData()
        clearIdentityCaches()
        withContext(Dispatchers.IO) {
            context.getSystemService(NotificationManager::class.java)?.cancelAll()
            File(context.cacheDir, "exports").deleteRecursively()
        }
    }

    private suspend fun clearIdentityCaches() {
        avatarClient.clear()
        withContext(Dispatchers.IO) { httpCache.clear() }
    }

    private fun deviceDisplayName(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(90).ifEmpty { "Android" }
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
        if (!client.inetAddress.isLoopbackAddress) {
            return@use null
        }
        val requestLine = client.getInputStream().bufferedReader().readLine()
            ?: return@use null
        if (requestLine.length > 4096) {
            writeNeoIdResponse(client, 400, "Invalid request.")
            return@use null
        }
        val target = requestLine.split(' ').getOrNull(1)
            ?: return@use null
        val parsed = if (target.startsWith("http://") || target.startsWith("https://")) {
            Uri.parse(target)
        } else {
            Uri.parse("http://127.0.0.1$target")
        }

        if (parsed.path != path) {
            writeNeoIdResponse(client, 404, "Not found")
            return@use null
        }

        // Validate state before looking at error/code so a local process cannot
        // abort the flow by guessing a URL.
        if (parsed.getQueryParameter("state") != expectedState) {
            writeNeoIdResponse(client, 400, "Invalid authorization response.")
            return@use null
        }
        val error = parsed.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            writeNeoIdResponse(client, 400, "NeoID rejected the authorization request.")
            throw IllegalStateException("NeoID authorization failed: $error")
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
