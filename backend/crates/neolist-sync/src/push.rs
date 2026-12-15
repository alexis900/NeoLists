use neolist_domain::{SyncEntityType, SyncOpResult, SyncOperationInput};
use neolist_persistence::workspace_repo::get_active_membership;
use serde::Deserialize;
use serde_json::Value;
use sqlx::PgPool;
use uuid::Uuid;

mod habit;
mod habit_category;
mod habit_completion;
mod habit_reminder;
mod label;
mod list;
mod list_item;
mod results;
mod task;
mod workspace;

pub(crate) use label::LabelRow;
pub(crate) use list::ListRow;
pub(crate) use list_item::ListItemRow;
pub(crate) use task::TaskRow;

use habit::apply_habit_op;
pub(crate) use habit::HabitRow;
use habit_category::apply_habit_category_op;
pub(crate) use habit_category::CategoryRow;
use habit_completion::apply_habit_completion_op;
pub(crate) use habit_completion::CompletionRow;
use habit_reminder::apply_habit_reminder_op;
use label::apply_label_op;
use list::apply_list_op;
use list_item::apply_list_item_op;
use results::rejected;
use task::apply_task_op;
use workspace::apply_workspace_op;

/// Distinguishes an absent field (`None`) from an explicit JSON `null` (`Some(None)`).
fn deserialize_double_option<'de, D, T>(deserializer: D) -> Result<Option<Option<T>>, D::Error>
where
    D: serde::Deserializer<'de>,
    T: Deserialize<'de>,
{
    Ok(Some(Option::<T>::deserialize(deserializer)?))
}

fn deserialize_double_option_timestamp<'de, D>(
    deserializer: D,
) -> Result<Option<Option<time::OffsetDateTime>>, D::Error>
where
    D: serde::Deserializer<'de>,
{
    use serde::Deserialize;
    let value = Option::<String>::deserialize(deserializer)?;
    match value {
        None => Ok(Some(None)),
        Some(raw) => {
            time::OffsetDateTime::parse(&raw, &time::format_description::well_known::Rfc3339)
                .map(|timestamp| Some(Some(timestamp)))
                .map_err(serde::de::Error::custom)
        }
    }
}

#[derive(Debug, Clone)]
pub struct PushBatchResponse {
    pub results: Vec<SyncOpResult>,
    pub latest_server_seq: i64,
}

pub async fn process_push_batch(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
    operations: Vec<SyncOperationInput>,
) -> Result<PushBatchResponse, sqlx::Error> {
    let mut results = Vec::with_capacity(operations.len());
    let mut latest_server_seq: i64 = 0;

    for op in operations {
        let res = process_single_op(pool, user_id, device_id, op).await?;
        if let Some(seq) = res.server_seq {
            latest_server_seq = latest_server_seq.max(seq);
        }
        results.push(res);
    }

    if latest_server_seq == 0 {
        latest_server_seq = sqlx::query_scalar::<_, i64>(
            "SELECT COALESCE((SELECT last_value FROM sync_global_seq), 0)",
        )
        .fetch_one(pool)
        .await
        .unwrap_or(0);
    }

    Ok(PushBatchResponse {
        results,
        latest_server_seq,
    })
}

async fn process_single_op(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
    op: SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    // 1. Verify active workspace membership + write role before reading any
    // cached ledger result, so a removed member never gets a cached response.
    let membership = match get_active_membership(pool, op.workspace_id, user_id).await {
        Ok(m) => m,
        Err(e) => {
            tracing::warn!(%e, "membership check failed while pushing an operation");
            return Ok(rejected(
                op.operation_id,
                "INTERNAL_ERROR",
                "could not verify workspace membership",
            ));
        }
    };

    let Some((_, role)) = membership else {
        return Ok(rejected(
            op.operation_id,
            "WORKSPACE_ACCESS_REVOKED",
            "you are not an active member of this workspace",
        ));
    };
    if !role.can_write_items() {
        return Ok(rejected(
            op.operation_id,
            "INSUFFICIENT_ROLE",
            "your role in this workspace is read-only",
        ));
    }

    // 2. Check idempotency ledger, scoped to the caller as well.
    if let Some(cached) = sqlx::query_scalar::<_, Value>(
        r#"
        SELECT response_json
        FROM sync_operation_ledger
        WHERE workspace_id = $1 AND operation_id = $2 AND user_id = $3
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .bind(user_id)
    .fetch_optional(pool)
    .await?
    {
        if let Ok(parsed) = serde_json::from_value::<SyncOpResult>(cached) {
            return Ok(parsed);
        }
    }

    // 3. Apply operation atomically with ledger entry
    let mut tx = pool.begin().await?;
    // Serialize concurrent retries of the same operation id before re-checking
    // the ledger, otherwise both could apply the mutation.
    sqlx::query("SELECT pg_advisory_xact_lock(hashtextextended($1, 0))")
        .bind(format!("sync:{}:{}", op.workspace_id, op.operation_id))
        .execute(&mut *tx)
        .await?;

    // Re-check ledger inside tx to avoid race on concurrent identical retries
    if let Some(cached) = sqlx::query_scalar::<_, Value>(
        r#"
        SELECT response_json
        FROM sync_operation_ledger
        WHERE workspace_id = $1 AND operation_id = $2 AND user_id = $3
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .bind(user_id)
    .fetch_optional(&mut *tx)
    .await?
    {
        if let Ok(parsed) = serde_json::from_value::<SyncOpResult>(cached) {
            tx.commit().await?;
            return Ok(parsed);
        }
    }

    let result = match op.entity_type {
        SyncEntityType::Task => apply_task_op(&mut tx, user_id, &op).await?,
        SyncEntityType::Label => apply_label_op(&mut tx, user_id, &op).await?,
        SyncEntityType::List => apply_list_op(&mut tx, user_id, &op).await?,
        SyncEntityType::ListItem => apply_list_item_op(&mut tx, user_id, &op).await?,
        SyncEntityType::Workspace => apply_workspace_op(&mut tx, user_id, role, &op).await?,
        SyncEntityType::Habit => apply_habit_op(&mut tx, user_id, &op).await?,
        SyncEntityType::HabitCategory => apply_habit_category_op(&mut tx, user_id, &op).await?,
        SyncEntityType::HabitCompletion => apply_habit_completion_op(&mut tx, user_id, &op).await?,
        SyncEntityType::HabitReminder => apply_habit_reminder_op(&mut tx, user_id, &op).await?,
    };

    let response_json = serde_json::to_value(&result).unwrap_or(Value::Null);
    sqlx::query(
        r#"
        INSERT INTO sync_operation_ledger (
            workspace_id, operation_id, user_id, device_id, entity_type, entity_id,
            op_type, result_status, resulting_version, resulting_server_seq, response_json
        )
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
        ON CONFLICT (workspace_id, operation_id) DO NOTHING
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .bind(user_id)
    .bind(device_id)
    .bind(op.entity_type.as_str())
    .bind(op.entity_id)
    .bind(op.op_type.as_str())
    .bind(result.status.as_str())
    .bind(result.entity_version)
    .bind(result.server_seq)
    .bind(response_json)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;
    Ok(result)
}
