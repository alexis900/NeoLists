use chrono::{DateTime, NaiveDate, Utc};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::DomainError;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TaskStatus {
    Open,
    Completed,
}

impl TaskStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Open => "open",
            Self::Completed => "completed",
        }
    }

    pub fn from_wire(s: &str) -> Result<Self, DomainError> {
        match s {
            "open" => Ok(Self::Open),
            "completed" => Ok(Self::Completed),
            other => Err(DomainError::Validation(format!(
                "invalid task status: {other}"
            ))),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TaskPriority {
    None,
    Low,
    Medium,
    High,
}

impl TaskPriority {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::Low => "low",
            Self::Medium => "medium",
            Self::High => "high",
        }
    }

    pub fn from_wire(s: &str) -> Result<Self, DomainError> {
        match s {
            "none" => Ok(Self::None),
            "low" => Ok(Self::Low),
            "medium" => Ok(Self::Medium),
            "high" => Ok(Self::High),
            other => Err(DomainError::Validation(format!(
                "invalid task priority: {other}"
            ))),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ListKind {
    Checklist,
    Shopping,
}

impl ListKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Checklist => "checklist",
            Self::Shopping => "shopping",
        }
    }

    pub fn from_wire(s: &str) -> Result<Self, DomainError> {
        match s {
            "checklist" => Ok(Self::Checklist),
            "shopping" => Ok(Self::Shopping),
            other => Err(DomainError::Validation(format!(
                "invalid list kind: {other}"
            ))),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Task {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub assigned_to_user_id: Option<Uuid>,
    /// Parent task when this row is a subtask (one level only).
    #[serde(default)]
    pub parent_task_id: Option<Uuid>,
    /// Recurrence rule: daily, weekdays, weekly, monthly or yearly.
    #[serde(default)]
    pub recurrence: Option<String>,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub notes: String,
    pub status: String,
    pub priority: String,
    pub due_at: Option<DateTime<Utc>>,
    pub completed_at: Option<DateTime<Utc>>,
    pub completed_by_user_id: Option<Uuid>,
    /// Marks the task as a habit, so the app shows a daily progress tracker.
    #[serde(default)]
    pub is_habit: bool,
    /// `build` accumulates progress; `quit` records relapses of something to avoid.
    #[serde(default = "default_habit_kind")]
    pub habit_kind: String,
    /// Daily goal in `habit_unit`; null for plain habits without a target.
    #[serde(default)]
    pub habit_target: Option<i32>,
    /// Unit of the goal ("páginas", "vasos", "minutos").
    #[serde(default)]
    pub habit_unit: Option<String>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
    /// Labels attached to this task.
    #[serde(default)]
    pub label_ids: Vec<Uuid>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Label {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub name: String,
    pub color_key: String,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TaskList {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub kind: String,
    pub color_key: String,
    pub archived_at: Option<DateTime<Utc>>,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ListItem {
    pub id: Uuid,
    pub list_id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub updated_by_user_id: Uuid,
    pub label: String,
    pub quantity_text: Option<String>,
    pub category: Option<String>,
    pub is_checked: bool,
    pub checked_at: Option<DateTime<Utc>>,
    pub checked_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
}

pub fn validate_task_title(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 300 {
        return Err(DomainError::Validation(
            "task title must be between 1 and 300 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

pub fn validate_task_notes(raw: &str) -> Result<String, DomainError> {
    if raw.chars().count() > 10_000 {
        return Err(DomainError::Validation(
            "task notes must not exceed 10000 characters".into(),
        ));
    }
    Ok(raw.to_string())
}

pub fn validate_label_name(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 40 {
        return Err(DomainError::Validation(
            "label name must be between 1 and 40 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

pub fn validate_list_title(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 120 {
        return Err(DomainError::Validation(
            "list title must be between 1 and 120 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

pub fn validate_list_item_label(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 240 {
        return Err(DomainError::Validation(
            "list item label must be between 1 and 240 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

fn default_habit_kind() -> String {
    "build".to_string()
}

/// One recorded amount for a habit on a given day.
///
/// Entries are append-only: marking progress inserts, undoing soft-deletes, and
/// the day's total is the sum of the live rows. Two devices adding progress at
/// the same time therefore add up instead of overwriting each other.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HabitEntry {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub task_id: Uuid,
    pub entry_date: NaiveDate,
    pub amount: i32,
    pub created_by_user_id: Uuid,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
    pub server_seq: i64,
}
