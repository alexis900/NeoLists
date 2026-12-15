use chrono::{DateTime, Utc};
use neolist_domain::{
    validate_workspace_name, SyncOpResult, SyncOpType, SyncOperationInput, Workspace,
    WorkspaceKind, WorkspaceRole,
};
use serde::Deserialize;
use serde_json::Value;
use sqlx::{Postgres, Transaction};
use uuid::Uuid;

use super::results::{applied, conflict_resolved, rejected};

#[derive(Debug, Deserialize)]
struct WorkspacePayload {
    name: Option<String>,
    icon_key: Option<String>,
}

pub(super) async fn apply_workspace_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    role: WorkspaceRole,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    if op.op_type != SyncOpType::Update || op.entity_id != op.workspace_id {
        return Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OPERATION",
            "workspace creation and deletion must use workspace API endpoints",
        ));
    }
    let payload: WorkspacePayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    let current = sqlx::query_as::<
        _,
        (Uuid, String, String, String, Uuid, i64, i64, DateTime<Utc>, DateTime<Utc>, Option<DateTime<Utc>>),
    >(
        r#"
        SELECT id, kind, name, icon_key, owner_user_id, version, server_seq, created_at, updated_at, deleted_at
        FROM workspaces WHERE id = $1 FOR UPDATE
        "#,
    )
    .bind(op.workspace_id)
    .fetch_optional(&mut **tx)
    .await?;

    let Some((
        id,
        kind_str,
        old_name,
        old_icon,
        owner_user_id,
        old_ver,
        old_seq,
        created_at,
        updated_at,
        deleted_at,
    )) = current
    else {
        return Ok(rejected(
            op.operation_id,
            "NOT_FOUND",
            "workspace not found",
        ));
    };
    if deleted_at.is_some() {
        let ws = Workspace {
            id,
            kind: WorkspaceKind::from_db(&kind_str).unwrap_or(WorkspaceKind::Shared),
            name: old_name,
            icon_key: old_icon,
            owner_user_id,
            version: old_ver,
            server_seq: old_seq,
            created_at,
            updated_at,
            deleted_at,
        };
        return Ok(conflict_resolved(
            op.operation_id,
            old_ver,
            old_seq,
            "deleted_wins",
            serde_json::to_value(ws).unwrap_or(Value::Null),
        ));
    }

    let new_name = match payload.name {
        Some(ref n) => match validate_workspace_name(n) {
            Ok(v) => v,
            Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
        },
        None => old_name,
    };
    let new_icon = payload.icon_key.unwrap_or(old_icon);
    if new_icon.is_empty()
        || new_icon.chars().count() > 40
        || new_icon
            .chars()
            .any(|c| c.is_control() || c.is_whitespace())
    {
        return Ok(rejected(
            op.operation_id,
            "VALIDATION_ERROR",
            "icon_key is invalid",
        ));
    }

    let kind = WorkspaceKind::from_db(&kind_str).unwrap_or(WorkspaceKind::Shared);
    if user_id != owner_user_id && !role.can_manage_workspace(kind) {
        return Ok(rejected(
            op.operation_id,
            "INSUFFICIENT_ROLE",
            "only owners/admins can edit the workspace",
        ));
    }

    let (ver, seq) = sqlx::query_as::<_, (i64, i64)>(
        r#"
        UPDATE workspaces
        SET name = $2, icon_key = $3, version = version + 1,
            server_seq = nextval('sync_global_seq'), updated_at = now()
        WHERE id = $1
        RETURNING version, server_seq
        "#,
    )
    .bind(op.workspace_id)
    .bind(&new_name)
    .bind(&new_icon)
    .fetch_one(&mut **tx)
    .await?;

    Ok(applied(op.operation_id, ver, seq))
}
