use axum::{
    extract::{Query, State},
    Json,
};
use neolist_domain::{SyncOpResult, SyncOperationInput, SyncPullResponse};
use neolist_sync::{process_push_batch, pull_deltas};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{error::ApiError, extractors::AuthUser, state::AppState};

#[derive(Debug, Deserialize)]
pub struct SyncPushRequest {
    pub device_id: Uuid,
    pub operations: Vec<SyncOperationInput>,
}

#[derive(Debug, Serialize)]
pub struct SyncPushResponse {
    pub results: Vec<SyncOpResult>,
    pub latest_server_seq: i64,
}

#[derive(Debug, Deserialize)]
pub struct SyncPullQuery {
    #[serde(default)]
    pub cursor: i64,
    #[serde(default = "default_pull_limit")]
    pub limit: i64,
}

fn default_pull_limit() -> i64 {
    200
}

pub async fn push(
    State(state): State<AppState>,
    auth: AuthUser,
    Json(req): Json<SyncPushRequest>,
) -> Result<Json<SyncPushResponse>, ApiError> {
    if req.device_id != auth.device_id {
        return Err(ApiError::forbidden(
            "DEVICE_MISMATCH",
            "device_id does not match authenticated token",
        ));
    }

    if req.operations.len() > state.config.max_sync_batch_size {
        return Err(ApiError::validation(format!(
            "batch exceeds maximum size of {} operations",
            state.config.max_sync_batch_size
        )));
    }

    let out = process_push_batch(&state.pool, auth.user_id, auth.device_id, req.operations).await?;
    Ok(Json(SyncPushResponse {
        results: out.results,
        latest_server_seq: out.latest_server_seq,
    }))
}

pub async fn pull(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<SyncPullQuery>,
) -> Result<Json<SyncPullResponse>, ApiError> {
    if query.cursor < 0 {
        return Err(ApiError::validation("cursor must be non-negative"));
    }
    let resp = pull_deltas(&state.pool, auth.user_id, query.cursor, query.limit).await?;
    Ok(Json(resp))
}
