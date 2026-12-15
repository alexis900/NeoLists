use serde::{Deserialize, Serialize};
use serde_json::Value;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::{
    Habit, HabitCategory, HabitCompletion, HabitReminder, Label, ListItem, Task, TaskList,
    Workspace, WorkspaceMember,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncEntityType {
    Workspace,
    Task,
    List,
    ListItem,
    Label,
    Habit,
    HabitCategory,
    HabitCompletion,
    HabitReminder,
}

impl SyncEntityType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Workspace => "workspace",
            Self::Task => "task",
            Self::List => "list",
            Self::ListItem => "list_item",
            Self::Label => "label",
            Self::Habit => "habit",
            Self::HabitCategory => "habit_category",
            Self::HabitCompletion => "habit_completion",
            Self::HabitReminder => "habit_reminder",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncOpType {
    Create,
    Update,
    Delete,
    Restore,
}

impl SyncOpType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Create => "create",
            Self::Update => "update",
            Self::Delete => "delete",
            Self::Restore => "restore",
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
pub struct SyncOperationInput {
    pub operation_id: Uuid,
    pub workspace_id: Uuid,
    pub entity_type: SyncEntityType,
    pub entity_id: Uuid,
    pub op_type: SyncOpType,
    pub base_version: Option<i64>,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub client_timestamp: Option<OffsetDateTime>,
    pub payload: Value,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncOpResultStatus {
    Applied,
    ConflictResolved,
    Rejected,
}

impl SyncOpResultStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Applied => "applied",
            Self::ConflictResolved => "conflict_resolved",
            Self::Rejected => "rejected",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncConflict {
    pub reason: String,
    pub server_entity: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncOpResult {
    pub operation_id: Uuid,
    pub status: SyncOpResultStatus,
    pub entity_version: Option<i64>,
    pub server_seq: Option<i64>,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
    pub conflict: Option<SyncConflict>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SyncChanges {
    pub workspaces: Vec<Workspace>,
    pub workspace_members: Vec<WorkspaceMember>,
    pub tasks: Vec<Task>,
    pub lists: Vec<TaskList>,
    pub labels: Vec<Label>,
    pub list_items: Vec<ListItem>,
    pub habits: Vec<Habit>,
    pub habit_categories: Vec<HabitCategory>,
    pub habit_completions: Vec<HabitCompletion>,
    pub habit_reminders: Vec<HabitReminder>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncPullResponse {
    pub cursor: i64,
    pub next_cursor: i64,
    pub has_more: bool,
    pub full_resync_required: bool,
    pub revoked_workspace_ids: Vec<Uuid>,
    pub changes: SyncChanges,
}
