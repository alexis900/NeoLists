#![forbid(unsafe_code)]

pub mod error;
pub mod habits;
pub mod items;
pub mod sync;
pub mod workspace;

pub use error::DomainError;
pub use habits::{Habit, HabitCategory, HabitCompletion, HabitReminder};
pub use items::{
    validate_label_name, validate_list_item_label, validate_list_title, validate_task_attachment,
    validate_task_location, validate_task_notes, validate_task_title, Label, ListItem, ListKind,
    Task, TaskList, TaskPriority, TaskStatus,
};
pub use sync::{
    SyncChanges, SyncConflict, SyncEntityType, SyncOpResult, SyncOpResultStatus, SyncOpType,
    SyncOperationInput, SyncPullResponse,
};
pub use workspace::{
    normalize_email, validate_display_name, validate_workspace_name, Invitation, InvitationStatus,
    MemberStatus, UserProfile, Workspace, WorkspaceKind, WorkspaceMember, WorkspaceRole,
};
