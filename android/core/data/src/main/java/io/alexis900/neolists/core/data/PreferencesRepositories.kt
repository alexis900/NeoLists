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
class PreferencesRepositoryImpl @Inject constructor(
    private val api: NeoListApi,
    private val sessionStore: SessionStore
) : PreferencesRepository {
    override val themeFlow: Flow<String> = sessionStore.themeFlow

    override val accentColorFlow: Flow<String> = sessionStore.accentColorFlow

    override val relativeDatesFlow: Flow<Boolean> = sessionStore.relativeDatesFlow

    override suspend fun setTheme(theme: String): Result<Unit> = runCatching {
        sessionStore.setTheme(theme)
        api.updatePreferences(
            UpdatePreferencesRequestDto(theme, accentColor = sessionStore.getAccentColor())
        )
        Unit
    }

    override suspend fun setAccentColor(accent: String): Result<Unit> = runCatching {
        sessionStore.setAccentColor(accent)
        api.updatePreferences(
            UpdatePreferencesRequestDto(
                sessionStore.getTheme(),
                accentColor = accent,
                relativeDates = sessionStore.getRelativeDates()
            )
        )
        Unit
    }

    override suspend fun setRelativeDates(enabled: Boolean): Result<Unit> = runCatching {
        sessionStore.setRelativeDates(enabled)
        api.updatePreferences(
            UpdatePreferencesRequestDto(
                sessionStore.getTheme(),
                accentColor = sessionStore.getAccentColor(),
                relativeDates = enabled,
                dayStartHour = sessionStore.getDayStartHour()
            )
        )
        Unit
    }

    override suspend fun setDayStartHour(hour: Int): Result<Unit> = runCatching {
        sessionStore.setDayStartHour(hour)
        api.updatePreferences(
            UpdatePreferencesRequestDto(
                sessionStore.getTheme(),
                accentColor = sessionStore.getAccentColor(),
                relativeDates = sessionStore.getRelativeDates(),
                dayStartHour = hour
            )
        )
        Unit
    }

    override suspend fun refresh(): Result<Unit> = runCatching {
        val remote = api.preferences()
        sessionStore.setTheme(remote.theme)
        sessionStore.setAccentColor(remote.accentColor)
        sessionStore.setRelativeDates(remote.relativeDates)
        sessionStore.setDayStartHour(remote.dayStartHour)
        Unit
    }
}

