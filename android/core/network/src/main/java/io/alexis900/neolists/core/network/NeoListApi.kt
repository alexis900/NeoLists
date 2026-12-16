package io.alexis900.neolists.core.network

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface NeoListApi {
    @GET("v1/meta")
    suspend fun serverMeta(): ServerMetaDto

    @GET("v1/help")
    suspend fun help(@Query("lang") lang: String): okhttp3.ResponseBody

    @POST("v1/auth/register")
    suspend fun register(@Body body: RegisterRequestDto): AuthResponseDto

    @POST("v1/auth/login")
    suspend fun login(@Body body: LoginRequestDto): AuthResponseDto

    @POST("v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequestDto): TokenBundleDto

    @GET("v1/auth/me")
    suspend fun authMethods(): AuthMethodsDto

    @GET("v1/auth/avatar")
    suspend fun avatar(): okhttp3.ResponseBody

    @GET("v1/workspaces/{workspaceId}/members/{userId}/avatar")
    suspend fun memberAvatar(
        @Path("workspaceId") workspaceId: String,
        @Path("userId") userId: String
    ): okhttp3.ResponseBody

    @GET("v1/workspaces/{workspaceId}/members")
    suspend fun listMembers(@Path("workspaceId") workspaceId: String): MembersResponseDto

    @DELETE("v1/workspaces/{workspaceId}")
    suspend fun deleteWorkspace(@Path("workspaceId") workspaceId: String)

    @POST("v1/workspaces/{workspaceId}/purge")
    suspend fun purgeWorkspace(
        @Path("workspaceId") workspaceId: String,
        @Body body: PurgeWorkspaceRequestDto
    ): PurgeWorkspaceResponseDto

    @PATCH("v1/workspaces/{workspaceId}")
    suspend fun updateWorkspace(
        @Path("workspaceId") workspaceId: String,
        @Body body: UpdateWorkspaceRequestDto
    ): WorkspaceSummaryDto

    @GET("v1/workspaces/{workspaceId}/invitations")
    suspend fun listInvitations(@Path("workspaceId") workspaceId: String): InvitationsResponseDto

    @DELETE("v1/workspaces/{workspaceId}/invitations/{invitationId}")
    suspend fun revokeInvitation(
        @Path("workspaceId") workspaceId: String,
        @Path("invitationId") invitationId: String
    )

    @POST("v1/workspaces/{workspaceId}/transfer")
    suspend fun transferOwnership(
        @Path("workspaceId") workspaceId: String,
        @Body body: TransferOwnershipRequestDto
    ): WorkspaceSummaryDto

    @GET("v1/auth/neoid/config")
    suspend fun neoidConfig(): NeoIdConfigDto

    @GET("v1/preferences")
    suspend fun preferences(): PreferencesDto

    @PUT("v1/preferences")
    suspend fun updatePreferences(@Body body: UpdatePreferencesRequestDto): PreferencesDto

    @POST("v1/auth/neoid/exchange")
    suspend fun neoidExchange(@Body body: NeoIdExchangeRequestDto): AuthResponseDto

    @POST("v1/auth/logout")
    suspend fun logout(@Body body: LogoutRequestDto)

    @GET("v1/workspaces")
    suspend fun listWorkspaces(): WorkspacesResponseDto

    @POST("v1/workspaces")
    suspend fun createWorkspace(@Body body: CreateWorkspaceRequestDto): WorkspaceSummaryDto

    @POST("v1/workspaces/{workspaceId}/invitations")
    suspend fun createInvitation(
        @Path("workspaceId") workspaceId: String,
        @Body body: CreateInvitationRequestDto
    ): CreateInvitationResponseDto

    @POST("v1/invitations/accept")
    suspend fun acceptInvitation(@Body body: AcceptInvitationRequestDto): WorkspaceSummaryDto

    @DELETE("v1/workspaces/{workspaceId}/members/{userId}")
    suspend fun removeMember(
        @Path("workspaceId") workspaceId: String,
        @Path("userId") userId: String
    )

    @POST("v1/sync/push")
    suspend fun syncPush(@Body body: SyncPushRequestDto): SyncPushResponseDto

    @GET("v1/sync/pull")
    suspend fun syncPull(
        @Query("cursor") cursor: Long,
        @Query("limit") limit: Int = 200,
        /** Set after wiping the local copy; bypasses the compaction floor once. */
        @Query("reset") reset: Boolean = false
    ): SyncPullResponseDto
}
