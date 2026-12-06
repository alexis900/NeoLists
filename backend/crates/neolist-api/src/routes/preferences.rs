use axum::{extract::State, Json};
use serde::{Deserialize, Serialize};

use crate::error::ApiError;
use crate::extractors::AuthUser;
use crate::state::AppState;

#[derive(Debug, Serialize)]
pub struct PreferencesResponse {
    pub theme: String,
}

#[derive(Debug, Deserialize)]
pub struct UpdatePreferencesRequest {
    pub theme: String,
}

fn validate_theme(theme: &str) -> Result<&str, ApiError> {
    match theme {
        "system" | "light" | "dark" => Ok(theme),
        _ => Err(ApiError::validation("theme must be system, light or dark")),
    }
}

pub async fn get_preferences(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Result<Json<PreferencesResponse>, ApiError> {
    let theme: Option<String> =
        sqlx::query_scalar("SELECT theme FROM user_preferences WHERE user_id = $1")
            .bind(auth.user_id)
            .fetch_optional(&state.pool)
            .await?;
    Ok(Json(PreferencesResponse {
        theme: theme.unwrap_or_else(|| "system".to_owned()),
    }))
}

pub async fn update_preferences(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(request): Json<UpdatePreferencesRequest>,
) -> Result<Json<PreferencesResponse>, ApiError> {
    let theme = validate_theme(request.theme.trim())?;
    sqlx::query(
        "INSERT INTO user_preferences (user_id, theme)
         VALUES ($1, $2)
         ON CONFLICT (user_id) DO UPDATE
            SET theme = EXCLUDED.theme, updated_at = now()",
    )
    .bind(auth.user_id)
    .bind(theme)
    .execute(&state.pool)
    .await?;
    Ok(Json(PreferencesResponse {
        theme: theme.to_owned(),
    }))
}
