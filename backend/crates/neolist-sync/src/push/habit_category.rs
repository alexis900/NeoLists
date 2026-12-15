use chrono::{DateTime, Utc};
use neolist_domain::{HabitCategory, SyncOpResult, SyncOpType, SyncOperationInput};
use serde::Deserialize;
use sqlx::{Postgres, Transaction};
use uuid::Uuid;

use super::results::{applied, rejected};

#[derive(Debug, Deserialize)]
struct CategoryPayload {
    name: Option<String>,
    color_key: Option<String>,
}

/// Categories belong to the person who created them (or the workspace), and
/// only that owner can rename or remove them.
pub(super) async fn apply_habit_category_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: CategoryPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(payload) => payload,
        Err(error) => {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                error.to_string(),
            ))
        }
    };
    if let Some(color) = payload.color_key.as_deref() {
        if color.is_empty()
            || color.chars().count() > 40
            || color.chars().any(|c| c.is_control() || c.is_whitespace())
        {
            return Ok(rejected(
                op.operation_id,
                "VALIDATION_ERROR",
                "color_key is invalid",
            ));
        }
    }

    match op.op_type {
        SyncOpType::Create => {
            let Some(name) = payload.name.as_deref().map(str::trim) else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "name is required for a category",
                ));
            };
            if name.is_empty() || name.chars().count() > 40 {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "name must have between 1 and 40 characters",
                ));
            }
            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO habit_categories (id, workspace_id, owner_user_id, name, color_key)
                VALUES ($1, $2, $3, $4, $5)
                ON CONFLICT (id) DO NOTHING
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(name)
            .bind(payload.color_key.as_deref().unwrap_or("emerald"))
            .fetch_optional(&mut **tx)
            .await?;
            match inserted {
                Some((version, seq)) => Ok(applied(op.operation_id, version, seq)),
                None => Ok(rejected(
                    op.operation_id,
                    "ALREADY_EXISTS",
                    "category already exists",
                )),
            }
        }
        SyncOpType::Update => {
            let Some(current) = fetch_category(tx, op.workspace_id, op.entity_id).await? else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "category not found"));
            };
            if current.deleted_at.is_some() {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "category is deleted",
                ));
            }
            if current.owner_user_id != user_id {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the owner can change a category",
                ));
            }
            if let Some(name) = payload.name.as_deref() {
                let trimmed = name.trim();
                if trimmed.is_empty() || trimmed.chars().count() > 40 {
                    return Ok(rejected(
                        op.operation_id,
                        "VALIDATION_ERROR",
                        "name must have between 1 and 40 characters",
                    ));
                }
            }
            let updated = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_categories
                SET name = COALESCE($2, name),
                    color_key = COALESCE($3, color_key),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $4
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(payload.name.as_deref().map(str::trim))
            .bind(payload.color_key.as_deref())
            .bind(op.workspace_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, updated.0, updated.1))
        }
        SyncOpType::Delete => {
            let Some(current) = fetch_category(tx, op.workspace_id, op.entity_id).await? else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "category not found"));
            };
            if current.owner_user_id != user_id {
                return Ok(rejected(
                    op.operation_id,
                    "FORBIDDEN",
                    "only the owner can delete a category",
                ));
            }
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE habit_categories
                SET deleted_at = now(),
                    updated_at = now(),
                    server_seq = nextval('sync_global_seq')
                WHERE id = $1 AND workspace_id = $2
                RETURNING 1::bigint AS version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .fetch_one(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Restore => Ok(rejected(
            op.operation_id,
            "UNSUPPORTED_OP",
            "categories are not restored",
        )),
    }
}

async fn fetch_category(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<HabitCategory>, sqlx::Error> {
    let row = sqlx::query_as::<_, CategoryRow>(
        r#"
        SELECT id, workspace_id, owner_user_id, name, color_key, created_at, updated_at,
               deleted_at, server_seq
        FROM habit_categories WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[derive(sqlx::FromRow)]
pub(crate) struct CategoryRow {
    pub id: Uuid,
    pub workspace_id: Option<Uuid>,
    pub owner_user_id: Uuid,
    pub name: String,
    pub color_key: String,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
    pub server_seq: i64,
}

impl From<CategoryRow> for HabitCategory {
    fn from(row: CategoryRow) -> Self {
        Self {
            id: row.id,
            workspace_id: row.workspace_id,
            owner_user_id: row.owner_user_id,
            name: row.name,
            color_key: row.color_key,
            created_at: row.created_at,
            updated_at: row.updated_at,
            deleted_at: row.deleted_at,
            server_seq: row.server_seq,
        }
    }
}
