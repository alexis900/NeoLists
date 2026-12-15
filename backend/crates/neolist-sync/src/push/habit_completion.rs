use neolist_domain::{HabitCompletion, SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use sqlx::{Postgres, Transaction};
use time::{Date, Duration, OffsetDateTime};
use uuid::Uuid;

use super::results::{applied, rejected};

/// How far back a client may backfill progress.
const MAX_BACKFILL_DAYS: i64 = 31;
const MAX_NOTE: usize = 280;

#[derive(Debug, Deserialize)]
struct CompletionPayload {
    habit_id: Option<Uuid>,
    completed_on: Option<Date>,
    timezone: Option<String>,
    amount: Option<i32>,
    note: Option<String>,
}

fn validate_completed_on(completed_on: Date, today: Date) -> Result<(), &'static str> {
    // The client sends its local date, which can be a day ahead of UTC.
    if completed_on > today + Duration::days(1)
        || completed_on < today - Duration::days(MAX_BACKFILL_DAYS)
    {
        return Err("completed_on must be within the last month");
    }
    Ok(())
}

fn validate_note(note: Option<&str>) -> Result<(), &'static str> {
    if let Some(note) = note {
        if note.chars().count() > MAX_NOTE {
            return Err("note is too long");
        }
    }
    Ok(())
}

/// Progress events are append-only; each one keeps its author, and only that
/// author can correct or delete it.
pub(super) async fn apply_habit_completion_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: CompletionPayload = match serde_json::from_value(op.payload.clone()) {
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
            let Some(habit_id) = payload.habit_id else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "habit_id is required",
                ));
            };
            let Some(completed_on) = payload.completed_on else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "completed_on is required",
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
            if let Err(message) = validate_note(payload.note.as_deref()) {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            let timezone = payload.timezone.as_deref().unwrap_or("UTC");
            if timezone.is_empty() || timezone.len() > 64 {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "timezone is invalid",
                ));
            }

            let today = OffsetDateTime::now_utc().date();
            if let Err(message) = validate_completed_on(completed_on, today) {
                return Ok(rejected(
                    op.operation_id,
                    "ENTRY_DATE_OUT_OF_RANGE",
                    message,
                ));
            }

            let habit = sqlx::query_scalar::<_, i64>(
                r#"
                SELECT 1::bigint FROM habits
                WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL
                  AND (visibility = 'shared' OR owner_user_id = $3)
                "#,
            )
            .bind(habit_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .fetch_optional(&mut **tx)
            .await?;
            if habit.is_none() {
                return Ok(rejected(
                    op.operation_id,
                    "HABIT_NOT_FOUND",
                    "that habit does not exist in this workspace",
                ));
            }

            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO habit_completions (
                    id, habit_id, workspace_id, user_id, completed_on, timezone, amount, note
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
                ON CONFLICT (id) DO NOTHING
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(habit_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(completed_on)
            .bind(timezone)
            .bind(amount)
            .bind(payload.note.as_deref())
            .fetch_optional(&mut **tx)
            .await?;

            match inserted {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "ALREADY_EXISTS",
                    "that completion already exists",
                )),
            }
        }
        SyncOpType::Update => {
            let Some(current) = fetch_completion(tx, op.workspace_id, op.entity_id).await? else {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "completion not found",
                ));
            };
            if current.deleted_at.is_some() {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "completion is deleted",
                ));
            }
            if current.user_id != user_id {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the author can correct a completion",
                ));
            }
            if let Some(amount) = payload.amount {
                if !(1..=100_000).contains(&amount) {
                    return Ok(rejected(
                        op.operation_id,
                        "VALIDATION_ERROR",
                        "amount must be between 1 and 100000",
                    ));
                }
            }
            if let Err(message) = validate_note(payload.note.as_deref()) {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            if let Some(completed_on) = payload.completed_on {
                if let Err(message) =
                    validate_completed_on(completed_on, OffsetDateTime::now_utc().date())
                {
                    return Ok(rejected(
                        op.operation_id,
                        "ENTRY_DATE_OUT_OF_RANGE",
                        message,
                    ));
                }
            }
            let updated = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_completions
                SET amount = COALESCE($2, amount),
                    note = COALESCE($3, note),
                    completed_on = COALESCE($4, completed_on),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $5 AND user_id = $6 AND deleted_at IS NULL
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(payload.amount)
            .bind(payload.note.as_deref())
            .bind(payload.completed_on)
            .bind(op.workspace_id)
            .bind(user_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, updated.0, updated.1))
        }
        SyncOpType::Delete => {
            let Some(current) = fetch_completion(tx, op.workspace_id, op.entity_id).await? else {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "completion not found",
                ));
            };
            if current.user_id != user_id {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the author can delete a completion",
                ));
            }
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_completions
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $2 AND user_id = $3
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OP",
            "completions are not restored",
        )),
    }
}

async fn fetch_completion(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<HabitCompletion>, sqlx::Error> {
    let row = sqlx::query_as::<_, CompletionRow>(
        r#"
        SELECT id, habit_id, workspace_id, user_id, completed_on, timezone, amount, note,
               created_at, updated_at, deleted_at, server_seq
        FROM habit_completions WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[derive(sqlx::FromRow)]
pub(crate) struct CompletionRow {
    pub id: Uuid,
    pub habit_id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub user_id: Uuid,
    pub completed_on: Date,
    pub timezone: String,
    pub amount: i32,
    pub note: Option<String>,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
    pub server_seq: i64,
}

impl From<CompletionRow> for HabitCompletion {
    fn from(row: CompletionRow) -> Self {
        Self {
            id: row.id,
            habit_id: row.habit_id,
            workspace_id: row.workspace_id,
            user_id: row.user_id,
            completed_on: row.completed_on,
            timezone: row.timezone,
            amount: row.amount,
            note: row.note,
            created_at: row.created_at,
            updated_at: row.updated_at,
            deleted_at: row.deleted_at,
            server_seq: row.server_seq,
        }
    }
}
