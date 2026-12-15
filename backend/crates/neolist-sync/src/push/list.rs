use neolist_domain::{
    validate_list_title, ListKind, SyncOpResult, SyncOpType, SyncOperationInput, TaskList,
};
use serde::Deserialize;
use serde_json::Value;
use sqlx::{Postgres, Transaction};
use time::OffsetDateTime;
use uuid::Uuid;

use super::results::{applied, conflict_resolved, rejected};

#[derive(Debug, Deserialize)]
struct ListPayload {
    title: Option<String>,
    kind: Option<String>,
    color_key: Option<String>,
    #[serde(
        default,
        deserialize_with = "super::deserialize_double_option_timestamp"
    )]
    archived_at: Option<Option<OffsetDateTime>>,
}

fn validate_color_key(value: &str) -> Result<String, &'static str> {
    let value = value.trim();
    if value.is_empty()
        || value.chars().count() > 40
        || value.chars().any(|c| c.is_control() || c.is_whitespace())
    {
        return Err("color_key is invalid");
    }
    Ok(value.to_string())
}

pub(super) async fn apply_list_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: ListPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    match op.op_type {
        SyncOpType::Create => {
            let title = match validate_list_title(payload.title.as_deref().unwrap_or("")) {
                Ok(t) => t,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let kind = match ListKind::from_wire(payload.kind.as_deref().unwrap_or("checklist")) {
                Ok(k) => k,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let color_key =
                match validate_color_key(payload.color_key.as_deref().unwrap_or("emerald")) {
                    Ok(value) => value,
                    Err(message) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message))
                    }
                };

            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO lists (id, workspace_id, created_by_user_id, updated_by_user_id, title, kind, color_key)
                VALUES ($1, $2, $3, $3, $4, $5, $6)
                ON CONFLICT (id) DO NOTHING
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(&title)
            .bind(kind.as_str())
            .bind(&color_key)
            .fetch_optional(&mut **tx)
            .await?;

            if let Some((version, seq)) = inserted {
                Ok(applied(op.operation_id, version, seq))
            } else {
                let Some(existing) = fetch_list(tx, op.workspace_id, op.entity_id).await? else {
                    return Ok(rejected(
                        op.operation_id,
                        "ENTITY_ID_CONFLICT",
                        "list id exists in another workspace",
                    ));
                };
                Ok(conflict_resolved(
                    op.operation_id,
                    existing.version,
                    existing.server_seq,
                    "entity_already_exists",
                    serde_json::to_value(existing).unwrap_or(Value::Null),
                ))
            }
        }
        SyncOpType::Update => {
            let Some(current) = fetch_list_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "list not found"));
            };
            if current.deleted_at.is_some() {
                return Ok(conflict_resolved(
                    op.operation_id,
                    current.version,
                    current.server_seq,
                    "deleted_wins",
                    serde_json::to_value(current).unwrap_or(Value::Null),
                ));
            }
            let new_title = match payload.title {
                Some(ref t) => match validate_list_title(t) {
                    Ok(v) => v,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.title.clone(),
            };
            let new_kind = match payload.kind {
                Some(ref k) => match ListKind::from_wire(k) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.kind.clone(),
            };
            let new_color = match validate_color_key(
                payload
                    .color_key
                    .as_deref()
                    .unwrap_or(current.color_key.as_str()),
            ) {
                Ok(value) => value,
                Err(message) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message)),
            };
            let new_archived = payload.archived_at.unwrap_or(current.archived_at);

            let updated = fetch_updated_list(
                tx,
                op.entity_id,
                user_id,
                &new_title,
                &new_kind,
                &new_color,
                new_archived,
            )
            .await?;

            if op.base_version.is_some_and(|bv| bv < current.version) {
                Ok(conflict_resolved(
                    op.operation_id,
                    updated.version,
                    updated.server_seq,
                    "merged_stale_base_version",
                    serde_json::to_value(updated).unwrap_or(Value::Null),
                ))
            } else {
                Ok(applied(
                    op.operation_id,
                    updated.version,
                    updated.server_seq,
                ))
            }
        }
        SyncOpType::Delete => {
            let Some(current) = fetch_list_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "list not found"));
            };
            if current.deleted_at.is_some() {
                return Ok(applied(
                    op.operation_id,
                    current.version,
                    current.server_seq,
                ));
            }
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE lists
                SET deleted_at = now(),
                    updated_by_user_id = $2,
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE id = $1
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(user_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OPERATION",
            "restore is only supported for tasks",
        )),
    }
}

async fn fetch_list(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<TaskList>, sqlx::Error> {
    let row = sqlx::query_as::<_, ListRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, updated_by_user_id, title, kind,
               color_key, archived_at, version, server_seq, created_at, updated_at, deleted_at
        FROM lists WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

async fn fetch_list_for_update(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<TaskList>, sqlx::Error> {
    let row = sqlx::query_as::<_, ListRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, updated_by_user_id, title, kind,
               color_key, archived_at, version, server_seq, created_at, updated_at, deleted_at
        FROM lists WHERE id = $1 AND workspace_id = $2 FOR UPDATE
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

async fn fetch_updated_list(
    tx: &mut Transaction<'_, Postgres>,
    id: Uuid,
    updated_by: Uuid,
    title: &str,
    kind: &str,
    color_key: &str,
    archived_at: Option<OffsetDateTime>,
) -> Result<TaskList, sqlx::Error> {
    let row = sqlx::query_as::<_, ListRow>(
        r#"
        UPDATE lists
        SET updated_by_user_id = $2,
            title = $3,
            kind = $4,
            color_key = $5,
            archived_at = $6,
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1
        RETURNING id, workspace_id, created_by_user_id, updated_by_user_id, title, kind,
                  color_key, archived_at, version, server_seq, created_at, updated_at, deleted_at
        "#,
    )
    .bind(id)
    .bind(updated_by)
    .bind(title)
    .bind(kind)
    .bind(color_key)
    .bind(archived_at)
    .fetch_one(&mut **tx)
    .await?;
    Ok(row.into())
}

#[derive(Debug, Clone, sqlx::FromRow)]
pub(crate) struct ListRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub kind: String,
    pub color_key: String,
    pub archived_at: Option<OffsetDateTime>,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
}

impl From<ListRow> for TaskList {
    fn from(r: ListRow) -> Self {
        Self {
            id: r.id,
            workspace_id: r.workspace_id,
            created_by_user_id: r.created_by_user_id,
            updated_by_user_id: r.updated_by_user_id,
            title: r.title,
            kind: r.kind,
            color_key: r.color_key,
            archived_at: r.archived_at,
            version: r.version,
            server_seq: r.server_seq,
            created_at: r.created_at,
            updated_at: r.updated_at,
            deleted_at: r.deleted_at,
        }
    }
}
