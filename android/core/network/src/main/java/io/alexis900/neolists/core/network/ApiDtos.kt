package io.alexis900.neolists.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class AuthMethodsDto(
    val providers: List<String> = emptyList()
)

@Serializable
data class NeoIdConfigDto(
    val enabled: Boolean = false,
    val issuer: String? = null,
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("redirect_uri") val redirectUri: String? = null,
    val scopes: String? = null
)

@Serializable
data class PreferencesDto(
    val theme: String = "system"
)

@Serializable
data class UpdatePreferencesRequestDto(
    val theme: String
)

@Serializable
data class NeoIdExchangeRequestDto(
    val code: String,
    @SerialName("code_verifier") val codeVerifier: String,
    val nonce: String,
    val device: DevicePayloadDto
)

@Serializable
data class ServerMetaDto(
    val service: String,
    val version: String,
    @SerialName("auth_providers") val authProviders: List<String> = emptyList(),
    @SerialName("max_sync_batch_size") val maxSyncBatchSize: Int = 100
)

@Serializable
data class DevicePayloadDto(
    val id: String,
    val name: String,
    val platform: String = "android",
    @SerialName("app_version") val appVersion: String = "0.1.0"
)

@Serializable
data class RegisterRequestDto(
    val email: String,
    val password: String,
    @SerialName("display_name") val displayName: String,
    val device: DevicePayloadDto
)

@Serializable
data class LoginRequestDto(
    val email: String,
    val password: String,
    val device: DevicePayloadDto
)

@Serializable
data class RefreshRequestDto(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class LogoutRequestDto(
    @SerialName("device_id") val deviceId: String
)

@Serializable
data class UserProfileDto(
    val id: String,
    val email: String? = null,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String = "emerald",
    @SerialName("avatar_url") val avatarUrl: String? = null
)

@Serializable
data class TokenBundleDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("refresh_token") val refreshToken: String
)

@Serializable
data class AuthResponseDto(
    val user: UserProfileDto,
    val tokens: TokenBundleDto
)

@Serializable
data class WorkspaceSummaryDto(
    val id: String,
    val kind: String,
    val name: String,
    @SerialName("icon_key") val iconKey: String,
    @SerialName("owner_user_id") val ownerUserId: String,
    @SerialName("my_role") val myRole: String,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String
)

@Serializable
data class WorkspacesResponseDto(
    val workspaces: List<WorkspaceSummaryDto>
)

@Serializable
data class CreateWorkspaceRequestDto(
    val id: String,
    val name: String,
    @SerialName("icon_key") val iconKey: String = "home"
)

@Serializable
data class CreateInvitationRequestDto(
    @SerialName("invited_email") val invitedEmail: String? = null,
    val role: String = "member",
    @SerialName("ttl_hours") val ttlHours: Long = 72
)

@Serializable
data class CreateInvitationResponseDto(
    @SerialName("invitation_id") val invitationId: String,
    @SerialName("workspace_id") val workspaceId: String,
    val role: String,
    @SerialName("invite_code") val inviteCode: String,
    @SerialName("expires_at") val expiresAt: String
)

@Serializable
data class AcceptInvitationRequestDto(
    @SerialName("invite_code") val inviteCode: String
)

@Serializable
data class SyncOperationInputDto(
    @SerialName("operation_id") val operationId: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("entity_type") val entityType: String,
    @SerialName("entity_id") val entityId: String,
    @SerialName("op_type") val opType: String,
    @SerialName("base_version") val baseVersion: Long? = null,
    val payload: JsonObject
)

@Serializable
data class SyncPushRequestDto(
    @SerialName("device_id") val deviceId: String,
    val operations: List<SyncOperationInputDto>
)

@Serializable
data class SyncConflictDto(
    val reason: String,
    @SerialName("server_entity") val serverEntity: JsonObject
)

@Serializable
data class SyncOpResultDto(
    @SerialName("operation_id") val operationId: String,
    val status: String,
    @SerialName("entity_version") val entityVersion: Long? = null,
    @SerialName("server_seq") val serverSeq: Long? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
    val conflict: SyncConflictDto? = null
)

@Serializable
data class SyncPushResponseDto(
    val results: List<SyncOpResultDto>,
    @SerialName("latest_server_seq") val latestServerSeq: Long
)

@Serializable
data class WorkspaceDto(
    val id: String,
    val kind: String,
    val name: String,
    @SerialName("icon_key") val iconKey: String,
    @SerialName("owner_user_id") val ownerUserId: String,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class WorkspaceMemberDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_color") val avatarColor: String,
    val role: String,
    val status: String,
    @SerialName("joined_at") val joinedAt: String,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class TaskDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("created_by_user_id") val createdByUserId: String,
    @SerialName("assigned_to_user_id") val assignedToUserId: String? = null,
    @SerialName("updated_by_user_id") val updatedByUserId: String,
    val title: String,
    val notes: String,
    val status: String,
    val priority: String,
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("completed_by_user_id") val completedByUserId: String? = null,
    val position: Double,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class TaskListDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("created_by_user_id") val createdByUserId: String,
    @SerialName("updated_by_user_id") val updatedByUserId: String,
    val title: String,
    val kind: String,
    @SerialName("color_key") val colorKey: String,
    @SerialName("archived_at") val archivedAt: String? = null,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class ListItemDto(
    val id: String,
    @SerialName("list_id") val listId: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("created_by_user_id") val createdByUserId: String,
    @SerialName("updated_by_user_id") val updatedByUserId: String,
    val label: String,
    @SerialName("quantity_text") val quantityText: String? = null,
    val category: String? = null,
    @SerialName("is_checked") val isChecked: Boolean,
    @SerialName("checked_at") val checkedAt: String? = null,
    @SerialName("checked_by_user_id") val checkedByUserId: String? = null,
    val position: Double,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class SyncChangesDto(
    val workspaces: List<WorkspaceDto> = emptyList(),
    @SerialName("workspace_members") val workspaceMembers: List<WorkspaceMemberDto> = emptyList(),
    val tasks: List<TaskDto> = emptyList(),
    val lists: List<TaskListDto> = emptyList(),
    @SerialName("list_items") val listItems: List<ListItemDto> = emptyList()
)

@Serializable
data class SyncPullResponseDto(
    val cursor: Long,
    @SerialName("next_cursor") val nextCursor: Long,
    @SerialName("has_more") val hasMore: Boolean,
    @SerialName("full_resync_required") val fullResyncRequired: Boolean,
    @SerialName("revoked_workspace_ids") val revokedWorkspaceIds: List<String> = emptyList(),
    val changes: SyncChangesDto
)
