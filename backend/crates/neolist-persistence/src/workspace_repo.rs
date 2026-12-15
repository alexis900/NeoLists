use neolist_domain::{
    validate_workspace_name, DomainError, WorkspaceKind, WorkspaceMember, WorkspaceRole,
};
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

use crate::PersistenceError;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WorkspaceSummary {
    pub id: Uuid,
    pub kind: WorkspaceKind,
    pub name: String,
    pub icon_key: String,
    pub owner_user_id: Uuid,
    pub my_role: WorkspaceRole,
    pub version: i64,
    pub server_seq: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CreatedInvitation {
    pub invitation_id: Uuid,
    pub workspace_id: Uuid,
    pub role: WorkspaceRole,
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingInvitation {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub invited_email: Option<String>,
    pub role: WorkspaceRole,
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

pub async fn list_user_workspaces(
    pool: &PgPool,
    user_id: Uuid,
) -> Result<Vec<WorkspaceSummary>, PersistenceError> {
    let rows = sqlx::query_as::<
        _,
        (
            Uuid,
            String,
            String,
            String,
            Uuid,
            String,
            i64,
            i64,
            OffsetDateTime,
            OffsetDateTime,
        ),
    >(
        r#"
        SELECT w.id, w.kind, w.name, w.icon_key, w.owner_user_id, wm.role,
               w.version, w.server_seq, w.created_at, w.updated_at
        FROM workspaces w
        JOIN workspace_members wm ON wm.workspace_id = w.id
        WHERE wm.user_id = $1
          AND wm.status = 'active'
          AND wm.deleted_at IS NULL
          AND w.deleted_at IS NULL
        ORDER BY (w.kind = 'personal') DESC, w.created_at ASC
        "#,
    )
    .bind(user_id)
    .fetch_all(pool)
    .await?;

    let mut out = Vec::with_capacity(rows.len());
    for (
        id,
        kind,
        name,
        icon_key,
        owner_user_id,
        role,
        version,
        server_seq,
        created_at,
        updated_at,
    ) in rows
    {
        out.push(WorkspaceSummary {
            id,
            kind: WorkspaceKind::from_db(&kind)?,
            name,
            icon_key,
            owner_user_id,
            my_role: WorkspaceRole::from_db(&role)?,
            version,
            server_seq,
            created_at,
            updated_at,
        });
    }
    Ok(out)
}

pub async fn create_shared_workspace(
    pool: &PgPool,
    user_id: Uuid,
    workspace_id: Uuid,
    raw_name: &str,
    icon_key: &str,
) -> Result<WorkspaceSummary, PersistenceError> {
    let name = validate_workspace_name(raw_name)?;
    let icon = if icon_key.trim().is_empty() {
        "home"
    } else {
        icon_key.trim()
    };

    let mut tx = pool.begin().await?;

    let (version, server_seq, created_at, updated_at) =
        sqlx::query_as::<_, (i64, i64, OffsetDateTime, OffsetDateTime)>(
            r#"
        INSERT INTO workspaces (id, kind, name, icon_key, owner_user_id)
        VALUES ($1, 'shared', $2, $3, $4)
        RETURNING version, server_seq, created_at, updated_at
        "#,
        )
        .bind(workspace_id)
        .bind(&name)
        .bind(icon)
        .bind(user_id)
        .fetch_one(&mut *tx)
        .await?;

    let member_id = Uuid::now_v7();
    sqlx::query(
        r#"
        INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
        VALUES ($1, $2, $3, 'owner', 'active')
        "#,
    )
    .bind(member_id)
    .bind(workspace_id)
    .bind(user_id)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;

    Ok(WorkspaceSummary {
        id: workspace_id,
        kind: WorkspaceKind::Shared,
        name,
        icon_key: icon.to_string(),
        owner_user_id: user_id,
        my_role: WorkspaceRole::Owner,
        version,
        server_seq,
        created_at,
        updated_at,
    })
}

pub async fn delete_shared_workspace(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
) -> Result<(), PersistenceError> {
    let Some((kind, role)) = get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };

    if kind == WorkspaceKind::Personal {
        return Err(DomainError::Forbidden("cannot delete a personal workspace".into()).into());
    }
    if !role.can_delete_workspace(kind) {
        return Err(DomainError::Forbidden("only the workspace owner can delete it".into()).into());
    }

    let mut tx = pool.begin().await?;

    // Revoke every membership so each client sees the workspace in the
    // revoked list of its next pull and purges the local copy.
    sqlx::query(
        r#"
        UPDATE workspace_members
        SET status = 'removed',
            deleted_at = now(),
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE workspace_id = $1 AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .execute(&mut *tx)
    .await?;

    sqlx::query(
        r#"
        UPDATE invitations
        SET status = 'revoked', updated_at = now()
        WHERE workspace_id = $1 AND status = 'pending'
        "#,
    )
    .bind(workspace_id)
    .execute(&mut *tx)
    .await?;

    sqlx::query(
        r#"
        UPDATE workspaces
        SET deleted_at = now(),
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1 AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;
    Ok(())
}

pub async fn list_workspace_members(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
) -> Result<Vec<WorkspaceMember>, PersistenceError> {
    // Authorization check: caller must be an active member
    let caller = get_active_membership(pool, workspace_id, caller_user_id).await?;
    if caller.is_none() {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    }

    let rows = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            Uuid,
            String,
            String,
            bool,
            String,
            String,
            OffsetDateTime,
            i64,
            i64,
            OffsetDateTime,
            Option<OffsetDateTime>,
        ),
    >(
        r#"
        SELECT wm.id, wm.workspace_id, wm.user_id, u.display_name, u.avatar_color,
               u.avatar_url IS NOT NULL,
               wm.role, wm.status, wm.joined_at, wm.version, wm.server_seq, wm.updated_at, wm.deleted_at
        FROM workspace_members wm
        JOIN users u ON u.id = wm.user_id
        WHERE wm.workspace_id = $1 AND wm.status = 'active' AND wm.deleted_at IS NULL
        ORDER BY wm.joined_at ASC
        "#,
    )
    .bind(workspace_id)
    .fetch_all(pool)
    .await?;

    let mut out = Vec::with_capacity(rows.len());
    for (
        id,
        workspace_id,
        user_id,
        display_name,
        avatar_color,
        has_avatar,
        role,
        status,
        joined_at,
        version,
        server_seq,
        updated_at,
        deleted_at,
    ) in rows
    {
        out.push(WorkspaceMember {
            id,
            workspace_id,
            user_id,
            display_name,
            avatar_color,
            has_avatar,
            role: WorkspaceRole::from_db(&role)?,
            status,
            joined_at,
            version,
            server_seq,
            updated_at,
            deleted_at,
        });
    }
    Ok(out)
}

pub async fn create_invitation(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
    invited_email: Option<String>,
    role: WorkspaceRole,
    token_hash: &str,
    ttl_hours: i64,
) -> Result<CreatedInvitation, PersistenceError> {
    if role == WorkspaceRole::Owner {
        return Err(DomainError::Validation("cannot invite a user as owner".into()).into());
    }

    let Some((kind, caller_role)) =
        get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };

    if !caller_role.can_manage_invitations(kind) {
        return Err(DomainError::Forbidden(
            "only owners/admins of shared workspaces can create invitations".into(),
        )
        .into());
    }

    let invitation_id = Uuid::now_v7();
    let clamped_ttl = ttl_hours.clamp(1, 24 * 14);
    let expires_at = OffsetDateTime::now_utc() + Duration::hours(clamped_ttl);

    sqlx::query(
        r#"
        INSERT INTO invitations (id, workspace_id, invited_by_user_id, invited_email, role, token_hash, status, expires_at)
        VALUES ($1, $2, $3, $4, $5, $6, 'pending', $7)
        "#,
    )
    .bind(invitation_id)
    .bind(workspace_id)
    .bind(caller_user_id)
    .bind(invited_email)
    .bind(role.as_str())
    .bind(token_hash)
    .bind(expires_at)
    .execute(pool)
    .await?;

    Ok(CreatedInvitation {
        invitation_id,
        workspace_id,
        role,
        expires_at,
    })
}

pub async fn accept_invitation(
    pool: &PgPool,
    caller_user_id: Uuid,
    caller_email: Option<&str>,
    token_hash: &str,
) -> Result<WorkspaceSummary, PersistenceError> {
    let mut tx = pool.begin().await?;

    let row = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            Option<String>,
            String,
            String,
            OffsetDateTime,
            String,
        ),
    >(
        r#"
        SELECT i.id, i.workspace_id, i.invited_email, i.role, i.status, i.expires_at, w.kind
        FROM invitations i
        JOIN workspaces w ON w.id = i.workspace_id
        WHERE i.token_hash = $1 AND w.deleted_at IS NULL
        FOR UPDATE OF i
        "#,
    )
    .bind(token_hash)
    .fetch_optional(&mut *tx)
    .await?;

    let Some((inv_id, workspace_id, invited_email, role_str, status, expires_at, kind_str)) = row
    else {
        return Err(PersistenceError::InvalidInvitation);
    };

    if status != "pending" || expires_at <= OffsetDateTime::now_utc() {
        return Err(PersistenceError::InvalidInvitation);
    }

    if WorkspaceKind::from_db(&kind_str)? != WorkspaceKind::Shared {
        return Err(DomainError::Forbidden("cannot join a personal workspace".into()).into());
    }

    if let Some(expected_email) = invited_email {
        let actual = caller_email.map(|s| s.to_lowercase());
        if actual.as_deref() != Some(expected_email.to_lowercase().as_str()) {
            return Err(
                DomainError::Forbidden("invitation belongs to a different email".into()).into(),
            );
        }
    }

    let role = WorkspaceRole::from_db(&role_str)?;

    // Check if caller is already active
    let existing = sqlx::query_as::<_, (Uuid,)>(
        r#"
        SELECT id FROM workspace_members
        WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(caller_user_id)
    .fetch_optional(&mut *tx)
    .await?;

    if existing.is_none() {
        let member_id = Uuid::now_v7();
        sqlx::query(
            r#"
            INSERT INTO workspace_members (id, workspace_id, user_id, role, status)
            VALUES ($1, $2, $3, $4, 'active')
            "#,
        )
        .bind(member_id)
        .bind(workspace_id)
        .bind(caller_user_id)
        .bind(role.as_str())
        .execute(&mut *tx)
        .await?;
    }

    sqlx::query(
        r#"
        UPDATE invitations
        SET status = 'accepted', accepted_by_user_id = $2, updated_at = now()
        WHERE id = $1
        "#,
    )
    .bind(inv_id)
    .bind(caller_user_id)
    .execute(&mut *tx)
    .await?;

    // Bump workspace server_seq so clients pulling see the updated workspace/membership
    sqlx::query(
        r#"
        UPDATE workspaces
        SET server_seq = nextval('sync_global_seq'), updated_at = now()
        WHERE id = $1
        "#,
    )
    .bind(workspace_id)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;

    let workspaces = list_user_workspaces(pool, caller_user_id).await?;
    workspaces
        .into_iter()
        .find(|w| w.id == workspace_id)
        .ok_or_else(|| PersistenceError::InvalidInvitation)
}

pub async fn remove_workspace_member(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
    target_user_id: Uuid,
) -> Result<(), PersistenceError> {
    let Some((kind, caller_role)) =
        get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };

    if kind == WorkspaceKind::Personal {
        return Err(
            DomainError::Forbidden("cannot remove member from personal workspace".into()).into(),
        );
    }

    let Some((_, target_role)) = get_active_membership(pool, workspace_id, target_user_id).await?
    else {
        return Err(DomainError::NotFound("target member not found".into()).into());
    };

    let is_self = caller_user_id == target_user_id;
    if !caller_role.can_remove_member(target_role, is_self) {
        return Err(
            DomainError::Forbidden("insufficient permissions to remove member".into()).into(),
        );
    }

    let new_status = if is_self { "left" } else { "removed" };
    sqlx::query(
        r#"
        UPDATE workspace_members
        SET status = $3,
            deleted_at = now(),
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(target_user_id)
    .bind(new_status)
    .execute(pool)
    .await?;

    Ok(())
}

pub async fn get_active_membership(
    pool: &PgPool,
    workspace_id: Uuid,
    user_id: Uuid,
) -> Result<Option<(WorkspaceKind, WorkspaceRole)>, PersistenceError> {
    let row = sqlx::query_as::<_, (String, String)>(
        r#"
        SELECT w.kind, wm.role
        FROM workspaces w
        JOIN workspace_members wm ON wm.workspace_id = w.id
        WHERE w.id = $1
          AND wm.user_id = $2
          AND wm.status = 'active'
          AND wm.deleted_at IS NULL
          AND w.deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(user_id)
    .fetch_optional(pool)
    .await?;

    match row {
        Some((kind, role)) => Ok(Some((
            WorkspaceKind::from_db(&kind)?,
            WorkspaceRole::from_db(&role)?,
        ))),
        None => Ok(None),
    }
}

pub async fn update_workspace(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
    name: Option<String>,
    icon_key: Option<String>,
) -> Result<WorkspaceSummary, PersistenceError> {
    let Some((kind, role)) = get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };
    if !role.can_manage_workspace(kind) {
        return Err(DomainError::Forbidden(
            "only owners/admins of shared workspaces can edit them".into(),
        )
        .into());
    }

    let name = match name {
        Some(raw) => Some(validate_workspace_name(&raw)?),
        None => None,
    };
    let icon = icon_key
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty());
    if name.is_none() && icon.is_none() {
        return Err(DomainError::Validation("nothing to update".into()).into());
    }

    let row = sqlx::query_as::<
        _,
        (
            Uuid,
            String,
            String,
            String,
            Uuid,
            i64,
            i64,
            OffsetDateTime,
            OffsetDateTime,
        ),
    >(
        r#"
        UPDATE workspaces
        SET name = COALESCE($2, name),
            icon_key = COALESCE($3, icon_key),
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1 AND deleted_at IS NULL
        RETURNING id, kind, name, icon_key, owner_user_id, version, server_seq, created_at, updated_at
        "#,
    )
    .bind(workspace_id)
    .bind(&name)
    .bind(&icon)
    .fetch_optional(pool)
    .await?;

    let Some((
        id,
        kind,
        name,
        icon_key,
        owner_user_id,
        version,
        server_seq,
        created_at,
        updated_at,
    )) = row
    else {
        return Err(DomainError::NotFound("workspace not found".into()).into());
    };

    Ok(WorkspaceSummary {
        id,
        kind: WorkspaceKind::from_db(&kind)?,
        name,
        icon_key,
        owner_user_id,
        my_role: role,
        version,
        server_seq,
        created_at,
        updated_at,
    })
}

pub async fn list_pending_invitations(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
) -> Result<Vec<PendingInvitation>, PersistenceError> {
    let Some((kind, role)) = get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };
    if !role.can_manage_workspace(kind) {
        return Err(DomainError::Forbidden(
            "only owners/admins of shared workspaces can list invitations".into(),
        )
        .into());
    }

    let rows = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            Option<String>,
            String,
            OffsetDateTime,
            OffsetDateTime,
        ),
    >(
        r#"
        SELECT id, workspace_id, invited_email, role, expires_at, created_at
        FROM invitations
        WHERE workspace_id = $1 AND status = 'pending'
        ORDER BY created_at DESC
        "#,
    )
    .bind(workspace_id)
    .fetch_all(pool)
    .await?;

    let mut out = Vec::with_capacity(rows.len());
    for (id, workspace_id, invited_email, role, expires_at, created_at) in rows {
        out.push(PendingInvitation {
            id,
            workspace_id,
            invited_email,
            role: WorkspaceRole::from_db(&role)?,
            expires_at,
            created_at,
        });
    }
    Ok(out)
}

pub async fn revoke_invitation(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
    invitation_id: Uuid,
) -> Result<(), PersistenceError> {
    let Some((kind, role)) = get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };
    if !role.can_manage_workspace(kind) {
        return Err(DomainError::Forbidden(
            "only owners/admins of shared workspaces can revoke invitations".into(),
        )
        .into());
    }

    let result = sqlx::query(
        r#"
        UPDATE invitations
        SET status = 'revoked', updated_at = now()
        WHERE id = $1 AND workspace_id = $2 AND status = 'pending'
        "#,
    )
    .bind(invitation_id)
    .bind(workspace_id)
    .execute(pool)
    .await?;
    if result.rows_affected() == 0 {
        return Err(DomainError::NotFound("pending invitation not found".into()).into());
    }
    Ok(())
}

pub async fn transfer_workspace_ownership(
    pool: &PgPool,
    caller_user_id: Uuid,
    workspace_id: Uuid,
    target_user_id: Uuid,
) -> Result<WorkspaceSummary, PersistenceError> {
    let Some((kind, role)) = get_active_membership(pool, workspace_id, caller_user_id).await?
    else {
        return Err(DomainError::Forbidden("not an active workspace member".into()).into());
    };
    if !role.can_transfer_ownership(kind) {
        return Err(DomainError::Forbidden(
            "only the workspace owner can transfer ownership".into(),
        )
        .into());
    }
    if target_user_id == caller_user_id {
        return Err(DomainError::Validation("you already own this workspace".into()).into());
    }

    let target = get_active_membership(pool, workspace_id, target_user_id).await?;
    if target.is_none() {
        return Err(DomainError::NotFound("target member not found".into()).into());
    }

    let mut tx = pool.begin().await?;

    sqlx::query(
        r#"
        UPDATE workspace_members
        SET role = 'owner',
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(target_user_id)
    .execute(&mut *tx)
    .await?;

    sqlx::query(
        r#"
        UPDATE workspace_members
        SET role = 'admin',
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL
        "#,
    )
    .bind(workspace_id)
    .bind(caller_user_id)
    .execute(&mut *tx)
    .await?;

    let row = sqlx::query_as::<
        _,
        (
            Uuid,
            String,
            String,
            String,
            Uuid,
            i64,
            i64,
            OffsetDateTime,
            OffsetDateTime,
        ),
    >(
        r#"
        UPDATE workspaces
        SET owner_user_id = $2,
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1 AND deleted_at IS NULL
        RETURNING id, kind, name, icon_key, owner_user_id, version, server_seq, created_at, updated_at
        "#,
    )
    .bind(workspace_id)
    .bind(target_user_id)
    .fetch_optional(&mut *tx)
    .await?;

    tx.commit().await?;

    let Some((
        id,
        kind,
        name,
        icon_key,
        owner_user_id,
        version,
        server_seq,
        created_at,
        updated_at,
    )) = row
    else {
        return Err(DomainError::NotFound("workspace not found".into()).into());
    };

    Ok(WorkspaceSummary {
        id,
        kind: WorkspaceKind::from_db(&kind)?,
        name,
        icon_key,
        owner_user_id,
        my_role: WorkspaceRole::Admin,
        version,
        server_seq,
        created_at,
        updated_at,
    })
}
