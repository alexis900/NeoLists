use std::{collections::HashSet, convert::Infallible};

use axum::{
    extract::{Query, State},
    response::sse::{Event, KeepAlive, Sse},
    Json,
};
use neolist_domain::{SyncOpResult, SyncOperationInput, SyncPullResponse};
use neolist_sync::{process_push_batch, pull_deltas};
use serde::{Deserialize, Serialize};
use tokio_stream::{wrappers::BroadcastStream, Stream, StreamExt};
use uuid::Uuid;

use crate::{
    error::ApiError,
    extractors::AuthUser,
    state::{AppState, SyncEvent},
};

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
    /// Set by a client that has just discarded its local copy after a
    /// `full_resync_required`; it bypasses the compaction floor once.
    #[serde(default)]
    pub reset: bool,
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

    let workspace_ids: HashSet<Uuid> = req.operations.iter().map(|op| op.workspace_id).collect();
    let out = process_push_batch(&state.pool, auth.user_id, auth.device_id, req.operations).await?;
    for result in &out.results {
        state.metrics.record_push(result.status.as_str());
    }
    for workspace_id in workspace_ids {
        let _ = state.sync_events.send(SyncEvent { workspace_id });
    }
    Ok(Json(SyncPushResponse {
        results: out.results,
        latest_server_seq: out.latest_server_seq,
    }))
}

/// Server-sent events for clients that want near-instant sync while open.
pub async fn events(
    State(state): State<AppState>,
    auth: AuthUser,
) -> Sse<impl Stream<Item = Result<Event, Infallible>>> {
    let pool = state.pool.clone();
    let user_id = auth.user_id;
    let stream = BroadcastStream::new(state.sync_events.subscribe())
        .then(move |item| {
            let pool = pool.clone();
            async move {
                let event = match item {
                    Ok(event) => event,
                    // The slow client missed events; tell it to pull immediately.
                    Err(_) => return Some(Ok(Event::default().event("sync").data("lagged"))),
                };
                let is_member: Option<i64> = sqlx::query_scalar(
                    r#"
                SELECT 1::bigint FROM workspace_members
                WHERE workspace_id = $1 AND user_id = $2
                  AND status = 'active' AND deleted_at IS NULL
                "#,
                )
                .bind(event.workspace_id)
                .bind(user_id)
                .fetch_optional(&pool)
                .await
                .ok()
                .flatten();
                is_member.map(|_| {
                    Ok(Event::default()
                        .event("sync")
                        .data(event.workspace_id.to_string()))
                })
            }
        })
        .filter_map(|item| item);
    Sse::new(stream).keep_alive(KeepAlive::default())
}

pub async fn pull(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<SyncPullQuery>,
) -> Result<Json<SyncPullResponse>, ApiError> {
    if query.cursor < 0 {
        return Err(ApiError::validation("cursor must be non-negative"));
    }
    let resp = pull_deltas(
        &state.pool,
        auth.user_id,
        query.cursor,
        query.limit,
        query.reset,
    )
    .await?;
    Ok(Json(resp))
}
