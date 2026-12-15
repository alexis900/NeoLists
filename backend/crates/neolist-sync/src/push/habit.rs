use neolist_domain::{Habit, SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use sqlx::{Postgres, Transaction};
use time::{Date, OffsetDateTime};
use uuid::Uuid;

use super::results::{applied, rejected};

#[derive(Debug, Deserialize)]
struct HabitPayload {
    name: Option<String>,
    description: Option<String>,
    icon_key: Option<String>,
    color_key: Option<String>,
    kind: Option<String>,
    unit: Option<String>,
    target: Option<i32>,
    goal_scope: Option<String>,
    frequency: Option<String>,
    days_of_week: Option<Vec<i16>>,
    times_per_period: Option<i32>,
    interval_days: Option<i32>,
    starts_on: Option<Date>,
    ends_on: Option<Date>,
    status: Option<String>,
    visibility: Option<String>,
    category_id: Option<Uuid>,
}

fn validate(payload: &HabitPayload) -> Result<(), String> {
    if let Some(name) = payload.name.as_deref() {
        let trimmed = name.trim();
        if trimmed.is_empty() || trimmed.chars().count() > 120 {
            return Err("name must have between 1 and 120 characters".into());
        }
    }
    if let Some(kind) = payload.kind.as_deref() {
        if !matches!(kind, "build" | "quit") {
            return Err("kind must be build or quit".into());
        }
    }
    if let Some(scope) = payload.goal_scope.as_deref() {
        if !matches!(scope, "individual" | "collective") {
            return Err("goal_scope must be individual or collective".into());
        }
    }
    if let Some(frequency) = payload.frequency.as_deref() {
        if !matches!(frequency, "daily" | "weekly" | "monthly" | "custom") {
            return Err("frequency is not supported".into());
        }
    }
    if let Some(status) = payload.status.as_deref() {
        if !matches!(status, "active" | "paused" | "archived") {
            return Err("status must be active, paused or archived".into());
        }
    }
    if let Some(visibility) = payload.visibility.as_deref() {
        if !matches!(visibility, "shared" | "private") {
            return Err("visibility must be shared or private".into());
        }
    }
    if let Some(target) = payload.target {
        if !(1..=100_000).contains(&target) {
            return Err("target must be between 1 and 100000".into());
        }
    }
    if let Some(days) = payload.days_of_week.as_ref() {
        if days.iter().any(|day| !(1..=7).contains(day)) {
            return Err("days_of_week must be between 1 and 7".into());
        }
    }
    if let Some(description) = payload.description.as_deref() {
        if description.chars().count() > 280 || description.chars().any(char::is_control) {
            return Err("description must be at most 280 printable characters".into());
        }
    }
    if let Some(unit) = payload.unit.as_deref() {
        if unit.is_empty() || unit.chars().count() > 24 || unit.chars().any(char::is_control) {
            return Err("unit must be between 1 and 24 characters".into());
        }
    }
    for (field, value) in [
        ("icon_key", payload.icon_key.as_deref()),
        ("color_key", payload.color_key.as_deref()),
    ] {
        if let Some(value) = value {
            if value.is_empty()
                || value.chars().count() > 40
                || value.chars().any(|c| c.is_control() || c.is_whitespace())
            {
                return Err(format!("{field} is invalid"));
            }
        }
    }
    if let Some(times) = payload.times_per_period {
        if !(1..=31).contains(&times) {
            return Err("times_per_period must be between 1 and 31".into());
        }
    }
    if let Some(interval) = payload.interval_days {
        if !(1..=365).contains(&interval) {
            return Err("interval_days must be between 1 and 365".into());
        }
    }
    if let (Some(starts_on), Some(ends_on)) = (payload.starts_on, payload.ends_on) {
        if ends_on < starts_on {
            return Err("ends_on must not be before starts_on".into());
        }
    }
    Ok(())
}

pub(super) async fn apply_habit_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: HabitPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(payload) => payload,
        Err(error) => {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                error.to_string(),
            ))
        }
    };
    if let Err(message) = validate(&payload) {
        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
    }
    if let Some(category_id) = payload.category_id {
        let known = sqlx::query_scalar::<_, i64>(
            r#"
            SELECT 1::bigint FROM habit_categories
            WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL
            "#,
        )
        .bind(category_id)
        .bind(op.workspace_id)
        .fetch_optional(&mut **tx)
        .await?;
        if known.is_none() {
            return Ok(rejected(
                op.operation_id,
                "CATEGORY_NOT_FOUND",
                "that category does not exist in this workspace",
            ));
        }
    }

    match op.op_type {
        SyncOpType::Create => {
            let Some(name) = payload.name.as_deref() else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "name is required for a habit",
                ));
            };
            let starts_on = payload
                .starts_on
                .unwrap_or_else(|| OffsetDateTime::now_utc().date());
            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO habits (
                    id, workspace_id, owner_user_id, category_id, name, description, icon_key,
                    color_key, kind, unit, target, goal_scope, frequency, days_of_week,
                    times_per_period, interval_days, starts_on, ends_on, status, visibility
                )
                VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16,
                        $17, $18, $19, $20)
                ON CONFLICT (id) DO NOTHING
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(payload.category_id)
            .bind(name.trim())
            .bind(payload.description.as_deref().unwrap_or(""))
            .bind(payload.icon_key.as_deref().unwrap_or("habit"))
            .bind(payload.color_key.as_deref().unwrap_or("emerald"))
            .bind(payload.kind.as_deref().unwrap_or("build"))
            .bind(payload.unit.as_deref())
            .bind(payload.target)
            .bind(payload.goal_scope.as_deref().unwrap_or("individual"))
            .bind(payload.frequency.as_deref().unwrap_or("daily"))
            .bind(payload.days_of_week.as_deref())
            .bind(payload.times_per_period)
            .bind(payload.interval_days)
            .bind(starts_on)
            .bind(payload.ends_on)
            .bind(payload.status.as_deref().unwrap_or("active"))
            .bind(payload.visibility.as_deref().unwrap_or("shared"))
            .fetch_optional(&mut **tx)
            .await?;

            match inserted {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "ALREADY_EXISTS",
                    "habit already exists",
                )),
            }
        }
        SyncOpType::Update => {
            let current = fetch_habit(tx, op.workspace_id, op.entity_id).await?;
            let Some(current) = current else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "habit not found"));
            };
            if current.deleted_at.is_some() {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "habit is deleted"));
            }
            if !can_touch(&current, user_id) {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the habit owner or a workspace admin can change it",
                ));
            }
            let new_starts_on = payload.starts_on.unwrap_or(current.starts_on);
            let new_ends_on = payload.ends_on.or(current.ends_on);
            if let Some(ends_on) = new_ends_on {
                if ends_on < new_starts_on {
                    return Ok(rejected(
                        op.operation_id,
                        "VALIDATION_ERROR",
                        "ends_on must not be before starts_on",
                    ));
                }
            }

            let updated = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habits
                SET name = COALESCE($2, name),
                    description = COALESCE($3, description),
                    icon_key = COALESCE($4, icon_key),
                    color_key = COALESCE($5, color_key),
                    kind = COALESCE($6, kind),
                    unit = COALESCE($7, unit),
                    target = COALESCE($8, target),
                    goal_scope = COALESCE($9, goal_scope),
                    frequency = COALESCE($10, frequency),
                    days_of_week = COALESCE($11, days_of_week),
                    times_per_period = COALESCE($12, times_per_period),
                    interval_days = COALESCE($13, interval_days),
                    starts_on = COALESCE($14, starts_on),
                    ends_on = COALESCE($15, ends_on),
                    status = COALESCE($16, status),
                    category_id = COALESCE($17, category_id),
                    visibility = COALESCE($19, visibility),
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE id = $1 AND workspace_id = $18
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(payload.name.as_deref().map(str::trim))
            .bind(payload.description.as_deref())
            .bind(payload.icon_key.as_deref())
            .bind(payload.color_key.as_deref())
            .bind(payload.kind.as_deref())
            .bind(payload.unit.as_deref())
            .bind(payload.target)
            .bind(payload.goal_scope.as_deref())
            .bind(payload.frequency.as_deref())
            .bind(payload.days_of_week.as_deref())
            .bind(payload.times_per_period)
            .bind(payload.interval_days)
            .bind(payload.starts_on)
            .bind(payload.ends_on)
            .bind(payload.status.as_deref())
            .bind(payload.category_id)
            .bind(op.workspace_id)
            .bind(payload.visibility.as_deref())
            .fetch_one(&mut **tx)
            .await?;

            Ok(applied(op.operation_id, updated.0, updated.1))
        }
        SyncOpType::Delete => {
            let current = fetch_habit(tx, op.workspace_id, op.entity_id).await?;
            let Some(current) = current else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "habit not found"));
            };
            if !can_touch(&current, user_id) {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the habit owner or a workspace admin can delete it",
                ));
            }
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habits
                SET deleted_at = now(),
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE id = $1 AND workspace_id = $2
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .fetch_one(&mut **tx)
            .await?;
            // Removing a habit also removes its progress and its reminder.
            sqlx::query(
                r#"
                UPDATE habit_completions
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE habit_id = $1 AND deleted_at IS NULL
                "#,
            )
            .bind(op.entity_id)
            .execute(&mut **tx)
            .await?;
            sqlx::query(
                r#"
                UPDATE habit_reminders
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE habit_id = $1 AND deleted_at IS NULL
                "#,
            )
            .bind(op.entity_id)
            .execute(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OP",
            "habits are not restored",
        )),
    }
}

/// The habit owner can always change it; in a shared workspace an admin/owner
/// can too, so a team can curate the list.
fn can_touch(habit: &Habit, user_id: Uuid) -> bool {
    habit.owner_user_id == user_id
}

async fn fetch_habit(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Habit>, sqlx::Error> {
    let row = sqlx::query_as::<_, crate::push::HabitRow>(
        r#"
        SELECT id, workspace_id, owner_user_id, category_id, name, description, icon_key,
               color_key, kind, unit, target, goal_scope, frequency, days_of_week,
               times_per_period, interval_days, starts_on, ends_on, status, visibility, version,
               server_seq, created_at, updated_at, deleted_at
        FROM habits WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[derive(sqlx::FromRow)]
pub(crate) struct HabitRow {
    pub id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub owner_user_id: Uuid,
    pub category_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub icon_key: String,
    pub color_key: String,
    pub kind: String,
    pub unit: Option<String>,
    pub target: Option<i32>,
    pub goal_scope: String,
    pub frequency: String,
    pub days_of_week: Option<Vec<i16>>,
    pub times_per_period: Option<i32>,
    pub interval_days: Option<i32>,
    pub starts_on: Date,
    pub ends_on: Option<Date>,
    pub status: String,
    pub visibility: String,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
}

impl From<HabitRow> for Habit {
    fn from(row: HabitRow) -> Self {
        Self {
            id: row.id,
            workspace_id: row.workspace_id,
            owner_user_id: row.owner_user_id,
            category_id: row.category_id,
            name: row.name,
            description: row.description,
            icon_key: row.icon_key,
            color_key: row.color_key,
            kind: row.kind,
            unit: row.unit,
            target: row.target,
            goal_scope: row.goal_scope,
            frequency: row.frequency,
            days_of_week: row.days_of_week,
            times_per_period: row.times_per_period,
            interval_days: row.interval_days,
            starts_on: row.starts_on,
            ends_on: row.ends_on,
            status: row.status,
            visibility: row.visibility,
            version: row.version,
            server_seq: row.server_seq,
            created_at: row.created_at,
            updated_at: row.updated_at,
            deleted_at: row.deleted_at,
        }
    }
}
