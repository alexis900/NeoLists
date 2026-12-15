use axum::{
    extract::{Path, State},
    http::{HeaderMap, StatusCode},
    response::Response,
    Json,
};
use neolist_auth::{generate_opaque_token, sha256_hex};
use neolist_domain::{normalize_email, validate_display_name, UserProfile};
use neolist_persistence::auth_repo::{
    create_login_session, find_local_login_by_email, list_identity_providers, list_user_devices,
    login_oidc_user, register_local_user, revoke_device, rotate_refresh_session, DeviceInfo,
    NewDeviceInput,
};
use serde::{Deserialize, Serialize};
use std::sync::OnceLock;
use uuid::Uuid;

use crate::{
    audit,
    avatars::proxy_avatar,
    error::ApiError,
    extractors::AuthUser,
    state::{AppState, RegistrationMode},
};
use neolist_persistence::PersistenceError;

#[derive(Debug, Deserialize)]
pub struct DevicePayload {
    pub id: Uuid,
    pub name: String,
    pub platform: String,
    #[serde(default = "default_app_version")]
    pub app_version: String,
}

fn default_app_version() -> String {
    "0.1.0".to_string()
}

impl DevicePayload {
    fn validate(self) -> Result<NewDeviceInput, ApiError> {
        let name = self.name.trim().to_string();
        if name.is_empty() || name.chars().count() > 100 || name.chars().any(char::is_control) {
            return Err(ApiError::validation(
                "device name must be between 1 and 100 printable characters",
            ));
        }
        let platform = match self.platform.as_str() {
            "android" | "web" | "cli" => self.platform,
            _ => return Err(ApiError::validation("invalid device platform")),
        };
        let app_version = self.app_version.trim().to_string();
        if app_version.is_empty()
            || app_version.chars().count() > 40
            || app_version.chars().any(char::is_control)
        {
            return Err(ApiError::validation(
                "app_version must be between 1 and 40 printable characters",
            ));
        }
        Ok(NewDeviceInput {
            id: self.id,
            name,
            platform,
            app_version,
        })
    }
}

static DUMMY_PASSWORD_HASH: OnceLock<Option<String>> = OnceLock::new();

#[derive(Debug, Deserialize)]
pub struct RegisterRequest {
    pub email: String,
    pub password: String,
    pub display_name: String,
    pub device: DevicePayload,
}

#[derive(Debug, Deserialize)]
pub struct LoginRequest {
    pub email: String,
    pub password: String,
    pub device: DevicePayload,
}

#[derive(Debug, Deserialize)]
pub struct RefreshRequest {
    pub refresh_token: String,
    pub device_id: Uuid,
}

#[derive(Debug, Deserialize)]
pub struct LogoutRequest {
    pub device_id: Uuid,
}

#[derive(Debug, Serialize)]
pub struct TokenBundle {
    pub access_token: String,
    pub expires_in: i64,
    pub refresh_token: String,
}

#[derive(Debug, Serialize)]
pub struct AuthResponse {
    pub user: UserProfile,
    pub tokens: TokenBundle,
}

#[derive(Debug, Serialize)]
pub struct DevicesResponse {
    pub devices: Vec<DeviceInfo>,
}

#[derive(Debug, Serialize)]
pub struct AuthMethodsResponse {
    pub providers: Vec<String>,
}

pub async fn auth_methods(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<AuthMethodsResponse>, ApiError> {
    let providers = list_identity_providers(&state.pool, auth.user_id).await?;
    Ok(Json(AuthMethodsResponse { providers }))
}

/// Proxies the NeoID profile image of the authenticated user.
///
/// The phone may not resolve the public issuer or trust its CA, so the app
/// fetches the bytes from its own HTTP API instead of the NeoID URL directly.
pub async fn avatar_image(
    State(state): State<AppState>,
    auth: AuthUser,
    headers: HeaderMap,
) -> Result<Response, ApiError> {
    let url: Option<String> = sqlx::query_scalar("SELECT avatar_url FROM users WHERE id = $1")
        .bind(auth.user_id)
        .fetch_one(&state.pool)
        .await?;
    proxy_avatar(&state, auth.user_id, url, &headers).await
}

#[derive(Debug, Serialize)]
pub struct NeoIdConfigResponse {
    pub enabled: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub issuer: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub client_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub redirect_uri: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub scopes: Option<String>,
}

#[derive(Debug, Deserialize)]
pub struct NeoIdExchangeRequest {
    pub code: String,
    pub code_verifier: String,
    pub nonce: String,
    pub device: DevicePayload,
}

pub async fn neoid_config(State(state): State<AppState>) -> Json<NeoIdConfigResponse> {
    let client = if state.config.auth_mode.neoid_enabled() {
        state.neoid.as_ref()
    } else {
        None
    };
    if let Some(client) = client {
        let config = client.config();
        Json(NeoIdConfigResponse {
            enabled: true,
            issuer: Some(config.issuer.clone()),
            client_id: Some(config.client_id.clone()),
            redirect_uri: Some(config.redirect_uri.clone()),
            scopes: Some(config.scopes.clone()),
        })
    } else {
        Json(NeoIdConfigResponse {
            enabled: false,
            issuer: None,
            client_id: None,
            redirect_uri: None,
            scopes: None,
        })
    }
}

pub async fn neoid_exchange(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<NeoIdExchangeRequest>,
) -> Result<Json<AuthResponse>, ApiError> {
    if !state.config.auth_mode.neoid_enabled() {
        return Err(ApiError::new(
            StatusCode::FORBIDDEN,
            "NEODID_DISABLED",
            "this server only accepts local password sign-in",
        ));
    }
    let Some(neoid) = state.neoid.as_ref() else {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NEODID_DISABLED",
            "NeoID authentication is not configured on this server",
        ));
    };

    if req.code.is_empty()
        || req.code.len() > 2048
        || req.code_verifier.is_empty()
        || req.code_verifier.len() > 512
        || req.nonce.is_empty()
        || req.nonce.len() > 512
    {
        return Err(ApiError::validation("invalid NeoID authorization payload"));
    }

    let device = req.device.validate()?;

    let identity = neoid
        .exchange_code(&req.code, &req.code_verifier, &req.nonce)
        .await
        .map_err(|error| {
            tracing::warn!("NeoID authentication failed: {error}");
            ApiError::unauthorized("NEODID_AUTH_FAILED", "NeoID authentication failed")
        })?;

    let email = identity
        .email
        .as_deref()
        .filter(|_| identity.email_verified)
        .and_then(|value| normalize_email(value).ok());
    let subject = format!("{}|{}", neoid.config().issuer, identity.subject);

    if state.config.registration_mode == RegistrationMode::InviteOnly {
        let subject = format!("{}|{}", neoid.config().issuer, identity.subject);
        let existing = sqlx::query_scalar::<_, i64>(
            r#"
            SELECT 1::bigint
            FROM auth_identities
            WHERE provider = 'oidc_neoid' AND provider_subject = $1
            UNION ALL
            SELECT 1::bigint FROM users
            WHERE lower(email) = lower($2) AND status = 'active'
            LIMIT 1
            "#,
        )
        .bind(&subject)
        .bind(email.as_deref())
        .fetch_optional(&state.pool)
        .await?;
        if existing.is_none() {
            return Err(ApiError::forbidden(
                "REGISTRATION_DISABLED",
                "public registration is disabled on this server",
            ));
        }
    }

    let refresh_token = generate_opaque_token("nlt_rt_");
    let refresh_hash = sha256_hex(&refresh_token);

    let session = login_oidc_user(
        &state.pool,
        "oidc_neoid",
        &subject,
        email.as_deref(),
        identity.email_verified,
        identity.display_name.as_deref(),
        identity.picture.as_deref(),
        &device,
        &refresh_hash,
        state.config.refresh_token_ttl_days,
    )
    .await?;

    sqlx::query(
        "INSERT INTO neoid_logout_tokens (user_id, device_id, id_token)
         VALUES ($1, $2, $3)
         ON CONFLICT (user_id, device_id) DO UPDATE
            SET id_token = EXCLUDED.id_token, created_at = now()",
    )
    .bind(session.user.id)
    .bind(session.device_id)
    .bind(&identity.id_token)
    .execute(&state.pool)
    .await?;

    let access_token = state
        .jwt
        .issue_access_token(session.user.id, session.device_id)?;

    audit::record(
        &state.pool,
        Some(session.user.id),
        "auth.neoid_login",
        Some("user"),
        Some(session.user.id),
        serde_json::json!({ "provider": "oidc_neoid" }),
        Some(&headers),
    )
    .await;

    Ok(Json(AuthResponse {
        user: session.user,
        tokens: TokenBundle {
            access_token,
            expires_in: state.jwt.ttl_seconds(),
            refresh_token,
        },
    }))
}

pub async fn register(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<RegisterRequest>,
) -> Result<(StatusCode, Json<AuthResponse>), ApiError> {
    if !state.config.auth_mode.local_password_enabled() {
        return Err(ApiError::forbidden(
            "LOCAL_AUTH_DISABLED",
            "this server only accepts NeoID sign-in",
        ));
    }
    if state.config.registration_mode == RegistrationMode::InviteOnly {
        return Err(ApiError::forbidden(
            "REGISTRATION_DISABLED",
            "public registration is disabled on this server",
        ));
    }

    let email = normalize_email(&req.email)?;
    let display_name = validate_display_name(&req.display_name)?;
    let device = req.device.validate()?;
    neolist_auth::validate_password_against_identity(&req.password, &email, &display_name)?;
    let password_hash = state.password_provider.hash_password(&req.password)?;

    let refresh_token = generate_opaque_token("nlt_rt_");
    let refresh_hash = sha256_hex(&refresh_token);

    let session = register_local_user(
        &state.pool,
        &email,
        &display_name,
        &password_hash,
        &device,
        &refresh_hash,
        state.config.refresh_token_ttl_days,
    )
    .await?;

    let access_token = state
        .jwt
        .issue_access_token(session.user.id, session.device_id)?;

    audit::record(
        &state.pool,
        Some(session.user.id),
        "auth.register",
        Some("user"),
        Some(session.user.id),
        serde_json::json!({ "email": session.user.email }),
        Some(&headers),
    )
    .await;

    Ok((
        StatusCode::CREATED,
        Json(AuthResponse {
            user: session.user,
            tokens: TokenBundle {
                access_token,
                expires_in: state.jwt.ttl_seconds(),
                refresh_token,
            },
        }),
    ))
}

pub async fn login(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<LoginRequest>,
) -> Result<Json<AuthResponse>, ApiError> {
    if !state.config.auth_mode.local_password_enabled() {
        return Err(ApiError::forbidden(
            "LOCAL_AUTH_DISABLED",
            "this server only accepts NeoID sign-in",
        ));
    }
    let email = normalize_email(&req.email)?;
    let device = req.device.validate()?;

    let Some(record) = find_local_login_by_email(&state.pool, &email).await? else {
        // Burn a comparable Argon2 verification so the response time does not
        // reveal whether the email exists.
        let dummy = DUMMY_PASSWORD_HASH.get_or_init(|| {
            neolist_auth::LocalPasswordProvider
                .hash_password("neolist-dummy-password-12")
                .ok()
        });
        if let Some(hash) = dummy.as_deref() {
            let _ = state.password_provider.verify_password(&req.password, hash);
        }
        return Err(ApiError::unauthorized(
            "INVALID_CREDENTIALS",
            "invalid email or password",
        ));
    };

    state
        .password_provider
        .verify_password(&req.password, &record.password_hash)?;

    let refresh_token = generate_opaque_token("nlt_rt_");
    let refresh_hash = sha256_hex(&refresh_token);

    create_login_session(
        &state.pool,
        record.user.id,
        &device,
        &refresh_hash,
        state.config.refresh_token_ttl_days,
    )
    .await?;

    let access_token = state.jwt.issue_access_token(record.user.id, device.id)?;

    audit::record(
        &state.pool,
        Some(record.user.id),
        "auth.login",
        Some("user"),
        Some(record.user.id),
        serde_json::json!({}),
        Some(&headers),
    )
    .await;

    Ok(Json(AuthResponse {
        user: record.user,
        tokens: TokenBundle {
            access_token,
            expires_in: state.jwt.ttl_seconds(),
            refresh_token,
        },
    }))
}

pub async fn refresh(
    State(state): State<AppState>,
    headers: HeaderMap,
    Json(req): Json<RefreshRequest>,
) -> Result<Json<TokenBundle>, ApiError> {
    let presented_hash = sha256_hex(&req.refresh_token);
    let new_refresh = generate_opaque_token("nlt_rt_");
    let new_hash = sha256_hex(&new_refresh);

    let outcome = match rotate_refresh_session(
        &state.pool,
        &presented_hash,
        req.device_id,
        &new_hash,
        state.config.refresh_token_ttl_days,
    )
    .await
    {
        Ok(outcome) => outcome,
        Err(error) => {
            if matches!(error, PersistenceError::TokenReuseDetected) {
                audit::record_simple(
                    &state.pool,
                    None,
                    "auth.refresh_reuse",
                    None,
                    None,
                    Some(&headers),
                )
                .await;
            }
            return Err(error.into());
        }
    };

    let access_token = state
        .jwt
        .issue_access_token(outcome.user_id, outcome.device_id)?;

    Ok(Json(TokenBundle {
        access_token,
        expires_in: state.jwt.ttl_seconds(),
        refresh_token: new_refresh,
    }))
}

pub async fn logout(
    State(state): State<AppState>,
    auth: AuthUser,
    headers: HeaderMap,
    Json(req): Json<LogoutRequest>,
) -> Result<StatusCode, ApiError> {
    if let Some(neoid) = state.neoid.as_ref() {
        let id_token: Option<String> = sqlx::query_scalar(
            "SELECT id_token FROM neoid_logout_tokens
              WHERE user_id = $1 AND device_id = $2",
        )
        .bind(auth.user_id)
        .bind(req.device_id)
        .fetch_optional(&state.pool)
        .await?;
        if let Some(id_token) = id_token {
            if let Err(error) = neoid.logout(&id_token).await {
                tracing::warn!("cannot close the NeoID session: {error}");
            }
        }
    }
    sqlx::query("DELETE FROM neoid_logout_tokens WHERE user_id = $1 AND device_id = $2")
        .bind(auth.user_id)
        .bind(req.device_id)
        .execute(&state.pool)
        .await?;
    revoke_device(&state.pool, auth.user_id, req.device_id).await?;
    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "auth.logout",
        Some("device"),
        Some(req.device_id),
        Some(&headers),
    )
    .await;
    Ok(StatusCode::NO_CONTENT)
}

pub async fn list_devices(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<DevicesResponse>, ApiError> {
    let devices = list_user_devices(&state.pool, auth.user_id).await?;
    Ok(Json(DevicesResponse { devices }))
}

pub async fn delete_device(
    State(state): State<AppState>,
    auth: AuthUser,
    Path(device_id): Path<Uuid>,
    headers: HeaderMap,
) -> Result<StatusCode, ApiError> {
    let revoked = revoke_device(&state.pool, auth.user_id, device_id).await?;
    if !revoked {
        return Err(ApiError::new(
            StatusCode::NOT_FOUND,
            "NOT_FOUND",
            "device not found",
        ));
    }
    audit::record_simple(
        &state.pool,
        Some(auth.user_id),
        "device.revoked",
        Some("device"),
        Some(device_id),
        Some(&headers),
    )
    .await;
    Ok(StatusCode::NO_CONTENT)
}
