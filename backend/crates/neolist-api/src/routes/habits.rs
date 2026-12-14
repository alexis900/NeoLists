use axum::{
    extract::{Query, State},
    Json,
};
use chrono::NaiveDate;
use neolist_persistence::workspace_repo::get_active_membership;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::error::ApiError;
use crate::extractors::AuthUser;
use crate::state::AppState;

/// Progress is read from the append-only events, never from stored counters.
const MAX_RANGE_DAYS: i64 = 366;

#[derive(Debug, Deserialize)]
pub struct ProgressQuery {
    pub workspace_id: Uuid,
    pub from: NaiveDate,
    pub to: NaiveDate,
}

#[derive(Debug, Serialize)]
pub struct MemberProgress {
    pub user_id: Uuid,
    pub display_name: String,
    pub amount: i64,
    pub days: i64,
    pub ratio: Option<f64>,
}

#[derive(Debug, Serialize)]
pub struct HabitProgress {
    pub habit_id: Uuid,
    pub name: String,
    pub kind: String,
    pub unit: Option<String>,
    pub target: Option<i32>,
    pub goal_scope: String,
    pub total_amount: i64,
    /// Shared target for a collective goal, the sum of the members' targets for
    /// an individual one. `None` when the habit has no target.
    pub goal_amount: Option<i64>,
    pub ratio: Option<f64>,
    pub members: Vec<MemberProgress>,
}

#[derive(Debug, Serialize)]
pub struct ProgressResponse {
    pub from: NaiveDate,
    pub to: NaiveDate,
    pub habits: Vec<HabitProgress>,
}

#[derive(sqlx::FromRow)]
struct HabitRow {
    id: Uuid,
    name: String,
    kind: String,
    unit: Option<String>,
    target: Option<i32>,
    goal_scope: String,
}

#[derive(sqlx::FromRow)]
struct MemberRow {
    user_id: Uuid,
    display_name: String,
}

#[derive(sqlx::FromRow)]
struct AmountRow {
    habit_id: Uuid,
    user_id: Uuid,
    amount: i64,
    days: i64,
}

fn ratio(amount: i64, goal: Option<i64>) -> Option<f64> {
    match goal {
        Some(goal) if goal > 0 => Some(((amount as f64) / (goal as f64)).min(1.0)),
        _ => None,
    }
}

pub async fn get_habits_progress(
    State(state): State<AppState>,
    auth: AuthUser,
    Query(query): Query<ProgressQuery>,
) -> Result<Json<ProgressResponse>, ApiError> {
    let from = query.from;
    let to = query.to;
    if to < from {
        return Err(ApiError::validation("to must not be before from"));
    }
    if (to - from).num_days() > MAX_RANGE_DAYS {
        return Err(ApiError::validation("the period is too long"));
    }

    if get_active_membership(&state.pool, query.workspace_id, auth.user_id)
        .await?
        .is_none()
    {
        return Err(ApiError::forbidden(
            "FORBIDDEN",
            "not a member of that workspace",
        ));
    }

    let habits = sqlx::query_as::<_, HabitRow>(
        r#"
        SELECT id, name, kind, unit, target, goal_scope
        FROM habits
        WHERE workspace_id = $1 AND deleted_at IS NULL AND status <> 'archived'
          AND (visibility = 'shared' OR owner_user_id = $2)
        ORDER BY name ASC
        "#,
    )
    .bind(query.workspace_id)
    .bind(auth.user_id)
    .fetch_all(&state.pool)
    .await?;

    let members = sqlx::query_as::<_, MemberRow>(
        r#"
        SELECT wm.user_id, u.display_name
        FROM workspace_members wm
        JOIN users u ON u.id = wm.user_id
        WHERE wm.workspace_id = $1
          AND wm.status = 'active'
          AND wm.deleted_at IS NULL
        ORDER BY u.display_name ASC
        "#,
    )
    .bind(query.workspace_id)
    .fetch_all(&state.pool)
    .await?;

    let amounts = sqlx::query_as::<_, AmountRow>(
        r#"
        SELECT habit_id, user_id, SUM(amount)::bigint AS amount, COUNT(DISTINCT completed_on) AS days
        FROM habit_completions
        WHERE workspace_id = $1
          AND deleted_at IS NULL
          AND amount > 0
          AND completed_on BETWEEN $2 AND $3
        GROUP BY habit_id, user_id
        "#,
    )
    .bind(query.workspace_id)
    .bind(from)
    .bind(to)
    .fetch_all(&state.pool)
    .await?;

    let habits: Vec<HabitProgress> = habits
        .into_iter()
        .map(|habit| {
            let target = habit.target.map(i64::from);
            let members: Vec<MemberProgress> = members
                .iter()
                .map(|member| {
                    let entry = amounts
                        .iter()
                        .find(|row| row.habit_id == habit.id && row.user_id == member.user_id);
                    let amount = entry.map(|row| row.amount).unwrap_or(0);
                    MemberProgress {
                        user_id: member.user_id,
                        display_name: member.display_name.clone(),
                        amount,
                        days: entry.map(|row| row.days).unwrap_or(0),
                        ratio: ratio(amount, target),
                    }
                })
                .collect();
            let total_amount: i64 = members.iter().map(|member| member.amount).sum();
            let goal_amount = target.map(|target| {
                if habit.goal_scope == "collective" {
                    target
                } else {
                    target * members.len() as i64
                }
            });
            HabitProgress {
                habit_id: habit.id,
                name: habit.name,
                kind: habit.kind,
                unit: habit.unit,
                target: habit.target,
                goal_scope: habit.goal_scope,
                total_amount,
                goal_amount,
                ratio: ratio(total_amount, goal_amount),
                members,
            }
        })
        .collect();

    Ok(Json(ProgressResponse { from, to, habits }))
}
