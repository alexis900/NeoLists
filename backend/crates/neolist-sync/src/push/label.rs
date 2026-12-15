use neolist_domain::{validate_label_name, Label, SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use serde_json::Value;
use sqlx::{Postgres, Transaction};
use time::OffsetDateTime;
use uuid::Uuid;

use super::results::{applied, conflict_resolved, rejected};

#[derive(Debug, Deserialize)]
struct LabelPayload {
    name: Option<String>,
    color_key: Option<String>,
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

pub(super) async fn apply_label_op(
    tx: &mut Transaction<'_, Postgres>,
    _user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: LabelPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    match op.op_type {
        SyncOpType::Create => {
            let name = match validate_label_name(payload.name.as_deref().unwrap_or("")) {
                Ok(n) => n,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let color_key =
                match validate_color_key(payload.color_key.as_deref().unwrap_or("emerald")) {
                    Ok(value) => value,
                    Err(message) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message))
                    }
                };
            if label_name_taken(tx, op.workspace_id, &name, None).await? {
                return Ok(rejected(
                    op.operation_id,
                    "DUPLICATE_LABEL_NAME",
                    "a label with that name already exists in this workspace",
                ));
            }
            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO labels (id, workspace_id, name, color_key)
                VALUES ($1, $2, $3, $4)
                ON CONFLICT DO NOTHING
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(&name)
            .bind(&color_key)
            .fetch_optional(&mut **tx)
            .await?;
            if let Some((version, seq)) = inserted {
                Ok(applied(op.operation_id, version, seq))
            } else {
                let Some(existing) = fetch_label(tx, op.workspace_id, op.entity_id).await? else {
                    return Ok(rejected(
                        op.operation_id,
                        "DUPLICATE_LABEL_NAME",
                        "a label with that name already exists in this workspace",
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
            let Some(current) = fetch_label_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "label not found"));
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
            let new_name = match payload.name {
                Some(ref n) => match validate_label_name(n) {
                    Ok(v) => v,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.name.clone(),
            };
            if label_name_taken(tx, op.workspace_id, &new_name, Some(current.id)).await? {
                return Ok(rejected(
                    op.operation_id,
                    "DUPLICATE_LABEL_NAME",
                    "a label with that name already exists in this workspace",
                ));
            }
            let new_color = match validate_color_key(
                payload
                    .color_key
                    .as_deref()
                    .unwrap_or(current.color_key.as_str()),
            ) {
                Ok(value) => value,
                Err(message) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message)),
            };
            let row = sqlx::query_as::<_, LabelRow>(
                r#"
                UPDATE labels
                SET name = $3,
                    color_key = $4,
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE id = $1 AND workspace_id = $2
                RETURNING id, workspace_id, name, color_key, version, server_seq,
                          created_at, updated_at, deleted_at
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(&new_name)
            .bind(&new_color)
            .fetch_one(&mut **tx)
            .await?;
            let updated: Label = row.into();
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
            let Some(current) = fetch_label_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "label not found"));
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
                UPDATE labels
                SET deleted_at = now(),
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE id = $1
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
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

async fn label_name_taken(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    name: &str,
    exclude_id: Option<Uuid>,
) -> Result<bool, sqlx::Error> {
    let count: i64 = sqlx::query_scalar(
        r#"
        SELECT count(*) FROM labels
        WHERE workspace_id = $1
          AND lower(name) = lower($2)
          AND deleted_at IS NULL
          AND ($3::uuid IS NULL OR id <> $3)
        "#,
    )
    .bind(workspace_id)
    .bind(name)
    .bind(exclude_id)
    .fetch_one(&mut **tx)
    .await?;
    Ok(count > 0)
}

async fn fetch_label(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Label>, sqlx::Error> {
    let row = sqlx::query_as::<_, LabelRow>(
        r#"
        SELECT id, workspace_id, name, color_key, version, server_seq,
               created_at, updated_at, deleted_at
        FROM labels WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

async fn fetch_label_for_update(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Label>, sqlx::Error> {
    let row = sqlx::query_as::<_, LabelRow>(
        r#"
        SELECT id, workspace_id, name, color_key, version, server_seq,
               created_at, updated_at, deleted_at
        FROM labels WHERE id = $1 AND workspace_id = $2 FOR UPDATE
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[derive(sqlx::FromRow)]
pub(crate) struct LabelRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub name: String,
    pub color_key: String,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
}

impl From<LabelRow> for Label {
    fn from(r: LabelRow) -> Self {
        Self {
            id: r.id,
            workspace_id: r.workspace_id,
            name: r.name,
            color_key: r.color_key,
            version: r.version,
            server_seq: r.server_seq,
            created_at: r.created_at,
            updated_at: r.updated_at,
            deleted_at: r.deleted_at,
        }
    }
}
