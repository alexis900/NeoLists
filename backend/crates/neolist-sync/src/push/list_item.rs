use neolist_domain::{
    validate_list_item_label, ListItem, SyncOpResult, SyncOpType, SyncOperationInput,
};
use serde::Deserialize;
use serde_json::Value;
use sqlx::{Postgres, Transaction};
use time::OffsetDateTime;
use uuid::Uuid;

use super::results::{applied, conflict_resolved, rejected};

#[derive(Debug, Deserialize)]
struct ListItemPayload {
    list_id: Option<Uuid>,
    label: Option<String>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    quantity_text: Option<Option<String>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    category: Option<Option<String>>,
    is_checked: Option<bool>,
    position: Option<f64>,
}

fn validate_optional_text(value: Option<&str>, max: usize, field: &str) -> Result<(), String> {
    if let Some(value) = value {
        if value.chars().count() > max || value.chars().any(char::is_control) {
            return Err(format!(
                "{field} must be at most {max} printable characters"
            ));
        }
    }
    Ok(())
}

pub(super) async fn apply_list_item_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: ListItemPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    match op.op_type {
        SyncOpType::Create => {
            let Some(list_id) = payload.list_id else {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "list_id is required for list_item creation",
                ));
            };
            // Cross-entity security check: parent list MUST belong to same workspace_id
            let parent_exists = sqlx::query_scalar::<_, i64>(
                r#"
                SELECT 1::bigint FROM lists
                WHERE id = $1 AND workspace_id = $2 AND deleted_at IS NULL
                "#,
            )
            .bind(list_id)
            .bind(op.workspace_id)
            .fetch_optional(&mut **tx)
            .await?
            .is_some();

            if !parent_exists {
                return Ok(rejected(
                    op.operation_id,
                    "LIST_NOT_FOUND",
                    "parent list does not exist in this workspace",
                ));
            }

            let label = match validate_list_item_label(payload.label.as_deref().unwrap_or("")) {
                Ok(l) => l,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let is_checked = payload.is_checked.unwrap_or(false);
            let (checked_at, checked_by) = if is_checked {
                (Some(OffsetDateTime::now_utc()), Some(user_id))
            } else {
                (None, None)
            };
            let quantity_text = payload.quantity_text.flatten();
            if let Err(message) =
                validate_optional_text(quantity_text.as_deref(), 40, "quantity_text")
            {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            let category = payload.category.flatten();
            if let Err(message) = validate_optional_text(category.as_deref(), 60, "category") {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            let position = payload.position.unwrap_or(0.0);
            if !position.is_finite() {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "position must be finite",
                ));
            }

            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO list_items (
                    id, list_id, workspace_id, created_by_user_id, updated_by_user_id,
                    label, quantity_text, category, is_checked, checked_at, checked_by_user_id, position
                )
                VALUES ($1, $2, $3, $4, $4, $5, $6, $7, $8, $9, $10, $11)
                ON CONFLICT (id) DO NOTHING
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(list_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(&label)
            .bind(&quantity_text)
            .bind(&category)
            .bind(is_checked)
            .bind(checked_at)
            .bind(checked_by)
            .bind(position)
            .fetch_optional(&mut **tx)
            .await?;

            if let Some((version, seq)) = inserted {
                Ok(applied(op.operation_id, version, seq))
            } else {
                let Some(existing) = fetch_list_item(tx, op.workspace_id, op.entity_id).await?
                else {
                    return Ok(rejected(
                        op.operation_id,
                        "ENTITY_ID_CONFLICT",
                        "list_item id exists in another workspace",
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
            let Some(current) =
                fetch_list_item_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "list_item not found",
                ));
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
            let new_label = match payload.label {
                Some(ref l) => match validate_list_item_label(l) {
                    Ok(v) => v,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.label.clone(),
            };
            let new_qty = payload
                .quantity_text
                .unwrap_or(current.quantity_text.clone());
            if let Err(message) = validate_optional_text(new_qty.as_deref(), 40, "quantity_text") {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            let new_cat = payload.category.unwrap_or(current.category.clone());
            if let Err(message) = validate_optional_text(new_cat.as_deref(), 60, "category") {
                return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
            }
            let new_checked = payload.is_checked.unwrap_or(current.is_checked);
            let new_pos = payload.position.unwrap_or(current.position);
            if !new_pos.is_finite() {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "position must be finite",
                ));
            }
            let (checked_at, checked_by) = if new_checked {
                (
                    current
                        .checked_at
                        .or_else(|| Some(OffsetDateTime::now_utc())),
                    current.checked_by_user_id.or(Some(user_id)),
                )
            } else {
                (None, None)
            };

            let updated = fetch_updated_list_item(
                tx,
                op.entity_id,
                user_id,
                &new_label,
                new_qty.as_deref(),
                new_cat.as_deref(),
                new_checked,
                checked_at,
                checked_by,
                new_pos,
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
            let Some(current) =
                fetch_list_item_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(
                    op.operation_id,
                    "NOT_FOUND",
                    "list_item not found",
                ));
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
                UPDATE list_items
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

async fn fetch_list_item(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<ListItem>, sqlx::Error> {
    let row = sqlx::query_as::<_, ListItemRow>(
        r#"
        SELECT id, list_id, workspace_id, created_by_user_id, updated_by_user_id,
               label, quantity_text, category, is_checked, checked_at, checked_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at
        FROM list_items WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

async fn fetch_list_item_for_update(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<ListItem>, sqlx::Error> {
    let row = sqlx::query_as::<_, ListItemRow>(
        r#"
        SELECT id, list_id, workspace_id, created_by_user_id, updated_by_user_id,
               label, quantity_text, category, is_checked, checked_at, checked_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at
        FROM list_items WHERE id = $1 AND workspace_id = $2 FOR UPDATE
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[allow(clippy::too_many_arguments)]
async fn fetch_updated_list_item(
    tx: &mut Transaction<'_, Postgres>,
    id: Uuid,
    updated_by: Uuid,
    label: &str,
    quantity_text: Option<&str>,
    category: Option<&str>,
    is_checked: bool,
    checked_at: Option<OffsetDateTime>,
    checked_by: Option<Uuid>,
    position: f64,
) -> Result<ListItem, sqlx::Error> {
    let row = sqlx::query_as::<_, ListItemRow>(
        r#"
        UPDATE list_items
        SET updated_by_user_id = $2,
            label = $3,
            quantity_text = $4,
            category = $5,
            is_checked = $6,
            checked_at = $7,
            checked_by_user_id = $8,
            position = $9,
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1
        RETURNING id, list_id, workspace_id, created_by_user_id, updated_by_user_id,
                  label, quantity_text, category, is_checked, checked_at, checked_by_user_id,
                  position, version, server_seq, created_at, updated_at, deleted_at
        "#,
    )
    .bind(id)
    .bind(updated_by)
    .bind(label)
    .bind(quantity_text)
    .bind(category)
    .bind(is_checked)
    .bind(checked_at)
    .bind(checked_by)
    .bind(position)
    .fetch_one(&mut **tx)
    .await?;
    Ok(row.into())
}

#[derive(sqlx::FromRow)]
pub(crate) struct ListItemRow {
    pub id: Uuid,
    pub list_id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub updated_by_user_id: Uuid,
    pub label: String,
    pub quantity_text: Option<String>,
    pub category: Option<String>,
    pub is_checked: bool,
    pub checked_at: Option<OffsetDateTime>,
    pub checked_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
}

impl From<ListItemRow> for ListItem {
    fn from(r: ListItemRow) -> Self {
        Self {
            id: r.id,
            list_id: r.list_id,
            workspace_id: r.workspace_id,
            created_by_user_id: r.created_by_user_id,
            updated_by_user_id: r.updated_by_user_id,
            label: r.label,
            quantity_text: r.quantity_text,
            category: r.category,
            is_checked: r.is_checked,
            checked_at: r.checked_at,
            checked_by_user_id: r.checked_by_user_id,
            position: r.position,
            version: r.version,
            server_seq: r.server_seq,
            created_at: r.created_at,
            updated_at: r.updated_at,
            deleted_at: r.deleted_at,
        }
    }
}
