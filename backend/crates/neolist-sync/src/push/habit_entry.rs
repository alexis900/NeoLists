use chrono::{Duration as ChronoDuration, NaiveDate, Utc};
use neolist_domain::{SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use sqlx::{Postgres, Transaction};
use uuid::Uuid;

use super::results::{applied, rejected};

/// How far back a client may backfill progress.
const MAX_BACKFILL_DAYS: i64 = 31;

#[derive(Debug, Deserialize)]
struct HabitEntryPayload {
    task_id: Option<Uuid>,
    entry_date: Option<NaiveDate>,
    amount: Option<i32>,
}

/// Applies an append-only habit entry. Entries never update: undoing is a
/// delete, so concurrent progress from several devices adds up.
pub(super) async fn apply_habit_entry_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: HabitEntryPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(payload) => payload,
        Err(error) => {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                error.to_string(),
            ))
        }
    };

    match op.op_type {
        SyncOpType::Create => {
            let Some(task_id) = payload.task_id else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "task_id is required for a habit entry",
                ));
            };
            let Some(entry_date) = payload.entry_date else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "entry_date is required for a habit entry",
                ));
            };
            let amount = payload.amount.unwrap_or(0);
            if !(1..=100_000).contains(&amount) {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "amount must be between 1 and 100000",
                ));
            }

            // The client sends its local date, which can be a day ahead of UTC.
            let today = Utc::now().date_naive();
            if entry_date > today + ChronoDuration::days(1)
                || entry_date < today - ChronoDuration::days(MAX_BACKFILL_DAYS)
            {
                return Ok(rejected(
                    op.operation_id,
                    "ENTRY_DATE_OUT_OF_RANGE",
                    "entry_date must be within the last month",
                ));
            }

            let habit = sqlx::query_scalar::<_, i64>(
                r#"
                SELECT 1::bigint FROM tasks
                WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL AND is_habit
                "#,
            )
            .bind(task_id)
            .bind(op.workspace_id)
            .fetch_optional(&mut **tx)
            .await?;
            if habit.is_none() {
                return Ok(rejected(
                    op.operation_id,
                    "HABIT_NOT_FOUND",
                    "that task is not a habit in this workspace",
                ));
            }

            // One live entry per day: correcting it is an update.
            let already_recorded = sqlx::query_scalar::<_, i64>(
                r#"
                SELECT 1::bigint FROM habit_entries
                WHERE task_id = $1 AND entry_date = $2 AND deleted_at IS NULL
                "#,
            )
            .bind(task_id)
            .bind(entry_date)
            .fetch_optional(&mut **tx)
            .await?
            .is_some();
            if already_recorded {
                return Ok(rejected(
                    op.operation_id,
                    "ALREADY_RECORDED",
                    "that habit already has an entry for the day; update it instead",
                ));
            }

            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO habit_entries (
                    id, workspace_id, task_id, entry_date, amount, created_by_user_id
                )
                VALUES ($1, $2, $3, $4, $5, $6)
                ON CONFLICT (id) DO NOTHING
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(task_id)
            .bind(entry_date)
            .bind(amount)
            .bind(user_id)
            .fetch_optional(&mut **tx)
            .await?;

            match inserted {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                // The entry already exists: report it as applied without a new
                // sequence so a retried create stays idempotent.
                None => {
                    let existing = sqlx::query_scalar::<_, i64>(
                        "SELECT server_seq FROM habit_entries WHERE id = $1",
                    )
                    .bind(op.entity_id)
                    .fetch_optional(&mut **tx)
                    .await?;
                    Ok(applied(op.operation_id, 1, existing.unwrap_or(0)))
                }
            }
        }
        SyncOpType::Delete => {
            let updated = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_entries
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .fetch_optional(&mut **tx)
            .await?;

            match updated {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "habit entry not found",
                )),
            }
        }
        SyncOpType::Update => {
            let Some(amount) = payload.amount else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "amount is required to update a habit entry",
                ));
            };
            if !(1..=100_000).contains(&amount) {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "amount must be between 1 and 100000",
                ));
            }
            let updated = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_entries
                SET amount = $2,
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $3 AND deleted_at IS NULL
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(amount)
            .bind(op.workspace_id)
            .fetch_optional(&mut **tx)
            .await?;

            match updated {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "habit entry not found",
                )),
            }
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OP",
            "habit entries are not restored",
        )),
    }
}
