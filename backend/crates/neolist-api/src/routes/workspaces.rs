use axum::{
    extract::{Path, State},
    http::StatusCode,
    Json,
};
use chrono::{DateTime, Utc};
use neolist_auth::{generate_opaque_token, sha256_hex};
use neolist_domain::{normalize_email, WorkspaceMember, WorkspaceRole};
use neolist_persistence::workspace_repo::{
    accept_invitation, create_invitation, create_shared_workspace, list_user_workspaces,
    list_workspace_members, remove_workspace_member, WorkspaceSummary,
};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{error::ApiError, extractors::AuthUser, state::AppState};

#[derive(Debug, Serialize)]
pub struct WorkspacesResponse {
    pub workspaces: Vec<WorkspaceSummary>,
}

#[derive(Debug, Deserialize)]
pub struct CreateWorkspaceRequest {
    pub id: Option<Uuid>,
    pub name: String,
    #[serde(default = "default_icon")]
    pub icon_key: String,
}

fn default_icon() -> String {
    "home".to_string()
}

#[derive(Debug, Serialize)]
pub struct MembersResponse {
    pub members: Vec<WorkspaceMember>,
}

#[derive(Debug, Deserialize)]
pub struct CreateInvitationRequest {
    pub invited_email: Option<String>,
    #[serde(default = "default_invite_role")]
    pub role: WorkspaceRole,
    #[serde(default = "default_ttl_hours")]
    pub ttl_hours: i64,
}

fn default_invite_role() -> WorkspaceRole {
    WorkspaceRole::Member
}

fn default_ttl_hours() -> i64 {
    72
}

#[derive(Debug, Serialize)]
pub struct CreateInvitationResponse {
    pub invitation_id: Uuid,
    pub workspace_id: Uuid,
    pub role: WorkspaceRole,
    pub invite_code: String,
    pub expires_at: DateTime<Utc>,
}

#[derive(Debug, Deserialize)]
pub struct AcceptInvitationRequest {
    pub invite_code: String,
}

pub async fn list_workspaces(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<WorkspacesResponse>, ApiError> {
    let workspaces = list_user_workspaces(&state.pool, auth.user_id).await?;
    Ok(Json(WorkspacesResponse { workspaces }))
}

pub async fn create_workspace(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(req): Json<CreateWorkspaceRequest>,
) -> Result<(StatusCode, Json<WorkspaceSummary>), ApiError> {
    let id = req.id.unwrap_or_else(Uuid::now_v7);
    let ws =
        create_shared_workspace(&state.pool, auth.user_id, id, &req.name, &req.icon_key).await?;
    Ok((StatusCode::CREATED, Json(ws)))
}

pub async fn list_members(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
) -> Result<Json<MembersResponse>, ApiError> {
    let members = list_workspace_members(&state.pool, auth.user_id, workspace_id).await?;
    Ok(Json(MembersResponse { members }))
}

pub async fn create_workspace_invitation(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    Json(req): Json<CreateInvitationRequest>,
) -> Result<(StatusCode, Json<CreateInvitationResponse>), ApiError> {
    let invited_email = match req.invited_email {
        Some(ref e) if !e.trim().is_empty() => Some(normalize_email(e)?),
        _ => None,
    };

    let invite_code = generate_opaque_token("nlt_inv_");
    let token_hash = sha256_hex(&invite_code);

    let created = create_invitation(
        &state.pool,
        auth.user_id,
        workspace_id,
        invited_email,
        req.role,
        &token_hash,
        req.ttl_hours,
    )
    .await?;

    Ok((
        StatusCode::CREATED,
        Json(CreateInvitationResponse {
            invitation_id: created.invitation_id,
            workspace_id: created.workspace_id,
            role: created.role,
            invite_code,
            expires_at: created.expires_at,
        }),
    ))
}

pub async fn accept_workspace_invitation(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(req): Json<AcceptInvitationRequest>,
) -> Result<Json<WorkspaceSummary>, ApiError> {
    let code = req.invite_code.trim();
    if code.is_empty() {
        return Err(ApiError::validation("invite_code must not be empty"));
    }
    let token_hash = sha256_hex(code);
    let caller_email =
        sqlx::query_scalar::<_, Option<String>>("SELECT email FROM users WHERE id = $1")
            .bind(auth.user_id)
            .fetch_one(&state.pool)
            .await?;

    let ws = accept_invitation(
        &state.pool,
        auth.user_id,
        caller_email.as_deref(),
        &token_hash,
    )
    .await?;
    Ok(Json(ws))
}

pub async fn delete_member(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((workspace_id, target_user_id)): Path<(Uuid, Uuid)>,
) -> Result<StatusCode, ApiError> {
    remove_workspace_member(&state.pool, auth.user_id, workspace_id, target_user_id).await?;
    Ok(StatusCode::NO_CONTENT)
}
