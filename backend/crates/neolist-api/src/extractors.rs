use axum::{
    extract::FromRequestParts,
    http::{header::AUTHORIZATION, request::Parts},
};
use uuid::Uuid;

use crate::{error::ApiError, state::AppState};

#[derive(Debug, Clone, Copy)]
pub struct AuthUser {
    pub user_id: Uuid,
    pub device_id: Uuid,
    pub expires_at: time::OffsetDateTime,
}

impl FromRequestParts<AppState> for AuthUser {
    type Rejection = ApiError;

    async fn from_request_parts(
        parts: &mut Parts,
        state: &AppState,
    ) -> Result<Self, Self::Rejection> {
        let header = parts
            .headers
            .get(AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .ok_or_else(|| {
                ApiError::unauthorized("MISSING_TOKEN", "missing authorization header")
            })?;

        let token = header
            .strip_prefix("Bearer ")
            .ok_or_else(|| ApiError::unauthorized("INVALID_TOKEN", "expected Bearer token"))?;

        let claims = state.jwt.verify_access_token(token)?;
        // JWTs are short-lived but revocable: disabling the account or
        // revoking the device takes effect on the next request.
        let active = sqlx::query_scalar::<_, i64>(
            r#"
            SELECT 1::bigint
            FROM users u
            JOIN devices d ON d.user_id = u.id
            WHERE u.id = $1
              AND d.id = $2
              AND u.status = 'active'
              AND d.revoked_at IS NULL
            "#,
        )
        .bind(claims.sub)
        .bind(claims.did)
        .fetch_optional(&state.pool)
        .await?;
        if active.is_none() {
            return Err(ApiError::unauthorized(
                "SESSION_REVOKED",
                "account or device is no longer active",
            ));
        }
        Ok(Self {
            user_id: claims.sub,
            device_id: claims.did,
            expires_at: time::OffsetDateTime::from_unix_timestamp(claims.exp)
                .unwrap_or_else(|_| time::OffsetDateTime::now_utc()),
        })
    }
}
