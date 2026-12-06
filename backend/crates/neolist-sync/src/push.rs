use chrono::{DateTime, Utc};
use neolist_domain::{
    validate_list_item_label, validate_list_title, validate_task_notes, validate_task_title,
    validate_workspace_name, ListItem, ListKind, SyncConflict, SyncEntityType, SyncOpResult,
    SyncOpResultStatus, SyncOpType, SyncOperationInput, Task, TaskList, TaskPriority, TaskStatus,
    Workspace, WorkspaceKind,
};
use neolist_persistence::workspace_repo::get_active_membership;
use serde::Deserialize;
use serde_json::Value;
use sqlx::{PgPool, Postgres, Transaction};
use uuid::Uuid;

#[derive(Debug, Clone)]
pub struct PushBatchResponse {
    pub results: Vec<SyncOpResult>,
    pub latest_server_seq: i64,
}

pub async fn process_push_batch(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
    operations: Vec<SyncOperationInput>,
) -> Result<PushBatchResponse, sqlx::Error> {
    let mut results = Vec::with_capacity(operations.len());
    let mut latest_server_seq: i64 = 0;

    for op in operations {
        let res = process_single_op(pool, user_id, device_id, op).await?;
        if let Some(seq) = res.server_seq {
            latest_server_seq = latest_server_seq.max(seq);
        }
        results.push(res);
    }

    if latest_server_seq == 0 {
        latest_server_seq = sqlx::query_scalar::<_, i64>(
            "SELECT COALESCE((SELECT last_value FROM sync_global_seq), 0)",
        )
        .fetch_one(pool)
        .await
        .unwrap_or(0);
    }

    Ok(PushBatchResponse {
        results,
        latest_server_seq,
    })
}

async fn process_single_op(
    pool: &PgPool,
    user_id: Uuid,
    device_id: Uuid,
    op: SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    // 1. Check idempotency ledger first
    if let Some(cached) = sqlx::query_scalar::<_, Value>(
        r#"
        SELECT response_json
        FROM sync_operation_ledger
        WHERE workspace_id = $1 AND operation_id = $2
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .fetch_optional(pool)
    .await?
    {
        if let Ok(parsed) = serde_json::from_value::<SyncOpResult>(cached) {
            return Ok(parsed);
        }
    }

    // 2. Verify active workspace membership + write role
    let membership = match get_active_membership(pool, op.workspace_id, user_id).await {
        Ok(m) => m,
        Err(e) => {
            return Ok(rejected(op.operation_id, "INTERNAL_ERROR", e.to_string()));
        }
    };

    let Some((_, role)) = membership else {
        return Ok(rejected(
            op.operation_id,
            "WORKSPACE_ACCESS_REVOKED",
            "you are not an active member of this workspace",
        ));
    };

    if !role.can_write_items() {
        return Ok(rejected(
            op.operation_id,
            "INSUFFICIENT_ROLE",
            "your role in this workspace is read-only",
        ));
    }

    // 3. Apply operation atomically with ledger entry
    let mut tx = pool.begin().await?;

    // Re-check ledger inside tx to avoid race on concurrent identical retries
    if let Some(cached) = sqlx::query_scalar::<_, Value>(
        r#"
        SELECT response_json
        FROM sync_operation_ledger
        WHERE workspace_id = $1 AND operation_id = $2
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .fetch_optional(&mut *tx)
    .await?
    {
        if let Ok(parsed) = serde_json::from_value::<SyncOpResult>(cached) {
            tx.commit().await?;
            return Ok(parsed);
        }
    }

    let result = match op.entity_type {
        SyncEntityType::Task => apply_task_op(&mut tx, user_id, &op).await?,
        SyncEntityType::List => apply_list_op(&mut tx, user_id, &op).await?,
        SyncEntityType::ListItem => apply_list_item_op(&mut tx, user_id, &op).await?,
        SyncEntityType::Workspace => apply_workspace_op(&mut tx, &op).await?,
    };

    let response_json = serde_json::to_value(&result).unwrap_or(Value::Null);
    sqlx::query(
        r#"
        INSERT INTO sync_operation_ledger (
            workspace_id, operation_id, user_id, device_id, entity_type, entity_id,
            op_type, result_status, resulting_version, resulting_server_seq, response_json
        )
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
        ON CONFLICT (workspace_id, operation_id) DO NOTHING
        "#,
    )
    .bind(op.workspace_id)
    .bind(op.operation_id)
    .bind(user_id)
    .bind(device_id)
    .bind(op.entity_type.as_str())
    .bind(op.entity_id)
    .bind(op.op_type.as_str())
    .bind(result.status.as_str())
    .bind(result.entity_version)
    .bind(result.server_seq)
    .bind(response_json)
    .execute(&mut *tx)
    .await?;

    tx.commit().await?;
    Ok(result)
}

#[derive(Debug, Deserialize)]
struct TaskPayload {
    title: Option<String>,
    notes: Option<String>,
    status: Option<String>,
    priority: Option<String>,
    due_at: Option<Option<DateTime<Utc>>>,
    assigned_to_user_id: Option<Option<Uuid>>,
    position: Option<f64>,
}

async fn apply_task_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: TaskPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    if let Some(Some(assignee)) = payload.assigned_to_user_id {
        let is_member = sqlx::query_scalar::<_, i64>(
            r#"
            SELECT 1::bigint FROM workspace_members
            WHERE workspace_id = $1 AND user_id = $2 AND status = 'active' AND deleted_at IS NULL
            "#,
        )
        .bind(op.workspace_id)
        .bind(assignee)
        .fetch_optional(&mut **tx)
        .await?
        .is_some();
        if !is_member {
            return Ok(rejected(
                op.operation_id,
                "INVALID_ASSIGNEE",
                "assigned user is not an active member of this workspace",
            ));
        }
    }

    match op.op_type {
        SyncOpType::Create => {
            let raw_title = payload.title.as_deref().unwrap_or("");
            let title = match validate_task_title(raw_title) {
                Ok(t) => t,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let notes = match validate_task_notes(payload.notes.as_deref().unwrap_or("")) {
                Ok(n) => n,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let status = match TaskStatus::from_str(payload.status.as_deref().unwrap_or("open")) {
                Ok(s) => s,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let priority =
                match TaskPriority::from_str(payload.priority.as_deref().unwrap_or("none")) {
                    Ok(p) => p,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                };
            let due_at = payload.due_at.flatten();
            let assigned_to = payload.assigned_to_user_id.flatten();
            let position = payload.position.unwrap_or(0.0);
            let (completed_at, completed_by) = if status == TaskStatus::Completed {
                (Some(Utc::now()), Some(user_id))
            } else {
                (None, None)
            };

            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO tasks (
                    id, workspace_id, created_by_user_id, assigned_to_user_id, updated_by_user_id,
                    title, notes, status, priority, due_at, completed_at, completed_by_user_id, position
                )
                VALUES ($1, $2, $3, $4, $3, $5, $6, $7, $8, $9, $10, $11, $12)
                ON CONFLICT (id) DO NOTHING
                RETURNING version, server_seq
                "#,
            )
            .bind(op.entity_id)
            .bind(op.workspace_id)
            .bind(user_id)
            .bind(assigned_to)
            .bind(&title)
            .bind(&notes)
            .bind(status.as_str())
            .bind(priority.as_str())
            .bind(due_at)
            .bind(completed_at)
            .bind(completed_by)
            .bind(position)
            .fetch_optional(&mut **tx)
            .await?;

            if let Some((version, seq)) = inserted {
                Ok(applied(op.operation_id, version, seq))
            } else {
                let Some(existing) = fetch_task(tx, op.workspace_id, op.entity_id).await? else {
                    return Ok(rejected(
                        op.operation_id,
                        "ENTITY_ID_CONFLICT",
                        "entity id already exists in another workspace",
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
            let Some(current) = fetch_task_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "task not found"));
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
                Some(ref t) => match validate_task_title(t) {
                    Ok(v) => v,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.title.clone(),
            };
            let new_notes = match payload.notes {
                Some(ref n) => match validate_task_notes(n) {
                    Ok(v) => v,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.notes.clone(),
            };
            let new_status = match payload.status {
                Some(ref s) => match TaskStatus::from_str(s) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.status.clone(),
            };
            let new_priority = match payload.priority {
                Some(ref p) => match TaskPriority::from_str(p) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.priority.clone(),
            };
            let new_due_at = payload.due_at.unwrap_or(current.due_at);
            let new_assigned = payload
                .assigned_to_user_id
                .unwrap_or(current.assigned_to_user_id);
            let new_position = payload.position.unwrap_or(current.position);
            let (completed_at, completed_by) = if new_status == "completed" {
                (
                    current.completed_at.or_else(|| Some(Utc::now())),
                    current.completed_by_user_id.or(Some(user_id)),
                )
            } else {
                (None, None)
            };

            let updated = fetch_updated_task(
                tx,
                op.entity_id,
                user_id,
                new_assigned,
                &new_title,
                &new_notes,
                &new_status,
                &new_priority,
                new_due_at,
                completed_at,
                completed_by,
                new_position,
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
            let Some(current) = fetch_task_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "task not found"));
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
                UPDATE tasks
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
    }
}

#[derive(Debug, Deserialize)]
struct ListPayload {
    title: Option<String>,
    kind: Option<String>,
    color_key: Option<String>,
    archived_at: Option<Option<DateTime<Utc>>>,
}

async fn apply_list_op(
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
            let kind = match ListKind::from_str(payload.kind.as_deref().unwrap_or("checklist")) {
                Ok(k) => k,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let color_key = payload
                .color_key
                .as_deref()
                .unwrap_or("emerald")
                .trim()
                .to_string();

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
                Some(ref k) => match ListKind::from_str(k) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.kind.clone(),
            };
            let new_color = payload
                .color_key
                .unwrap_or_else(|| current.color_key.clone());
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
    }
}

#[derive(Debug, Deserialize)]
struct ListItemPayload {
    list_id: Option<Uuid>,
    label: Option<String>,
    quantity_text: Option<Option<String>>,
    category: Option<Option<String>>,
    is_checked: Option<bool>,
    position: Option<f64>,
}

async fn apply_list_item_op(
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
                (Some(Utc::now()), Some(user_id))
            } else {
                (None, None)
            };
            let quantity_text = payload.quantity_text.flatten();
            let category = payload.category.flatten();
            let position = payload.position.unwrap_or(0.0);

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
            let new_cat = payload.category.unwrap_or(current.category.clone());
            let new_checked = payload.is_checked.unwrap_or(current.is_checked);
            let new_pos = payload.position.unwrap_or(current.position);
            let (checked_at, checked_by) = if new_checked {
                (
                    current.checked_at.or_else(|| Some(Utc::now())),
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
    }
}

#[derive(Debug, Deserialize)]
struct WorkspacePayload {
    name: Option<String>,
    icon_key: Option<String>,
}

async fn apply_workspace_op(
    tx: &mut Transaction<'_, Postgres>,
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

// --- SQL fetch/update helpers ---

async fn fetch_task(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Task>, sqlx::Error> {
    let row = sqlx::query_as::<_, TaskRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, assigned_to_user_id, updated_by_user_id,
               title, notes, status, priority, due_at, completed_at, completed_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at
        FROM tasks WHERE id = $1 AND workspace_id = $2
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

async fn fetch_task_for_update(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Task>, sqlx::Error> {
    let row = sqlx::query_as::<_, TaskRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, assigned_to_user_id, updated_by_user_id,
               title, notes, status, priority, due_at, completed_at, completed_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at
        FROM tasks WHERE id = $1 AND workspace_id = $2 FOR UPDATE
        "#,
    )
    .bind(id)
    .bind(workspace_id)
    .fetch_optional(&mut **tx)
    .await?;
    Ok(row.map(Into::into))
}

#[allow(clippy::too_many_arguments)]
async fn fetch_updated_task(
    tx: &mut Transaction<'_, Postgres>,
    id: Uuid,
    updated_by: Uuid,
    assigned_to: Option<Uuid>,
    title: &str,
    notes: &str,
    status: &str,
    priority: &str,
    due_at: Option<DateTime<Utc>>,
    completed_at: Option<DateTime<Utc>>,
    completed_by: Option<Uuid>,
    position: f64,
) -> Result<Task, sqlx::Error> {
    let row = sqlx::query_as::<_, TaskRow>(
        r#"
        UPDATE tasks
        SET updated_by_user_id = $2,
            assigned_to_user_id = $3,
            title = $4,
            notes = $5,
            status = $6,
            priority = $7,
            due_at = $8,
            completed_at = $9,
            completed_by_user_id = $10,
            position = $11,
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1
        RETURNING id, workspace_id, created_by_user_id, assigned_to_user_id, updated_by_user_id,
                  title, notes, status, priority, due_at, completed_at, completed_by_user_id,
                  position, version, server_seq, created_at, updated_at, deleted_at
        "#,
    )
    .bind(id)
    .bind(updated_by)
    .bind(assigned_to)
    .bind(title)
    .bind(notes)
    .bind(status)
    .bind(priority)
    .bind(due_at)
    .bind(completed_at)
    .bind(completed_by)
    .bind(position)
    .fetch_one(&mut **tx)
    .await?;
    Ok(row.into())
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
    archived_at: Option<DateTime<Utc>>,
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
    checked_at: Option<DateTime<Utc>>,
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

fn applied(operation_id: Uuid, entity_version: i64, server_seq: i64) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::Applied,
        entity_version: Some(entity_version),
        server_seq: Some(server_seq),
        error_code: None,
        error_message: None,
        conflict: None,
    }
}

fn conflict_resolved(
    operation_id: Uuid,
    entity_version: i64,
    server_seq: i64,
    reason: &str,
    server_entity: Value,
) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::ConflictResolved,
        entity_version: Some(entity_version),
        server_seq: Some(server_seq),
        error_code: None,
        error_message: None,
        conflict: Some(SyncConflict {
            reason: reason.to_string(),
            server_entity,
        }),
    }
}

fn rejected(operation_id: Uuid, code: &str, msg: impl Into<String>) -> SyncOpResult {
    SyncOpResult {
        operation_id,
        status: SyncOpResultStatus::Rejected,
        entity_version: None,
        server_seq: None,
        error_code: Some(code.to_string()),
        error_message: Some(msg.into()),
        conflict: None,
    }
}

#[derive(sqlx::FromRow)]
pub(crate) struct TaskRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub assigned_to_user_id: Option<Uuid>,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub notes: String,
    pub status: String,
    pub priority: String,
    pub due_at: Option<DateTime<Utc>>,
    pub completed_at: Option<DateTime<Utc>>,
    pub completed_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
}

impl From<TaskRow> for Task {
    fn from(r: TaskRow) -> Self {
        Self {
            id: r.id,
            workspace_id: r.workspace_id,
            created_by_user_id: r.created_by_user_id,
            assigned_to_user_id: r.assigned_to_user_id,
            updated_by_user_id: r.updated_by_user_id,
            title: r.title,
            notes: r.notes,
            status: r.status,
            priority: r.priority,
            due_at: r.due_at,
            completed_at: r.completed_at,
            completed_by_user_id: r.completed_by_user_id,
            position: r.position,
            version: r.version,
            server_seq: r.server_seq,
            created_at: r.created_at,
            updated_at: r.updated_at,
            deleted_at: r.deleted_at,
        }
    }
}

#[derive(sqlx::FromRow)]
pub(crate) struct ListRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub kind: String,
    pub color_key: String,
    pub archived_at: Option<DateTime<Utc>>,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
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
    pub checked_at: Option<DateTime<Utc>>,
    pub checked_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
    pub deleted_at: Option<DateTime<Utc>>,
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
