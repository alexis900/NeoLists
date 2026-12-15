use neolist_domain::{
    HabitReminder, Label, SyncChanges, SyncPullResponse, Workspace, WorkspaceKind, WorkspaceMember,
    WorkspaceRole,
};
use sqlx::PgPool;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::push::{LabelRow, ListItemRow, ListRow, TaskRow};

pub async fn pull_deltas(
    pool: &PgPool,
    user_id: Uuid,
    cursor: i64,
    limit: i64,
    reset: bool,
) -> Result<SyncPullResponse, sqlx::Error> {
    let clamped_limit = limit.clamp(1, 500);

    // Old tombstones were purged, so a client behind the floor cannot rebuild
    // the state from deltas and has to resynchronise. A client that has just
    // wiped its copy asks once with `reset` to start over from zero.
    let floor = crate::compaction::compacted_server_seq(pool).await?;
    if !reset && cursor < floor {
        return Ok(SyncPullResponse {
            cursor,
            next_cursor: floor,
            has_more: false,
            full_resync_required: true,
            revoked_workspace_ids: Vec::new(),
            changes: SyncChanges::default(),
        });
    }

    let active_workspace_ids = sqlx::query_scalar::<_, Uuid>(
        r#"
        SELECT wm.workspace_id
        FROM workspace_members wm
        JOIN workspaces w ON w.id = wm.workspace_id
        WHERE wm.user_id = $1
          AND wm.status = 'active'
          AND wm.deleted_at IS NULL
          AND w.deleted_at IS NULL
        "#,
    )
    .bind(user_id)
    .fetch_all(pool)
    .await?;

    // Compute a gap-free window_max_seq across every visible synced table
    // (including revoked memberships) so pagination never skips active changes.
    let window_seqs = sqlx::query_scalar::<_, i64>(
        r#"
        SELECT server_seq FROM (
            SELECT server_seq FROM workspaces WHERE id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM workspace_members WHERE workspace_id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM workspace_members
            WHERE user_id = $4 AND status <> 'active' AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM tasks WHERE workspace_id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM lists WHERE workspace_id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM list_items WHERE workspace_id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM labels WHERE workspace_id = ANY($1) AND server_seq > $2
            UNION ALL
            SELECT server_seq FROM habits
            WHERE workspace_id = ANY($1) AND server_seq > $2
              AND (visibility = 'shared' OR owner_user_id = $4)
            UNION ALL
            SELECT c.server_seq FROM habit_categories c
            WHERE c.workspace_id = ANY($1) AND c.server_seq > $2
              AND (
                  c.owner_user_id = $4
                  OR EXISTS (
                      SELECT 1 FROM habits h
                      WHERE h.category_id = c.id
                        AND h.workspace_id = ANY($1)
                        AND (h.visibility = 'shared' OR h.owner_user_id = $4)
                  )
              )
            UNION ALL
            SELECT server_seq FROM habit_completions
            WHERE workspace_id = ANY($1) AND server_seq > $2
              AND habit_id IN (
                  SELECT id FROM habits WHERE visibility = 'shared' OR owner_user_id = $4
              )
            UNION ALL
            SELECT r.server_seq FROM habit_reminders r
            JOIN habits h ON h.id = r.habit_id
            WHERE h.workspace_id = ANY($1) AND r.server_seq > $2 AND r.user_id = $4
        ) s
        ORDER BY server_seq ASC
        LIMIT $3
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(clamped_limit)
    .bind(user_id)
    .fetch_all(pool)
    .await?;

    let Some(&window_max_seq) = window_seqs.last() else {
        return Ok(SyncPullResponse {
            cursor,
            next_cursor: cursor,
            has_more: false,
            full_resync_required: false,
            revoked_workspace_ids: Vec::new(),
            changes: SyncChanges::default(),
        });
    };

    let revoked_rows = sqlx::query_as::<_, (Uuid, i64)>(
        r#"
        SELECT workspace_id, server_seq
        FROM workspace_members
        WHERE user_id = $1
          AND status <> 'active'
          AND server_seq > $2
          AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(user_id)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?;
    let mut revoked_workspace_ids: Vec<Uuid> = Vec::new();
    for (ws_id, _) in revoked_rows {
        if !active_workspace_ids.contains(&ws_id) && !revoked_workspace_ids.contains(&ws_id) {
            revoked_workspace_ids.push(ws_id);
        }
    }

    let has_more = window_seqs.len() as i64 == clamped_limit;
    let next_cursor = window_max_seq;

    let ws_rows = sqlx::query_as::<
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
            Option<OffsetDateTime>,
        ),
    >(
        r#"
        SELECT id, kind, name, icon_key, owner_user_id, version, server_seq, created_at, updated_at, deleted_at
        FROM workspaces
        WHERE id = ANY($1) AND server_seq > $2 AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?;

    let workspaces = ws_rows
        .into_iter()
        .map(
            |(
                id,
                kind,
                name,
                icon_key,
                owner_user_id,
                version,
                server_seq,
                created_at,
                updated_at,
                deleted_at,
            )| {
                Workspace {
                    id,
                    kind: WorkspaceKind::from_db(&kind).unwrap_or(WorkspaceKind::Shared),
                    name,
                    icon_key,
                    owner_user_id,
                    version,
                    server_seq,
                    created_at,
                    updated_at,
                    deleted_at,
                }
            },
        )
        .collect();

    let member_rows = sqlx::query_as::<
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
        WHERE wm.workspace_id = ANY($1) AND wm.server_seq > $2 AND wm.server_seq <= $3
        ORDER BY wm.server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?;

    let workspace_members = member_rows
        .into_iter()
        .map(
            |(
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
            )| WorkspaceMember {
                id,
                workspace_id,
                user_id,
                display_name,
                avatar_color,
                has_avatar,
                role: WorkspaceRole::from_db(&role).unwrap_or(WorkspaceRole::Member),
                status,
                joined_at,
                version,
                server_seq,
                updated_at,
                deleted_at,
            },
        )
        .collect();

    let task_rows = sqlx::query_as::<_, TaskRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, assigned_to_user_id, parent_task_id,
               recurrence, updated_by_user_id,
               title, notes, status, priority, due_at, completed_at, completed_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at,
               deadline_at, reminder_at, location_name, attachment_url
        FROM tasks
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?;

    let task_ids: Vec<Uuid> = task_rows.iter().map(|row| row.id).collect();
    let mut labels_by_task: std::collections::HashMap<Uuid, Vec<Uuid>> =
        std::collections::HashMap::new();
    if !task_ids.is_empty() {
        let associations = sqlx::query_as::<_, (Uuid, Uuid)>(
            "SELECT task_id, label_id FROM task_labels WHERE task_id = ANY($1)",
        )
        .bind(&task_ids)
        .fetch_all(pool)
        .await?;
        for (task_id, label_id) in associations {
            labels_by_task.entry(task_id).or_default().push(label_id);
        }
    }
    let tasks = task_rows
        .into_iter()
        .map(|row| {
            let mut task: neolist_domain::Task = row.into();
            task.label_ids = labels_by_task.remove(&task.id).unwrap_or_default();
            task
        })
        .collect();

    let labels = sqlx::query_as::<_, LabelRow>(
        r#"
        SELECT id, workspace_id, name, color_key, version, server_seq,
               created_at, updated_at, deleted_at
        FROM labels
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect::<Vec<Label>>();

    let lists = sqlx::query_as::<_, ListRow>(
        r#"
        SELECT id, workspace_id, created_by_user_id, updated_by_user_id, title, kind,
               color_key, archived_at, version, server_seq, created_at, updated_at, deleted_at
        FROM lists
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect();

    let list_items = sqlx::query_as::<_, ListItemRow>(
        r#"
        SELECT id, list_id, workspace_id, created_by_user_id, updated_by_user_id,
               label, quantity_text, category, is_checked, checked_at, checked_by_user_id,
               position, version, server_seq, created_at, updated_at, deleted_at
        FROM list_items
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect();

    let habits = sqlx::query_as::<_, crate::push::HabitRow>(
        r#"
        SELECT id, workspace_id, owner_user_id, category_id, name, description, icon_key,
               color_key, kind, unit, target, goal_scope, frequency, days_of_week,
               times_per_period, interval_days, starts_on, ends_on, status, visibility, version,
               server_seq, created_at, updated_at, deleted_at
        FROM habits
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
          AND (visibility = 'shared' OR owner_user_id = $4)
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .bind(user_id)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect();

    let habit_reminders = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            i16,
            i16,
            Option<Vec<i16>>,
            bool,
            OffsetDateTime,
            Option<OffsetDateTime>,
            i64,
        ),
    >(
        r#"
        SELECT r.habit_id, r.user_id, r.hour, r.minute, r.days, r.enabled, r.updated_at,
               r.deleted_at, r.server_seq
        FROM habit_reminders r
        JOIN habits h ON h.id = r.habit_id
        WHERE h.workspace_id = ANY($1) AND r.server_seq > $2 AND r.server_seq <= $3
          AND r.user_id = $4
        ORDER BY r.server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .bind(user_id)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(
        |(habit_id, user_id, hour, minute, days, enabled, updated_at, deleted_at, server_seq)| {
            HabitReminder {
                habit_id,
                user_id,
                hour,
                minute,
                days: days.unwrap_or_default(),
                enabled,
                updated_at,
                deleted_at,
                server_seq,
            }
        },
    )
    .collect();

    let habit_categories = sqlx::query_as::<_, crate::push::CategoryRow>(
        r#"
        SELECT id, workspace_id, owner_user_id, name, color_key, created_at, updated_at,
               deleted_at, server_seq
        FROM habit_categories c
        WHERE c.workspace_id = ANY($1) AND c.server_seq > $2 AND c.server_seq <= $3
          AND (
              c.owner_user_id = $4
              OR EXISTS (
                  SELECT 1 FROM habits h
                  WHERE h.category_id = c.id
                    AND h.workspace_id = ANY($1)
                    AND (h.visibility = 'shared' OR h.owner_user_id = $4)
              )
          )
        ORDER BY c.server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .bind(user_id)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect();

    let habit_completions = sqlx::query_as::<_, crate::push::CompletionRow>(
        r#"
        SELECT id, habit_id, workspace_id, user_id, completed_on, timezone, amount, note,
               created_at, updated_at, deleted_at, server_seq
        FROM habit_completions
        WHERE workspace_id = ANY($1) AND server_seq > $2 AND server_seq <= $3
          AND habit_id IN (
              SELECT id FROM habits WHERE visibility = 'shared' OR owner_user_id = $4
          )
        ORDER BY server_seq ASC
        "#,
    )
    .bind(&active_workspace_ids)
    .bind(cursor)
    .bind(window_max_seq)
    .bind(user_id)
    .fetch_all(pool)
    .await?
    .into_iter()
    .map(Into::into)
    .collect();

    Ok(SyncPullResponse {
        cursor,
        next_cursor,
        has_more,
        full_resync_required: false,
        revoked_workspace_ids,
        changes: SyncChanges {
            workspaces,
            workspace_members,
            tasks,
            lists,
            list_items,
            labels,
            habits,
            habit_categories,
            habit_completions,
            habit_reminders,
        },
    })
}
