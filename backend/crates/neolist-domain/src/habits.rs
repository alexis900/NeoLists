use serde::{Deserialize, Serialize};
use time::{Date, OffsetDateTime};
use uuid::Uuid;

/// A habit owned by a user (personal) or by a workspace (shared).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Habit {
    pub id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub owner_user_id: Uuid,
    pub category_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub icon_key: String,
    pub color_key: String,
    /// `build` accumulates progress, `quit` records relapses.
    pub kind: String,
    pub unit: Option<String>,
    pub target: Option<i32>,
    /// `individual` keeps one progress per member, `collective` adds them up.
    pub goal_scope: String,
    pub frequency: String,
    pub days_of_week: Option<Vec<i16>>,
    pub times_per_period: Option<i32>,
    pub interval_days: Option<i32>,
    pub starts_on: Date,
    pub ends_on: Option<Date>,
    pub status: String,
    /// `shared` is visible to the whole workspace, `private` only to its owner.
    pub visibility: String,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
}

/// One immutable progress event. The period total is the sum of live rows.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HabitCompletion {
    pub id: Uuid,
    pub habit_id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub user_id: Uuid,
    pub completed_on: Date,
    pub timezone: String,
    pub amount: i32,
    pub note: Option<String>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    pub server_seq: i64,
}

/// A reusable category for the user or the workspace.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HabitCategory {
    pub id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub owner_user_id: Uuid,
    pub name: String,
    pub color_key: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    pub server_seq: i64,
}

/// Local time and weekdays at which the habit should nudge, one per habit.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HabitReminder {
    pub habit_id: Uuid,
    pub user_id: Uuid,
    pub hour: i16,
    pub minute: i16,
    /// ISO weekdays (1 = Monday); empty means every day.
    pub days: Vec<i16>,
    pub enabled: bool,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    pub server_seq: i64,
}
