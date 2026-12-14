use neolist_domain::{SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use sqlx::{Postgres, Transaction};
use uuid::Uuid;

use super::results::{applied, rejected};

#[derive(Debug, Deserialize)]
struct ReminderPayload {
    hour: Option<i16>,
    minute: Option<i16>,
    days: Option<Vec<i16>>,
    enabled: Option<bool>,
}

/// One reminder per habit. It belongs to the habit, so every member and device
/// sees the same time; the alarm itself is still scheduled locally.
pub(super) async fn apply_habit_reminder_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: ReminderPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(payload) => payload,
        Err(error) => {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                error.to_string(),
            ))
        }
    };
    if let Some(hour) = payload.hour {
        if !(0..=23).contains(&hour) {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                "hour must be between 0 and 23",
            ));
        }
    }
    if let Some(minute) = payload.minute {
        if !(0..=59).contains(&minute) {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                "minute must be between 0 and 59",
            ));
        }
    }
    if let Some(days) = payload.days.as_deref() {
        if days.iter().any(|day| !(1..=7).contains(day)) {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                "days must be between 1 and 7",
            ));
        }
    }

    let habit = sqlx::query_scalar::<_, i64>(
        r#"
        SELECT 1::bigint FROM habits
        WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL
          AND (visibility = 'shared' OR owner_user_id = $3)
        "#,
    )
    .bind(op.entity_id)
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

    match op.op_type {
        SyncOpType::Create | SyncOpType::Update => {
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO habit_reminders (
                    habit_id, user_id, hour, minute, days, enabled, updated_at, server_seq,
                    deleted_at
                )
                VALUES (
                    $1, $6, COALESCE($2, 20), COALESCE($3, 0), COALESCE($4, '{}'::smallint[]),
                    COALESCE($5, true), now(), nextval('sync_global_seq'), NULL
                )
                ON CONFLICT (habit_id, user_id) DO UPDATE
                SET hour = COALESCE($2, habit_reminders.hour),
                    minute = COALESCE($3, habit_reminders.minute),
                    days = COALESCE($4, habit_reminders.days),
                    enabled = COALESCE($5, habit_reminders.enabled),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq'),
                    deleted_at = NULL
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(payload.hour)
            .bind(payload.minute)
            .bind(payload.days.as_deref())
            .bind(payload.enabled)
            .bind(user_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Delete => {
            let deleted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_reminders
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE habit_id = $1 AND user_id = $2
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(user_id)
            .fetch_optional(&mut **tx)
            .await?;
            match deleted {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "that habit has no reminder",
                )),
            }
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OP",
            "reminders are not restored",
        )),
    }
}
