use axum::{
    extract::{Path, State},
    http::{HeaderMap, StatusCode},
    response::Response,
    Json,
};
use neolist_auth::{generate_opaque_token, sha256_hex};
use neolist_domain::{normalize_email, WorkspaceMember, WorkspaceRole};
use neolist_persistence::workspace_repo::{
    accept_invitation, create_invitation, create_shared_workspace, delete_shared_workspace,
    list_pending_invitations, list_user_workspaces, list_workspace_members,
    remove_workspace_member, revoke_invitation, transfer_workspace_ownership, update_workspace,
    PendingInvitation, WorkspaceSummary,
};
use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::{audit, avatars::proxy_avatar, error::ApiError, extractors::AuthUser, state::AppState};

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
pub struct UpdateWorkspaceRequest {
    pub name: Option<String>,
    pub icon_key: Option<String>,
}

#[derive(Debug, Serialize)]
pub struct InvitationsResponse {
    pub invitations: Vec<PendingInvitation>,
}

#[derive(Debug, Deserialize)]
pub struct TransferOwnershipRequest {
    pub user_id: Uuid,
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
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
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

fn validate_icon_key(icon_key: &str) -> Result<(), ApiError> {
    if icon_key.is_empty()
        || icon_key.chars().count() > 40
        || icon_key
            .chars()
            .any(|c| c.is_control() || c.is_whitespace())
    {
        return Err(ApiError::validation("icon_key is invalid"));
    }
    Ok(())
}

pub async fn create_workspace(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(req): Json<CreateWorkspaceRequest>,
) -> Result<(StatusCode, Json<WorkspaceSummary>), ApiError> {
    validate_icon_key(&req.icon_key)?;
    let id = req.id.unwrap_or_else(Uuid::now_v7);
    let ws =
        create_shared_workspace(&state.pool, auth.user_id, id, &req.name, &req.icon_key).await?;
    Ok((StatusCode::CREATED, Json(ws)))
}

/// Soft-deletes a shared workspace. Only the owner may do it; personal
/// workspaces are never deletable.
pub async fn delete_workspace(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    headers: HeaderMap,
) -> Result<StatusCode, ApiError> {
    delete_shared_workspace(&state.pool, auth.user_id, workspace_id).await?;
    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "workspace.deleted",
        Some("workspace"),
        Some(workspace_id),
        Some(&headers),
    )
    .await;
    Ok(StatusCode::NO_CONTENT)
}

pub async fn update_workspace_details(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    Json(req): Json<UpdateWorkspaceRequest>,
) -> Result<Json<WorkspaceSummary>, ApiError> {
    if let Some(icon_key) = req.icon_key.as_deref() {
        validate_icon_key(icon_key)?;
    }
    let ws = update_workspace(
        &state.pool,
        auth.user_id,
        workspace_id,
        req.name,
        req.icon_key,
    )
    .await?;
    Ok(Json(ws))
}

pub async fn list_invitations(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
) -> Result<Json<InvitationsResponse>, ApiError> {
    let invitations = list_pending_invitations(&state.pool, auth.user_id, workspace_id).await?;
    Ok(Json(InvitationsResponse { invitations }))
}

pub async fn revoke_workspace_invitation(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((workspace_id, invitation_id)): Path<(Uuid, Uuid)>,
    headers: HeaderMap,
) -> Result<StatusCode, ApiError> {
    revoke_invitation(&state.pool, auth.user_id, workspace_id, invitation_id).await?;
    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "invitation.revoked",
        Some("invitation"),
        Some(invitation_id),
        Some(&headers),
    )
    .await;
    Ok(StatusCode::NO_CONTENT)
}

pub async fn transfer_ownership(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    headers: HeaderMap,
    Json(req): Json<TransferOwnershipRequest>,
) -> Result<Json<WorkspaceSummary>, ApiError> {
    let ws =
        transfer_workspace_ownership(&state.pool, auth.user_id, workspace_id, req.user_id).await?;
    audit::record(
        &state.pool,
        Some(auth.user_id),
        "workspace.transferred",
        Some("workspace"),
        Some(workspace_id),
        serde_json::json!({ "owner": ws.owner_user_id }),
        Some(&headers),
    )
    .await;
    Ok(Json(ws))
}

pub async fn list_members(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
) -> Result<Json<MembersResponse>, ApiError> {
    let members = list_workspace_members(&state.pool, auth.user_id, workspace_id).await?;
    Ok(Json(MembersResponse { members }))
}

/// Proxies another member's NeoID profile image to an authenticated workspace member.
pub async fn member_avatar(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((workspace_id, user_id)): Path<(Uuid, Uuid)>,
    headers: HeaderMap,
) -> Result<Response, ApiError> {
    let is_member: Option<i64> = sqlx::query_scalar(
        "SELECT 1::bigint FROM workspace_members
         WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL",
    )
    .bind(workspace_id)
    .bind(auth.user_id)
    .fetch_optional(&state.pool)
    .await?;
    if is_member.is_none() {
        return Err(ApiError::new(
            StatusCode::FORBIDDEN,
            "WORKSPACE_ACCESS_REVOKED",
            "you are not an active member of this workspace",
        ));
    }
    let url: Option<String> = sqlx::query_scalar::<_, Option<String>>(
        "SELECT u.avatar_url FROM users u
         JOIN workspace_members wm ON wm.user_id = u.id
         WHERE wm.workspace_id = $1 AND wm.user_id = $2
           AND wm.status = 'active' AND wm.deleted_at IS NULL",
    )
    .bind(workspace_id)
    .bind(user_id)
    .fetch_optional(&state.pool)
    .await?
    .flatten();
    proxy_avatar(&state, user_id, url, &headers).await
}

pub async fn create_workspace_invitation(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    headers: HeaderMap,
    Json(req): Json<CreateInvitationRequest>,
) -> Result<(StatusCode, Json<CreateInvitationResponse>), ApiError> {
    let invited_email = match req.invited_email {
        Some(ref e) if !e.trim().is_empty() => Some(normalize_email(e)?),
        _ => None,
    };

    let invite_code = generate_opaque_token("nlt_inv_");
    let token_hash = sha256_hex(&invite_code);

    let audit_email = invited_email.clone();
    let created = create_invitation(
        &state.pool,
        auth.user_id,
        workspace_id,
        invited_email.clone(),
        req.role,
        &token_hash,
        req.ttl_hours,
    )
    .await?;

    if let (Some(email), Some(gateway)) = (invited_email, state.mail_gateway.as_ref()) {
        let names = sqlx::query_as::<_, (String, String)>(
            "SELECT w.name, u.display_name
             FROM workspaces w, users u
             WHERE w.id = $1 AND u.id = $2 AND w.deleted_at IS NULL",
        )
        .bind(workspace_id)
        .bind(auth.user_id)
        .fetch_optional(&state.pool)
        .await?;
        if let Some((workspace_name, inviter_name)) = names {
            let expires = created.expires_at.date().to_string();
            if let Err(error) = gateway
                .send_workspace_invitation(
                    &email,
                    &workspace_name,
                    &inviter_name,
                    &invite_code,
                    &expires,
                    "es",
                )
                .await
            {
                tracing::warn!(%error, "cannot send the workspace invitation email");
            }
        }
    }

    audit::record(
        &state.pool,
        Some(auth.user_id),
        "invitation.created",
        Some("invitation"),
        Some(created.invitation_id),
        serde_json::json!({ "email": audit_email }),
        Some(&headers),
    )
    .await;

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
    headers: HeaderMap,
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
    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "invitation.accepted",
        Some("workspace"),
        Some(ws.id),
        Some(&headers),
    )
    .await;
    Ok(Json(ws))
}

pub async fn delete_member(
    State(state): State<AppState>,
    auth: AuthUser,
    Path((workspace_id, target_user_id)): Path<(Uuid, Uuid)>,
    headers: HeaderMap,
) -> Result<StatusCode, ApiError> {
    remove_workspace_member(&state.pool, auth.user_id, workspace_id, target_user_id).await?;
    let leaving = auth.user_id == target_user_id;
    audit::record(
        &state.pool,
        Some(auth.user_id),
        if leaving {
            "member.left"
        } else {
            "member.removed"
        },
        Some("user"),
        Some(target_user_id),
        serde_json::json!({ "workspace": workspace_id }),
        Some(&headers),
    )
    .await;
    Ok(StatusCode::NO_CONTENT)
}

#[derive(Debug, serde::Deserialize)]
pub struct PurgeWorkspaceRequest {
    pub entity: String,
}

#[derive(Debug, serde::Serialize)]
pub struct PurgeWorkspaceResponse {
    pub deleted: i64,
}

/// Bulk soft-delete of the caller's own data in a workspace. It never touches
/// other members: only tasks and lists they created and habits they own (with
/// their records and reminder).
pub async fn purge_workspace(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(workspace_id): Path<Uuid>,
    headers: HeaderMap,
    Json(req): Json<PurgeWorkspaceRequest>,
) -> Result<Json<PurgeWorkspaceResponse>, ApiError> {
    let member = sqlx::query_scalar::<_, i64>(
        r#"
        SELECT 1::bigint
        FROM workspace_members
        WHERE workspace_id = $1
          AND user_id = $2
          AND status = 'active'
          AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(auth.user_id)
    .fetch_optional(&state.pool)
    .await?;
    if member.is_none() {
        return Err(ApiError::forbidden(
            "FORBIDDEN",
            "not a member of that workspace",
        ));
    }

    let mut tx = state.pool.begin().await?;
    let deleted = match req.entity.as_str() {
        "tasks" => sqlx::query(
            r#"
            UPDATE tasks
            SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
            WHERE workspace_id = $1
              AND created_by_user_id = $2
              AND deleted_at IS NULL
            "#,
        )
        .bind(workspace_id)
        .bind(auth.user_id)
        .execute(&mut *tx)
        .await?
        .rows_affected(),
        "habits" => {
            let habits = sqlx::query(
                r#"
                UPDATE habits
                SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
                WHERE workspace_id = $1
                  AND owner_user_id = $2
                  AND deleted_at IS NULL
                "#,
            )
            .bind(workspace_id)
            .bind(auth.user_id)
            .execute(&mut *tx)
            .await?
            .rows_affected();
            let completions = sqlx::query(
                r#"
                UPDATE habit_completions c
                SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
                FROM habits h
                WHERE h.id = c.habit_id
                  AND h.workspace_id = $1
                  AND h.owner_user_id = $2
                  AND c.user_id = $2
                  AND c.deleted_at IS NULL
                "#,
            )
            .bind(workspace_id)
            .bind(auth.user_id)
            .execute(&mut *tx)
            .await?
            .rows_affected();
            let reminders = sqlx::query(
                r#"
                UPDATE habit_reminders r
                SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
                FROM habits h
                WHERE h.id = r.habit_id
                  AND h.workspace_id = $1
                  AND h.owner_user_id = $2
                  AND r.user_id = $2
                  AND r.deleted_at IS NULL
                "#,
            )
            .bind(workspace_id)
            .bind(auth.user_id)
            .execute(&mut *tx)
            .await?
            .rows_affected();
            habits + completions + reminders
        }
        "lists" => {
            let lists = sqlx::query(
                r#"
                UPDATE lists
                SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
                WHERE workspace_id = $1
                  AND created_by_user_id = $2
                  AND deleted_at IS NULL
                "#,
            )
            .bind(workspace_id)
            .bind(auth.user_id)
            .execute(&mut *tx)
            .await?
            .rows_affected();
            let items = sqlx::query(
                r#"
                UPDATE list_items i
                SET deleted_at = now(), updated_at = now(), server_seq = nextval('sync_global_seq')
                FROM lists l
                WHERE l.id = i.list_id
                  AND l.workspace_id = $1
                  AND l.created_by_user_id = $2
                  AND i.deleted_at IS NULL
                "#,
            )
            .bind(workspace_id)
            .bind(auth.user_id)
            .execute(&mut *tx)
            .await?
            .rows_affected();
            lists + items
        }
        _ => {
            return Err(ApiError::validation(
                "entity must be tasks, habits or lists",
            ))
        }
    };
    tx.commit().await?;

    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "profile.purged",
        Some("workspace"),
        Some(workspace_id),
        Some(&headers),
    )
    .await;

    Ok(Json(PurgeWorkspaceResponse {
        deleted: deleted as i64,
    }))
}
