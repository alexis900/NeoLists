use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::DomainError;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserProfile {
    pub id: Uuid,
    pub email: Option<String>,
    pub display_name: String,
    pub avatar_color: String,
    /// Public image URL provided by an external identity provider.
    pub avatar_url: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WorkspaceKind {
    Personal,
    Shared,
}

impl WorkspaceKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Personal => "personal",
            Self::Shared => "shared",
        }
    }

    pub fn from_db(value: &str) -> Result<Self, DomainError> {
        match value {
            "personal" => Ok(Self::Personal),
            "shared" => Ok(Self::Shared),
            other => Err(DomainError::Validation(format!(
                "invalid workspace kind: {other}"
            ))),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WorkspaceRole {
    Owner,
    Admin,
    Member,
    Viewer,
}

impl WorkspaceRole {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Owner => "owner",
            Self::Admin => "admin",
            Self::Member => "member",
            Self::Viewer => "viewer",
        }
    }

    pub fn from_db(value: &str) -> Result<Self, DomainError> {
        match value {
            "owner" => Ok(Self::Owner),
            "admin" => Ok(Self::Admin),
            "member" => Ok(Self::Member),
            "viewer" => Ok(Self::Viewer),
            other => Err(DomainError::Validation(format!(
                "invalid workspace role: {other}"
            ))),
        }
    }

    pub fn can_write_items(self) -> bool {
        matches!(self, Self::Owner | Self::Admin | Self::Member)
    }

    pub fn can_manage_invitations(self, kind: WorkspaceKind) -> bool {
        kind == WorkspaceKind::Shared && matches!(self, Self::Owner | Self::Admin)
    }

    /// Owners and admins of a shared workspace can rename it and revoke its
    /// pending invitations.
    pub fn can_manage_workspace(self, kind: WorkspaceKind) -> bool {
        self.can_manage_invitations(kind)
    }

    /// Only the owner can hand the workspace over to another member.
    pub fn can_transfer_ownership(self, kind: WorkspaceKind) -> bool {
        kind == WorkspaceKind::Shared && self == Self::Owner
    }

    /// Only the owner can delete a shared workspace. Personal workspaces are
    /// the account's default space and are never deleted this way.
    pub fn can_delete_workspace(self, kind: WorkspaceKind) -> bool {
        kind == WorkspaceKind::Shared && self == Self::Owner
    }

    pub fn can_remove_member(self, target_role: WorkspaceRole, is_self: bool) -> bool {
        if is_self {
            return self != Self::Owner;
        }
        match self {
            Self::Owner => target_role != Self::Owner,
            Self::Admin => matches!(target_role, Self::Member | Self::Viewer),
            Self::Member | Self::Viewer => false,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MemberStatus {
    Active,
    Removed,
    Left,
}

impl MemberStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Active => "active",
            Self::Removed => "removed",
            Self::Left => "left",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Workspace {
    pub id: Uuid,
    pub kind: WorkspaceKind,
    pub name: String,
    pub icon_key: String,
    pub owner_user_id: Uuid,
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
pub struct WorkspaceMember {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub user_id: Uuid,
    pub display_name: String,
    pub avatar_color: String,
    /// Whether the member has a profile image that can be fetched from the server.
    #[serde(default)]
    pub has_avatar: bool,
    pub role: WorkspaceRole,
    pub status: String,
    #[serde(with = "time::serde::rfc3339")]
    pub joined_at: OffsetDateTime,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    #[serde(default, with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum InvitationStatus {
    Pending,
    Accepted,
    Revoked,
    Expired,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Invitation {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub invited_by_user_id: Uuid,
    pub invited_email: Option<String>,
    pub role: WorkspaceRole,
    pub status: InvitationStatus,
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

pub fn normalize_email(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim().to_lowercase();
    if trimmed.is_empty() || !trimmed.contains('@') || trimmed.len() > 254 {
        return Err(DomainError::Validation("invalid email address".into()));
    }
    Ok(trimmed)
}

pub fn validate_display_name(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 80 {
        return Err(DomainError::Validation(
            "display_name must be between 1 and 80 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

pub fn validate_workspace_name(raw: &str) -> Result<String, DomainError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.chars().count() > 80 {
        return Err(DomainError::Validation(
            "workspace name must be between 1 and 80 characters".into(),
        ));
    }
    Ok(trimmed.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn personal_workspace_forbids_invitations() {
        assert!(!WorkspaceRole::Owner.can_manage_invitations(WorkspaceKind::Personal));
        assert!(WorkspaceRole::Owner.can_manage_invitations(WorkspaceKind::Shared));
        assert!(WorkspaceRole::Admin.can_manage_invitations(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Member.can_manage_invitations(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Viewer.can_manage_invitations(WorkspaceKind::Shared));
    }

    #[test]
    fn only_the_owner_deletes_a_shared_workspace() {
        assert!(WorkspaceRole::Owner.can_delete_workspace(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Admin.can_delete_workspace(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Member.can_delete_workspace(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Viewer.can_delete_workspace(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Owner.can_delete_workspace(WorkspaceKind::Personal));
    }

    #[test]
    fn workspace_management_and_transfer_matrix() {
        for role in [WorkspaceRole::Owner, WorkspaceRole::Admin] {
            assert!(role.can_manage_workspace(WorkspaceKind::Shared));
            assert!(!role.can_manage_workspace(WorkspaceKind::Personal));
        }
        assert!(!WorkspaceRole::Member.can_manage_workspace(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Viewer.can_manage_workspace(WorkspaceKind::Shared));

        assert!(WorkspaceRole::Owner.can_transfer_ownership(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Admin.can_transfer_ownership(WorkspaceKind::Shared));
        assert!(!WorkspaceRole::Owner.can_transfer_ownership(WorkspaceKind::Personal));
    }

    #[test]
    fn role_write_and_removal_matrix() {
        assert!(WorkspaceRole::Owner.can_write_items());
        assert!(WorkspaceRole::Admin.can_write_items());
        assert!(WorkspaceRole::Member.can_write_items());
        assert!(!WorkspaceRole::Viewer.can_write_items());

        assert!(WorkspaceRole::Owner.can_remove_member(WorkspaceRole::Admin, false));
        assert!(!WorkspaceRole::Owner.can_remove_member(WorkspaceRole::Owner, true));
        assert!(WorkspaceRole::Admin.can_remove_member(WorkspaceRole::Member, false));
        assert!(!WorkspaceRole::Admin.can_remove_member(WorkspaceRole::Admin, false));
        assert!(WorkspaceRole::Member.can_remove_member(WorkspaceRole::Member, true));
        assert!(!WorkspaceRole::Member.can_remove_member(WorkspaceRole::Member, false));
    }
}
