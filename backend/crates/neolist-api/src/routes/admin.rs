//! Web administration panel served by the same binary as the API.
//!
//! Access is gated by `NEOLIST_ADMIN_TOKEN` (or `[admin] token`) plus a random
//! in-memory session cookie. It never exposes other users' item contents: only
//! counts, account metadata, audit events and profile-scoped purges.

use std::time::{Duration, Instant};

use axum::{
    body::Body,
    extract::{Path, Query, Request, State},
    http::{header, HeaderMap, HeaderValue, Method, StatusCode},
    middleware::Next,
    response::{IntoResponse, Response},
    Json,
};
use neolist_auth::generate_opaque_token;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::{audit, error::ApiError, state::AppState};

const SESSION_TTL: Duration = Duration::from_secs(12 * 3600);
const COOKIE_NAME: &str = "neolist_admin";

fn asset(content_type: &'static str, body: &'static str) -> Response {
    let mut response = Response::new(Body::from(body));
    let headers = response.headers_mut();
    headers.insert(header::CONTENT_TYPE, HeaderValue::from_static(content_type));
    headers.insert(
        header::CONTENT_SECURITY_POLICY,
        HeaderValue::from_static(
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; \
             frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
        ),
    );
    headers.insert(
        header::X_CONTENT_TYPE_OPTIONS,
        HeaderValue::from_static("nosniff"),
    );
    headers.insert(header::X_FRAME_OPTIONS, HeaderValue::from_static("DENY"));
    headers.insert(header::CACHE_CONTROL, HeaderValue::from_static("no-store"));
    headers.insert(
        header::REFERRER_POLICY,
        HeaderValue::from_static("no-referrer"),
    );
    response
}

/// Sends `/admin` to `/admin/` so relative asset links also work when the
/// service is mounted under a subpath through a reverse proxy.
pub async fn page_redirect(State(state): State<AppState>) -> Result<Response, ApiError> {
    ensure_configured(&state)?;
    let mut response = Response::new(Body::empty());
    *response.status_mut() = StatusCode::PERMANENT_REDIRECT;
    response
        .headers_mut()
        .insert(header::LOCATION, HeaderValue::from_static("admin/"));
    Ok(response)
}

pub async fn page(State(state): State<AppState>) -> Result<Response, ApiError> {
    ensure_configured(&state)?;
    Ok(asset(
        "text/html; charset=utf-8",
        include_str!("../admin_ui.html"),
    ))
}

pub async fn script(State(state): State<AppState>) -> Result<Response, ApiError> {
    ensure_configured(&state)?;
    Ok(asset(
        "text/javascript; charset=utf-8",
        include_str!("../admin_ui.js"),
    ))
}

pub async fn style(State(state): State<AppState>) -> Result<Response, ApiError> {
    ensure_configured(&state)?;
    Ok(asset(
        "text/css; charset=utf-8",
        include_str!("../admin_ui.css"),
    ))
}

fn ensure_configured(state: &AppState) -> Result<(), ApiError> {
    if state.config.admin_token.is_some() {
        Ok(())
    } else {
        Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "admin panel is disabled",
        ))
    }
}

/// Rejects cross-origin state changes on the admin API even though the session
/// cookie is already SameSite=Strict and the router no longer enables CORS.
pub async fn guard_request(request: Request, next: Next) -> Response {
    let method = request.method().clone();
    if method != Method::GET && method != Method::HEAD && method != Method::OPTIONS {
        let headers = request.headers();
        let cross_site = headers
            .get("sec-fetch-site")
            .and_then(|value| value.to_str().ok())
            .map(|value| value.eq_ignore_ascii_case("cross-site"))
            .unwrap_or(false);
        let origin_mismatch = headers
            .get(header::ORIGIN)
            .and_then(|value| value.to_str().ok())
            .map(|origin| {
                let host = headers
                    .get(header::HOST)
                    .and_then(|value| value.to_str().ok())
                    .unwrap_or_default();
                !origin_matches_host(origin, host)
            })
            .unwrap_or(false);
        if cross_site || origin_mismatch {
            return (
                StatusCode::FORBIDDEN,
                Json(json!({
                    "error": {
                        "code": "CROSS_ORIGIN_REQUEST",
                        "message": "cross-origin admin requests are not allowed"
                    }
                })),
            )
                .into_response();
        }
    }
    next.run(request).await
}

fn origin_matches_host(origin: &str, host: &str) -> bool {
    if host.is_empty() {
        return false;
    }
    let authority = origin
        .strip_prefix("https://")
        .or_else(|| origin.strip_prefix("http://"))
        .unwrap_or("")
        .split('/')
        .next()
        .unwrap_or("");
    authority.eq_ignore_ascii_case(host)
}

fn session_token(headers: &HeaderMap) -> Option<String> {
    headers
        .get_all(header::COOKIE)
        .iter()
        .filter_map(|value| value.to_str().ok())
        .flat_map(|value| value.split(';'))
        .find_map(|part| {
            part.trim()
                .strip_prefix(&format!("{COOKIE_NAME}="))
                .map(str::to_string)
        })
}

fn require_admin(state: &AppState, headers: &HeaderMap) -> Result<String, ApiError> {
    ensure_configured(state)?;
    let token = session_token(headers).ok_or_else(|| {
        ApiError::unauthorized("ADMIN_UNAUTHENTICATED", "sign in to the admin panel")
    })?;
    if !state.admin_sessions.valid(&token) {
        return Err(ApiError::unauthorized(
            "ADMIN_UNAUTHENTICATED",
            "admin session expired",
        ));
    }
    Ok(token)
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (left, right) in a.iter().zip(b.iter()) {
        diff |= left ^ right;
    }
    diff == 0
}

fn session_cookie(value: &str, max_age: u64, secure: bool) -> String {
    format!(
        "{COOKIE_NAME}={value}; Path=/; HttpOnly; SameSite=Strict; Max-Age={max_age}{}",
        if secure { "; Secure" } else { "" }
    )
}

#[derive(Debug, Deserialize)]
pub struct LoginRequest {
    token: String,
}

pub async fn login(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<LoginRequest>,
) -> Result<Response, ApiError> {
    ensure_configured(&state)?;
    let expected = state.config.admin_token.as_deref().ok_or_else(|| {
        ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "admin panel is disabled",
        )
    })?;
    if !constant_time_eq(req.token.trim().as_bytes(), expected.as_bytes()) {
        tokio::time::sleep(Duration::from_millis(400)).await;
        return Err(ApiError::unauthorized(
            "INVALID_ADMIN_TOKEN",
            "invalid admin token",
        ));
    }

    let session = generate_opaque_token("adm_");
    state
        .admin_sessions
        .issue(session.clone(), Instant::now() + SESSION_TTL);
    audit::record(
        &state.pool,
        None,
        "admin.login",
        Some("admin"),
        None,
        json!({}),
        Some(&headers),
    )
    .await;

    let mut response = Json(json!({ "ok": true })).into_response();
    let cookie = session_cookie(&session, SESSION_TTL.as_secs(), true);
    if let Ok(value) = HeaderValue::from_str(&cookie) {
        response.headers_mut().insert(header::SET_COOKIE, value);
    }
    Ok(response)
}

pub async fn logout(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Response, ApiError> {
    if let Some(token) = session_token(&headers) {
        state.admin_sessions.revoke(&token);
    }
    let mut response = Json(json!({ "ok": true })).into_response();
    let cookie = session_cookie("", 0, true);
    if let Ok(value) = HeaderValue::from_str(&cookie) {
        response.headers_mut().insert(header::SET_COOKIE, value);
    }
    Ok(response)
}

#[derive(Debug, Serialize)]
pub struct StatsResponse {
    version: &'static str,
    users: i64,
    active_users: i64,
    disabled_users: i64,
    workspaces: i64,
    personal_workspaces: i64,
    shared_workspaces: i64,
    memberships: i64,
    pending_invitations: i64,
    tasks: i64,
    lists: i64,
    habits: i64,
    habit_completions: i64,
    devices: i64,
    active_sessions: i64,
    audit_events: i64,
    database_bytes: i64,
}

pub async fn stats(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<StatsResponse>, ApiError> {
    require_admin(&state, &headers)?;
    let users: i64 = scalar(&state, "SELECT count(*) FROM users").await?;
    let active_users: i64 =
        scalar(&state, "SELECT count(*) FROM users WHERE status = 'active'").await?;
    let enabled_workspaces = scalar(
        &state,
        "SELECT count(*) FROM workspaces WHERE deleted_at IS NULL",
    )
    .await?;
    let personal_workspaces: i64 = scalar(
        &state,
        "SELECT count(*) FROM workspaces WHERE kind = 'personal' AND deleted_at IS NULL",
    )
    .await?;
    let shared_workspaces: i64 = scalar(
        &state,
        "SELECT count(*) FROM workspaces WHERE kind = 'shared' AND deleted_at IS NULL",
    )
    .await?;
    let memberships: i64 = scalar(
        &state,
        "SELECT count(*) FROM workspace_members \
         WHERE status = 'active' AND deleted_at IS NULL",
    )
    .await?;
    let pending_invitations: i64 = scalar(
        &state,
        "SELECT count(*) FROM invitations WHERE status = 'pending'",
    )
    .await?;
    let tasks: i64 = scalar(
        &state,
        "SELECT count(*) FROM tasks WHERE deleted_at IS NULL",
    )
    .await?;
    let lists: i64 = scalar(
        &state,
        "SELECT count(*) FROM lists WHERE deleted_at IS NULL",
    )
    .await?;
    let habits: i64 = scalar(
        &state,
        "SELECT count(*) FROM habits WHERE deleted_at IS NULL",
    )
    .await?;
    let habit_completions: i64 = scalar(
        &state,
        "SELECT count(*) FROM habit_completions WHERE deleted_at IS NULL",
    )
    .await?;
    let devices: i64 = scalar(
        &state,
        "SELECT count(*) FROM devices WHERE revoked_at IS NULL",
    )
    .await?;
    let active_sessions: i64 = scalar(
        &state,
        "SELECT count(*) FROM refresh_sessions WHERE revoked_at IS NULL AND expires_at > now()",
    )
    .await?;
    let audit_events: i64 = scalar(&state, "SELECT count(*) FROM audit_events").await?;
    let database_bytes: i64 = scalar(&state, "SELECT pg_database_size(current_database())").await?;

    Ok(Json(StatsResponse {
        version: env!("CARGO_PKG_VERSION"),
        users,
        active_users,
        disabled_users: users - active_users,
        workspaces: enabled_workspaces,
        personal_workspaces,
        shared_workspaces,
        memberships,
        pending_invitations,
        tasks,
        lists,
        habits,
        habit_completions,
        devices,
        active_sessions,
        audit_events,
        database_bytes,
    }))
}

async fn scalar(state: &AppState, sql: &str) -> Result<i64, ApiError> {
    Ok(sqlx::query_scalar::<_, i64>(sql)
        .fetch_one(&state.pool)
        .await?)
}

#[derive(Debug, Deserialize)]
pub struct SearchQuery {
    #[serde(default)]
    q: String,
}

#[derive(Debug, Serialize, sqlx::FromRow)]
pub struct UserRow {
    id: Uuid,
    email: Option<String>,
    display_name: String,
    status: String,
    #[serde(with = "time::serde::rfc3339")]
    created_at: OffsetDateTime,
    workspaces: i64,
    devices: i64,
    #[serde(default, with = "time::serde::rfc3339::option")]
    last_seen_at: Option<OffsetDateTime>,
    providers: String,
}

pub async fn users(
    State(state): State<AppState>,
    headers: HeaderMap,
    Query(query): Query<SearchQuery>,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let escaped = query
        .q
        .trim()
        .to_lowercase()
        .replace('\\', "\\\\")
        .replace('%', "\\%")
        .replace('_', "\\_");
    let term = if query.q.trim().is_empty() {
        String::new()
    } else {
        format!("%{escaped}%")
    };
    let rows = sqlx::query_as::<_, UserRow>(
        r#"
        SELECT u.id, u.email, u.display_name, u.status, u.created_at,
               (SELECT count(*) FROM workspace_members wm
                 WHERE wm.user_id = u.id AND wm.status = 'active' AND wm.deleted_at IS NULL)
                 AS workspaces,
               (SELECT count(*) FROM devices d
                 WHERE d.user_id = u.id AND d.revoked_at IS NULL) AS devices,
               (SELECT max(d.last_seen_at) FROM devices d WHERE d.user_id = u.id) AS last_seen_at,
               COALESCE((SELECT string_agg(DISTINCT ai.provider, ', ')
                           FROM auth_identities ai WHERE ai.user_id = u.id), '') AS providers
        FROM users u
        WHERE $1 = '' OR lower(COALESCE(u.email, '')) LIKE $1 ESCAPE '\'
              OR lower(u.display_name) LIKE $1 ESCAPE '\' OR u.id::text LIKE $1 ESCAPE '\'
        ORDER BY u.created_at DESC
        LIMIT 200
        "#,
    )
    .bind(if query.q.trim().is_empty() {
        String::new()
    } else {
        term
    })
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(json!({ "users": rows })))
}

#[derive(Debug, Deserialize)]
pub struct UserStatusRequest {
    status: String,
}

pub async fn set_user_status(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(user_id): Path<Uuid>,
    Json(req): Json<UserStatusRequest>,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let status = match req.status.as_str() {
        "active" | "disabled" => req.status,
        _ => return Err(ApiError::validation("status must be active or disabled")),
    };
    let mut tx = state.pool.begin().await?;
    let updated = sqlx::query("UPDATE users SET status = $2, updated_at = now() WHERE id = $1")
        .bind(user_id)
        .bind(&status)
        .execute(&mut *tx)
        .await?
        .rows_affected();
    if updated == 0 {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "user not found",
        ));
    }
    if status == "disabled" {
        sqlx::query(
            "UPDATE devices SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL",
        )
        .bind(user_id)
        .execute(&mut *tx)
        .await?;
        sqlx::query(
            "UPDATE refresh_sessions SET revoked_at = now() \
             WHERE user_id = $1 AND revoked_at IS NULL",
        )
        .bind(user_id)
        .execute(&mut *tx)
        .await?;
    }
    tx.commit().await?;
    audit::record(
        &state.pool,
        None,
        "admin.user_status",
        Some("user"),
        Some(user_id),
        json!({ "status": status }),
        Some(&headers),
    )
    .await;
    Ok(Json(json!({ "id": user_id, "status": status })))
}

#[derive(Debug, Serialize, sqlx::FromRow)]
pub struct WorkspaceRow {
    id: Uuid,
    kind: String,
    name: String,
    #[serde(with = "time::serde::rfc3339")]
    created_at: OffsetDateTime,
    owner_name: Option<String>,
    owner_email: Option<String>,
    members: i64,
    tasks: i64,
    lists: i64,
    habits: i64,
}

pub async fn workspaces(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let rows = sqlx::query_as::<_, WorkspaceRow>(
        r#"
        SELECT w.id, w.kind, w.name, w.created_at,
               u.display_name AS owner_name, u.email AS owner_email,
               (SELECT count(*) FROM workspace_members wm
                 WHERE wm.workspace_id = w.id AND wm.status = 'active'
                   AND wm.deleted_at IS NULL) AS members,
               (SELECT count(*) FROM tasks t
                 WHERE t.workspace_id = w.id AND t.deleted_at IS NULL) AS tasks,
               (SELECT count(*) FROM lists l
                 WHERE l.workspace_id = w.id AND l.deleted_at IS NULL) AS lists,
               (SELECT count(*) FROM habits h
                 WHERE h.workspace_id = w.id AND h.deleted_at IS NULL) AS habits
        FROM workspaces w
        LEFT JOIN users u ON u.id = w.owner_user_id
        WHERE w.deleted_at IS NULL
        ORDER BY w.created_at DESC
        LIMIT 200
        "#,
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(json!({ "workspaces": rows })))
}

#[derive(Debug, Serialize, sqlx::FromRow)]
pub struct InvitationRow {
    id: Uuid,
    workspace_name: String,
    invited_email: Option<String>,
    role: String,
    #[serde(with = "time::serde::rfc3339")]
    expires_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    created_at: OffsetDateTime,
    invited_by_name: Option<String>,
}

pub async fn invitations(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let rows = sqlx::query_as::<_, InvitationRow>(
        r#"
        SELECT i.id, w.name AS workspace_name, i.invited_email, i.role,
               i.expires_at, i.created_at, u.display_name AS invited_by_name
        FROM invitations i
        JOIN workspaces w ON w.id = i.workspace_id
        LEFT JOIN users u ON u.id = i.invited_by_user_id
        WHERE i.status = 'pending'
        ORDER BY i.created_at DESC
        LIMIT 200
        "#,
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(json!({ "invitations": rows })))
}

pub async fn revoke_invitation(
    State(state): State<AppState>,
    headers: HeaderMap,
    Path(invitation_id): Path<Uuid>,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let updated = sqlx::query(
        "UPDATE invitations SET status = 'revoked', updated_at = now() \
         WHERE id = $1 AND status = 'pending'",
    )
    .bind(invitation_id)
    .execute(&state.pool)
    .await?
    .rows_affected();
    if updated == 0 {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "pending invitation not found",
        ));
    }
    audit::record(
        &state.pool,
        None,
        "admin.invitation_revoked",
        Some("invitation"),
        Some(invitation_id),
        json!({}),
        Some(&headers),
    )
    .await;
    Ok(Json(json!({ "id": invitation_id, "status": "revoked" })))
}

#[derive(Debug, Serialize, sqlx::FromRow)]
pub struct AuditRow {
    id: Uuid,
    #[serde(with = "time::serde::rfc3339")]
    created_at: OffsetDateTime,
    actor_id: Option<Uuid>,
    actor_name: Option<String>,
    actor_email: Option<String>,
    action: String,
    target_type: Option<String>,
    target_id: Option<Uuid>,
    detail: Value,
    ip: Option<String>,
}

pub async fn audit(
    State(state): State<AppState>,
    headers: HeaderMap,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let rows = sqlx::query_as::<_, AuditRow>(
        r#"
        SELECT ae.id, ae.created_at, ae.actor_id,
               u.display_name AS actor_name, u.email AS actor_email,
               ae.action, ae.target_type, ae.target_id, ae.detail, ae.ip
        FROM audit_events ae
        LEFT JOIN users u ON u.id = ae.actor_id
        ORDER BY ae.created_at DESC
        LIMIT 150
        "#,
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(json!({ "events": rows })))
}

#[derive(Debug, Deserialize)]
pub struct PurgeRequest {
    user_id: Uuid,
    workspace_id: Uuid,
    entity: String,
}

/// Soft-deletes the target user's own items in a workspace, using the same
/// ownership filters as the profile purge. Other members are never touched.
pub async fn purge(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<PurgeRequest>,
) -> Result<Json<Value>, ApiError> {
    require_admin(&state, &headers)?;
    let user_exists: Option<i64> = sqlx::query_scalar("SELECT 1::bigint FROM users WHERE id = $1")
        .bind(req.user_id)
        .fetch_optional(&state.pool)
        .await?;
    let workspace_exists: Option<i64> =
        sqlx::query_scalar("SELECT 1::bigint FROM workspaces WHERE id = $1 AND deleted_at IS NULL")
            .bind(req.workspace_id)
            .fetch_optional(&state.pool)
            .await?;
    if user_exists.is_none() || workspace_exists.is_none() {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "user or workspace not found",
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
        .bind(req.workspace_id)
        .bind(req.user_id)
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
            .bind(req.workspace_id)
            .bind(req.user_id)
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
            .bind(req.workspace_id)
            .bind(req.user_id)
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
            .bind(req.workspace_id)
            .bind(req.user_id)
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
            .bind(req.workspace_id)
            .bind(req.user_id)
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
            .bind(req.workspace_id)
            .bind(req.user_id)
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

    audit::record(
        &state.pool,
        None,
        "admin.profile_purged",
        Some("user"),
        Some(req.user_id),
        json!({
            "workspace_id": req.workspace_id,
            "entity": req.entity,
            "deleted": deleted,
        }),
        Some(&headers),
    )
    .await;

    Ok(Json(json!({ "deleted": deleted })))
}
