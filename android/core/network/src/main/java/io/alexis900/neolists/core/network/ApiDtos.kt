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
    val theme: String = "system",
    @SerialName("default_due_hour") val defaultDueHour: Int = 9,
    @SerialName("week_start") val weekStart: String = "monday",
    @SerialName("default_task_view") val defaultTaskView: String = "all",
    @SerialName("quiet_hours_enabled") val quietHoursEnabled: Boolean = false,
    @SerialName("quiet_hours_start") val quietHoursStart: Int = 23,
    @SerialName("quiet_hours_end") val quietHoursEnd: Int = 8,
    @SerialName("notification_sound") val notificationSound: Boolean = true,
    @SerialName("notification_vibration") val notificationVibration: Boolean = true,
    @SerialName("time_format") val timeFormat: String = "24h",
    @SerialName("date_format") val dateFormat: String = "dmy",
    val language: String = "system",
    @SerialName("accent_color") val accentColor: String = "coral",
    @SerialName("relative_dates") val relativeDates: Boolean = true,
    @SerialName("day_start_hour") val dayStartHour: Int = 0,
    @SerialName("nav_tab_order") val navTabOrder: String = "tasks,habits,lists,spaces",
    @SerialName("hidden_nav_tabs") val hiddenNavTabs: String = "",
    @SerialName("nav_task_badge") val navTaskBadge: Boolean = true,
    @SerialName("fab_position") val fabPosition: String = "right",
    @SerialName("quick_add_actions") val quickAddActions: String = io.alexis900.neolists.core.model.QuickAddConfig.DEFAULT_WIRE
)

@Serializable
data class PurgeWorkspaceRequestDto(val entity: String)

@Serializable
data class PurgeWorkspaceResponseDto(val deleted: Long)

@Serializable
data class UpdatePreferencesRequestDto(
    val theme: String,
    @SerialName("default_due_hour") val defaultDueHour: Int? = null,
    @SerialName("week_start") val weekStart: String? = null,
    @SerialName("default_task_view") val defaultTaskView: String? = null,
    @SerialName("quiet_hours_enabled") val quietHoursEnabled: Boolean? = null,
    @SerialName("quiet_hours_start") val quietHoursStart: Int? = null,
    @SerialName("quiet_hours_end") val quietHoursEnd: Int? = null,
    @SerialName("notification_sound") val notificationSound: Boolean? = null,
    @SerialName("notification_vibration") val notificationVibration: Boolean? = null,
    @SerialName("time_format") val timeFormat: String? = null,
    @SerialName("date_format") val dateFormat: String? = null,
    val language: String? = null,
    @SerialName("accent_color") val accentColor: String? = null,
    @SerialName("relative_dates") val relativeDates: Boolean? = null,
    @SerialName("day_start_hour") val dayStartHour: Int? = null,
    @SerialName("nav_tab_order") val navTabOrder: String? = null,
    @SerialName("hidden_nav_tabs") val hiddenNavTabs: String? = null,
    @SerialName("nav_task_badge") val navTaskBadge: Boolean? = null,
    @SerialName("fab_position") val fabPosition: String? = null,
    @SerialName("quick_add_actions") val quickAddActions: String? = null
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
data class MembersResponseDto(
    val members: List<WorkspaceMemberDto> = emptyList()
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
    @SerialName("has_avatar") val hasAvatar: Boolean = false,
    val role: String,
    val status: String,
    @SerialName("joined_at") val joinedAt: String,
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class PendingInvitationDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    @SerialName("invited_email") val invitedEmail: String? = null,
    val role: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class InvitationsResponseDto(
    val invitations: List<PendingInvitationDto> = emptyList()
)

@Serializable
data class UpdateWorkspaceRequestDto(
    val name: String? = null,
    @SerialName("icon_key") val iconKey: String? = null
)

@Serializable
data class TransferOwnershipRequestDto(
    @SerialName("user_id") val userId: String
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
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("label_ids") val labelIds: List<String> = emptyList(),
    @SerialName("parent_task_id") val parentTaskId: String? = null,
    val recurrence: String? = null,
    @SerialName("deadline_at") val deadlineAt: String? = null,
    @SerialName("reminder_at") val reminderAt: String? = null,
    @SerialName("location_name") val locationName: String? = null,
    @SerialName("attachment_url") val attachmentUrl: String? = null
)

@Serializable
data class LabelDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String,
    val name: String,
    @SerialName("color_key") val colorKey: String,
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
    @SerialName("list_items") val listItems: List<ListItemDto> = emptyList(),
    val labels: List<LabelDto> = emptyList(),
    val habits: List<HabitDto> = emptyList(),
    @SerialName("habit_categories") val habitCategories: List<HabitCategoryDto> = emptyList(),
    @SerialName("habit_completions") val habitCompletions: List<HabitCompletionDto> = emptyList(),
    @SerialName("habit_reminders") val habitReminders: List<HabitReminderDto> = emptyList()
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



@Serializable
data class HabitDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    @SerialName("owner_user_id") val ownerUserId: String,
    @SerialName("category_id") val categoryId: String? = null,
    val name: String,
    val description: String = "",
    @SerialName("icon_key") val iconKey: String = "habit",
    @SerialName("color_key") val colorKey: String = "emerald",
    val kind: String = "build",
    val unit: String? = null,
    val target: Int? = null,
    @SerialName("goal_scope") val goalScope: String = "individual",
    val frequency: String = "daily",
    @SerialName("days_of_week") val daysOfWeek: List<Int> = emptyList(),
    @SerialName("times_per_period") val timesPerPeriod: Int? = null,
    @SerialName("interval_days") val intervalDays: Int? = null,
    @SerialName("starts_on") val startsOn: String,
    @SerialName("ends_on") val endsOn: String? = null,
    val status: String = "active",
    val visibility: String = "shared",
    val version: Long,
    @SerialName("server_seq") val serverSeq: Long,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class HabitCategoryDto(
    val id: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    @SerialName("owner_user_id") val ownerUserId: String,
    val name: String,
    @SerialName("color_key") val colorKey: String = "emerald",
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("server_seq") val serverSeq: Long
)

@Serializable
data class HabitCompletionDto(
    val id: String,
    @SerialName("habit_id") val habitId: String,
    @SerialName("workspace_id") val workspaceId: String? = null,
    @SerialName("user_id") val userId: String,
    @SerialName("completed_on") val completedOn: String,
    val timezone: String = "UTC",
    val amount: Int,
    val note: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("server_seq") val serverSeq: Long
)

@Serializable
data class HabitReminderDto(
    @SerialName("habit_id") val habitId: String,
    @SerialName("user_id") val userId: String,
    val hour: Int,
    val minute: Int,
    val days: List<Int> = emptyList(),
    val enabled: Boolean = true,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("server_seq") val serverSeq: Long
)
