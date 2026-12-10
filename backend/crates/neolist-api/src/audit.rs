//! Audit trail for sensitive actions.
//!
//! Writes are best effort: an audit failure must never break a sign-in or a
//! membership change, so it is logged and swallowed.

use axum::http::HeaderMap;
use serde_json::{json, Value};
use sqlx::PgPool;
use uuid::Uuid;

/// Records one event. `actor` is the authenticated user, when there is one.
pub async fn record(
    pool: &PgPool,
    actor: Option<Uuid>,
    action: &'static str,
    target_type: Option<&str>,
    target_id: Option<Uuid>,
    detail: Value,
    headers: Option<&HeaderMap>,
) {
    let ip = headers.and_then(crate::rate_limit::forwarded_ip);
    let result = sqlx::query(
        r#"
        INSERT INTO audit_events (id, actor_id, action, target_type, target_id, detail, ip)
        VALUES ($1, $2, $3, $4, $5, $6, $7)
        "#,
    )
    .bind(Uuid::now_v7())
    .bind(actor)
    .bind(action)
    .bind(target_type)
    .bind(target_id)
    .bind(detail)
    .bind(ip)
    .execute(pool)
    .await;

    if let Err(error) = result {
        tracing::warn!(%error, %action, "cannot write audit event");
    }
}

/// Shorthand for events without extra detail.
pub async fn record_simple(
    pool: &PgPool,
    actor: Option<Uuid>,
    action: &'static str,
    target_type: Option<&str>,
    target_id: Option<Uuid>,
    headers: Option<&HeaderMap>,
) {
    record(
        pool,
        actor,
        action,
        target_type,
        target_id,
        json!({}),
        headers,
    )
    .await;
}
