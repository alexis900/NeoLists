use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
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
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub due_at: Option<OffsetDateTime>,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub completed_at: Option<OffsetDateTime>,
    pub completed_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    /// Labels attached to this task.
    #[serde(default)]
    pub label_ids: Vec<Uuid>,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deadline_at: Option<OffsetDateTime>,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub reminder_at: Option<OffsetDateTime>,
    #[serde(default)]
    pub location_name: Option<String>,
    #[serde(default)]
    pub attachment_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Label {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub name: String,
    pub color_key: String,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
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
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub archived_at: Option<OffsetDateTime>,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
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
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub checked_at: Option<OffsetDateTime>,
    pub checked_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
}

pub fn validate_task_location(raw: &str) -> Result<Option<String>, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    if trimmed.chars().count() > 200 || trimmed.chars().any(|c| c.is_control()) {
        return Err(DomainError::Validation(
            "location must be at most 200 printable characters".into(),
        ));
    }
    Ok(Some(trimmed.to_string()))
}

pub fn validate_task_attachment(raw: &str) -> Result<Option<String>, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    if trimmed.chars().count() > 2048
        || trimmed.chars().any(|c| c.is_control() || c.is_whitespace())
        || !(trimmed.starts_with("http://") || trimmed.starts_with("https://"))
    {
        return Err(DomainError::Validation(
            "attachment must be an http(s) URL of at most 2048 characters".into(),
        ));
    }
    Ok(Some(trimmed.to_string()))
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
