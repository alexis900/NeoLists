use neolist_domain::{
    validate_task_attachment, validate_task_location, validate_task_notes, validate_task_title,
    SyncOpResult, SyncOpType, SyncOperationInput, Task, TaskPriority, TaskStatus,
};
use serde::Deserialize;
use serde_json::Value;
use sqlx::{Postgres, Transaction};
use time::OffsetDateTime;
use uuid::Uuid;

use super::results::{applied, conflict_resolved, rejected};

#[derive(Debug, Deserialize)]
struct TaskPayload {
    title: Option<String>,
    notes: Option<String>,
    status: Option<String>,
    priority: Option<String>,
    #[serde(
        default,
        deserialize_with = "super::deserialize_double_option_timestamp"
    )]
    due_at: Option<Option<OffsetDateTime>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    assigned_to_user_id: Option<Option<Uuid>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    parent_task_id: Option<Option<Uuid>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    recurrence: Option<Option<String>>,
    position: Option<f64>,
    label_ids: Option<Vec<Uuid>>,
    #[serde(
        default,
        deserialize_with = "super::deserialize_double_option_timestamp"
    )]
    deadline_at: Option<Option<OffsetDateTime>>,
    #[serde(
        default,
        deserialize_with = "super::deserialize_double_option_timestamp"
    )]
    reminder_at: Option<Option<OffsetDateTime>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    location_name: Option<Option<String>>,
    #[serde(default, deserialize_with = "super::deserialize_double_option")]
    attachment_url: Option<Option<String>>,
}

pub(super) async fn apply_task_op(
    tx: &mut Transaction<'_, Postgres>,
    user_id: Uuid,
    op: &SyncOperationInput,
) -> Result<SyncOpResult, sqlx::Error> {
    let payload: TaskPayload = match serde_json::from_value(op.payload.clone()) {
        Ok(p) => p,
        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
    };

    let validated_location = match payload.location_name.as_ref() {
        Some(Some(raw)) => match validate_task_location(raw) {
            Ok(value) => Some(value),
            Err(error) => {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    error.to_string(),
                ))
            }
        },
        Some(None) => Some(None),
        None => None,
    };
    let validated_attachment = match payload.attachment_url.as_ref() {
        Some(Some(raw)) => match validate_task_attachment(raw) {
            Ok(value) => Some(value),
            Err(error) => {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    error.to_string(),
                ))
            }
        },
        Some(None) => Some(None),
        None => None,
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
            let status = match TaskStatus::from_wire(payload.status.as_deref().unwrap_or("open")) {
                Ok(s) => s,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string())),
            };
            let priority =
                match TaskPriority::from_wire(payload.priority.as_deref().unwrap_or("none")) {
                    Ok(p) => p,
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                };
            let due_at = payload.due_at.flatten();
            let deadline_at = payload.deadline_at.flatten();
            let reminder_at = payload.reminder_at.flatten();
            let location_name = validated_location.flatten();
            let attachment_url = validated_attachment.flatten();
            let assigned_to = payload.assigned_to_user_id.flatten();
            let parent_task_id = payload.parent_task_id.flatten();
            let position = payload.position.unwrap_or(0.0);
            if let Some(parent_id) = parent_task_id {
                if let Err((code, message)) =
                    validate_parent_task(tx, op.workspace_id, op.entity_id, parent_id).await?
                {
                    return Ok(rejected(op.operation_id, code, message));
                }
            }
            let recurrence = match parse_recurrence(payload.recurrence.flatten().as_deref()) {
                Ok(r) => r,
                Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e)),
            };
            if recurrence.is_some() && due_at.is_none() {
                return Ok(rejected(
                    op.operation_id,
                    "VALIDATION_ERROR",
                    "recurring tasks need a due date",
                ));
            }
            if let Some(label_ids) = payload.label_ids.as_deref() {
                if let Err(message) = validate_task_labels(tx, op.workspace_id, label_ids).await? {
                    return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
                }
            }
            let (completed_at, completed_by) = if status == TaskStatus::Completed {
                (Some(OffsetDateTime::now_utc()), Some(user_id))
            } else {
                (None, None)
            };
            let inserted = sqlx::query_as::<_, (i64, i64)>(
                r#"
                INSERT INTO tasks (
                    id, workspace_id, created_by_user_id, assigned_to_user_id, updated_by_user_id,
                    title, notes, status, priority, due_at, completed_at, completed_by_user_id,
                    position, parent_task_id, recurrence, deadline_at, reminder_at,
                    location_name, attachment_url
                )
                VALUES ($1, $2, $3, $4, $3, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16,
                        $17, $18)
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
            .bind(parent_task_id)
            .bind(recurrence.as_deref())
            .bind(deadline_at)
            .bind(reminder_at)
            .bind(location_name.as_deref())
            .bind(attachment_url.as_deref())
            .fetch_optional(&mut **tx)
            .await?;

            if let Some((version, seq)) = inserted {
                if let Some(label_ids) = payload.label_ids.as_deref() {
                    if let Err(message) =
                        apply_task_labels(tx, op.workspace_id, op.entity_id, label_ids).await?
                    {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
                    }
                }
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
                Some(ref s) => match TaskStatus::from_wire(s) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.status.clone(),
            };
            let new_priority = match payload.priority {
                Some(ref p) => match TaskPriority::from_wire(p) {
                    Ok(v) => v.as_str().to_string(),
                    Err(e) => {
                        return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e.to_string()))
                    }
                },
                None => current.priority.clone(),
            };
            let new_due_at = payload.due_at.unwrap_or(current.due_at);
            let new_deadline_at = payload.deadline_at.unwrap_or(current.deadline_at);
            let new_reminder_at = payload.reminder_at.unwrap_or(current.reminder_at);
            let new_location_name = validated_location.unwrap_or(current.location_name);
            let new_attachment_url = validated_attachment.unwrap_or(current.attachment_url);
            let new_assigned = payload
                .assigned_to_user_id
                .unwrap_or(current.assigned_to_user_id);
            let new_position = payload.position.unwrap_or(current.position);
            let new_parent = payload.parent_task_id.unwrap_or(current.parent_task_id);
            if new_parent != current.parent_task_id {
                if let Some(parent_id) = new_parent {
                    if let Err((code, message)) =
                        validate_parent_task(tx, op.workspace_id, current.id, parent_id).await?
                    {
                        return Ok(rejected(op.operation_id, code, message));
                    }
                }
            }
            let new_recurrence = match payload.recurrence {
                Some(value) => {
                    let parsed = match parse_recurrence(value.as_deref()) {
                        Ok(v) => v,
                        Err(e) => return Ok(rejected(op.operation_id, "VALIDATION_ERROR", e)),
                    };
                    if parsed.is_some() && new_due_at.is_none() {
                        return Ok(rejected(
                            op.operation_id,
                            "VALIDATION_ERROR",
                            "recurring tasks need a due date",
                        ));
                    }
                    parsed
                }
                None => current.recurrence.clone(),
            };
            let new_recurrence = if new_due_at.is_none() {
                None
            } else {
                new_recurrence
            };
            if let Some(label_ids) = payload.label_ids.as_deref() {
                if let Err(message) = validate_task_labels(tx, op.workspace_id, label_ids).await? {
                    return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
                }
            }
            let (completed_at, completed_by) = if new_status == "completed" {
                (
                    current
                        .completed_at
                        .or_else(|| Some(OffsetDateTime::now_utc())),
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
                new_parent,
                new_recurrence.as_deref(),
                new_position,
                new_deadline_at,
                new_reminder_at,
                new_location_name.as_deref(),
                new_attachment_url.as_deref(),
            )
            .await?;

            if let Some(label_ids) = payload.label_ids.as_deref() {
                if let Err(message) =
                    apply_task_labels(tx, op.workspace_id, op.entity_id, label_ids).await?
                {
                    return Ok(rejected(op.operation_id, "VALIDATION_ERROR", message));
                }
            }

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
            // Deleting a parent removes its subtasks too, so clients learn about it on pull.
            sqlx::query(
                r#"
                UPDATE tasks
                SET deleted_at = now(),
                    updated_by_user_id = $2,
                    version = version + 1,
                    server_seq = nextval('sync_global_seq'),
                    updated_at = now()
                WHERE parent_task_id = $1 AND workspace_id = $3 AND deleted_at IS NULL
                "#,
            )
            .bind(op.entity_id)
            .bind(user_id)
            .bind(op.workspace_id)
            .execute(&mut **tx)
            .await?;
            Ok(applied(op.operation_id, version, seq))
        }
        SyncOpType::Restore => {
            let Some(current) = fetch_task_for_update(tx, op.workspace_id, op.entity_id).await?
            else {
                return Ok(rejected(op.operation_id, "NOT_FOUND", "task not found"));
            };
            if current.deleted_at.is_none() {
                return Ok(applied(
                    op.operation_id,
                    current.version,
                    current.server_seq,
                ));
            }
            let (version, seq) = sqlx::query_as::<_, (i64, i64)>(
                r#"
                UPDATE tasks
                SET deleted_at = NULL,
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

fn parse_recurrence(value: Option<&str>) -> Result<Option<String>, String> {
    match value.map(str::trim) {
        None | Some("") | Some("none") => Ok(None),
        Some(v @ ("daily" | "weekdays" | "weekly" | "monthly" | "yearly")) => {
            Ok(Some(v.to_string()))
        }
        Some(_) => {
            Err("recurrence must be one of daily, weekdays, weekly, monthly, yearly".to_string())
        }
    }
}

async fn validate_parent_task(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    task_id: Uuid,
    parent_id: Uuid,
) -> Result<Result<(), (&'static str, &'static str)>, sqlx::Error> {
    if parent_id == task_id {
        return Ok(Err(("VALIDATION_ERROR", "a task cannot be its own parent")));
    }
    let Some(parent) = fetch_task(tx, workspace_id, parent_id).await? else {
        return Ok(Err((
            "VALIDATION_ERROR",
            "parent task not found in this workspace",
        )));
    };
    if parent.deleted_at.is_some() {
        return Ok(Err(("VALIDATION_ERROR", "parent task is deleted")));
    }
    if parent.parent_task_id.is_some() {
        return Ok(Err((
            "VALIDATION_ERROR",
            "subtasks cannot be nested more than one level",
        )));
    }
    let children: i64 = sqlx::query_scalar(
        "SELECT count(*) FROM tasks
          WHERE parent_task_id = $1 AND workspace_id = $2 AND deleted_at IS NULL",
    )
    .bind(task_id)
    .bind(workspace_id)
    .fetch_one(&mut **tx)
    .await?;
    if children > 0 {
        return Ok(Err((
            "VALIDATION_ERROR",
            "a task with subtasks cannot become a subtask",
        )));
    }
    Ok(Ok(()))
}

async fn validate_task_labels(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    label_ids: &[Uuid],
) -> Result<Result<(), String>, sqlx::Error> {
    let unique: Vec<Uuid> = label_ids
        .iter()
        .copied()
        .collect::<std::collections::HashSet<_>>()
        .into_iter()
        .collect();
    if unique.is_empty() {
        return Ok(Ok(()));
    }
    let valid: i64 = sqlx::query_scalar(
        "SELECT count(*) FROM labels
          WHERE id = ANY($1) AND workspace_id = $2 AND deleted_at IS NULL",
    )
    .bind(&unique)
    .bind(workspace_id)
    .fetch_one(&mut **tx)
    .await?;
    if valid != unique.len() as i64 {
        return Ok(Err("unknown or deleted label".into()));
    }
    Ok(Ok(()))
}

async fn apply_task_labels(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    task_id: Uuid,
    label_ids: &[Uuid],
) -> Result<Result<(), String>, sqlx::Error> {
    if let Err(message) = validate_task_labels(tx, workspace_id, label_ids).await? {
        return Ok(Err(message));
    }
    let unique: Vec<Uuid> = label_ids
        .iter()
        .copied()
        .collect::<std::collections::HashSet<_>>()
        .into_iter()
        .collect();
    sqlx::query("DELETE FROM task_labels WHERE task_id = $1")
        .bind(task_id)
        .execute(&mut **tx)
        .await?;
    for label_id in &unique {
        sqlx::query(
            "INSERT INTO task_labels (task_id, label_id, workspace_id)
             VALUES ($1, $2, $3)
             ON CONFLICT DO NOTHING",
        )
        .bind(task_id)
        .bind(label_id)
        .bind(workspace_id)
        .execute(&mut **tx)
        .await?;
    }
    Ok(Ok(()))
}

async fn fetch_task(
    tx: &mut Transaction<'_, Postgres>,
    workspace_id: Uuid,
    id: Uuid,
) -> Result<Option<Task>, sqlx::Error> {
    let row = sqlx::query_as::<_, TaskRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, assigned_to_user_id, parent_task_id, recurrence, updated_by_user_id,
               title, notes, status, priority, due_at, completed_at, completed_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at,
               deadline_at, reminder_at, location_name, attachment_url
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
        SELECT id, workspace_id, created_by_user_id, assigned_to_user_id, parent_task_id, recurrence, updated_by_user_id,
               title, notes, status, priority, due_at, completed_at, completed_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at,
               deadline_at, reminder_at, location_name, attachment_url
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
    due_at: Option<OffsetDateTime>,
    completed_at: Option<OffsetDateTime>,
    completed_by: Option<Uuid>,
    parent_task_id: Option<Uuid>,
    recurrence: Option<&str>,
    position: f64,
    deadline_at: Option<OffsetDateTime>,
    reminder_at: Option<OffsetDateTime>,
    location_name: Option<&str>,
    attachment_url: Option<&str>,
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
            parent_task_id = $11,
            recurrence = $12,
            position = $13,
            deadline_at = $14,
            reminder_at = $15,
            location_name = $16,
            attachment_url = $17,
            version = version + 1,
            server_seq = nextval('sync_global_seq'),
            updated_at = now()
        WHERE id = $1
        RETURNING id, workspace_id, created_by_user_id, assigned_to_user_id, parent_task_id,
                  recurrence, updated_by_user_id, title, notes, status, priority, due_at,
                  completed_at, completed_by_user_id, position, version, server_seq, created_at,
                  updated_at, deleted_at, deadline_at, reminder_at, location_name,
                  attachment_url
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
    .bind(parent_task_id)
    .bind(recurrence)
    .bind(position)
    .bind(deadline_at)
    .bind(reminder_at)
    .bind(location_name)
    .bind(attachment_url)
    .fetch_one(&mut **tx)
    .await?;
    Ok(row.into())
}

#[derive(sqlx::FromRow)]
pub(crate) struct TaskRow {
    pub id: Uuid,
    pub workspace_id: Uuid,
    pub created_by_user_id: Uuid,
    pub assigned_to_user_id: Option<Uuid>,
    pub parent_task_id: Option<Uuid>,
    pub recurrence: Option<String>,
    pub updated_by_user_id: Uuid,
    pub title: String,
    pub notes: String,
    pub status: String,
    pub priority: String,
    pub due_at: Option<OffsetDateTime>,
    pub completed_at: Option<OffsetDateTime>,
    pub completed_by_user_id: Option<Uuid>,
    pub position: f64,
    pub version: i64,
    pub server_seq: i64,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
    pub deadline_at: Option<OffsetDateTime>,
    pub reminder_at: Option<OffsetDateTime>,
    pub location_name: Option<String>,
    pub attachment_url: Option<String>,
}

impl From<TaskRow> for Task {
    fn from(r: TaskRow) -> Self {
        Self {
            id: r.id,
            workspace_id: r.workspace_id,
            created_by_user_id: r.created_by_user_id,
            assigned_to_user_id: r.assigned_to_user_id,
            parent_task_id: r.parent_task_id,
            recurrence: r.recurrence,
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
            label_ids: Vec::new(),
            deadline_at: r.deadline_at,
            reminder_at: r.reminder_at,
            location_name: r.location_name,
            attachment_url: r.attachment_url,
        }
    }
}
