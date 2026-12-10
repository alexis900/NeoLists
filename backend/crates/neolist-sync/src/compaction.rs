//! Purge of old sync tombstones.
//!
//! A tombstone is a soft-deleted row kept so the rest of the devices can learn
//! that something disappeared. Keeping them forever grows the database, so they
//! are removed after a retention window. The highest purged `server_seq` is
//! stored as a floor: a client that has not pulled past that point can no
//! longer receive a complete delta and must resynchronise.

use sqlx::PgPool;

/// What a compaction run removed and where the new floor sits.
#[derive(Debug, Default, Clone, Copy)]
pub struct CompactionReport {
    pub tasks: u64,
    pub lists: u64,
    pub list_items: u64,
    pub labels: u64,
    pub memberships: u64,
    pub workspaces: u64,
    pub ledger_operations: u64,
    pub compacted_server_seq: i64,
}

impl CompactionReport {
    pub fn removed_anything(&self) -> bool {
        self.tasks
            + self.lists
            + self.list_items
            + self.labels
            + self.memberships
            + self.workspaces
            + self.ledger_operations
            > 0
    }
}

/// Current floor; pulling from an older cursor requires a full resync.
pub async fn compacted_server_seq(pool: &PgPool) -> Result<i64, sqlx::Error> {
    sqlx::query_scalar("SELECT compacted_server_seq FROM sync_compaction WHERE id = 1")
        .fetch_one(pool)
        .await
}

/// Removes tombstones older than `retention_days` and lowers the floor.
///
/// Workspaces are deleted last: their children cascade, which is exactly what a
/// workspace that has been gone for the whole retention window should do.
pub async fn compact_tombstones(
    pool: &PgPool,
    retention_days: i64,
) -> Result<CompactionReport, sqlx::Error> {
    let retention = retention_days.clamp(1, 3650) as i32;
    let mut tx = pool.begin().await?;

    let purged: Option<i64> = sqlx::query_scalar(
        r#"
        SELECT max(server_seq)
        FROM (
            SELECT server_seq FROM tasks             WHERE deleted_at < now() - make_interval(days => $1)
            UNION ALL
            SELECT server_seq FROM list_items        WHERE deleted_at < now() - make_interval(days => $1)
            UNION ALL
            SELECT server_seq FROM lists             WHERE deleted_at < now() - make_interval(days => $1)
            UNION ALL
            SELECT server_seq FROM labels            WHERE deleted_at < now() - make_interval(days => $1)
            UNION ALL
            SELECT server_seq FROM workspace_members WHERE deleted_at < now() - make_interval(days => $1)
            UNION ALL
            SELECT server_seq FROM workspaces        WHERE deleted_at < now() - make_interval(days => $1)
        ) purged
        "#,
    )
    .bind(retention)
    .fetch_one(&mut *tx)
    .await?;

    let tasks =
        sqlx::query("DELETE FROM tasks WHERE deleted_at < now() - make_interval(days => $1)")
            .bind(retention)
            .execute(&mut *tx)
            .await?
            .rows_affected();

    let list_items =
        sqlx::query("DELETE FROM list_items WHERE deleted_at < now() - make_interval(days => $1)")
            .bind(retention)
            .execute(&mut *tx)
            .await?
            .rows_affected();

    let lists =
        sqlx::query("DELETE FROM lists WHERE deleted_at < now() - make_interval(days => $1)")
            .bind(retention)
            .execute(&mut *tx)
            .await?
            .rows_affected();

    let labels =
        sqlx::query("DELETE FROM labels WHERE deleted_at < now() - make_interval(days => $1)")
            .bind(retention)
            .execute(&mut *tx)
            .await?
            .rows_affected();

    let memberships = sqlx::query(
        "DELETE FROM workspace_members WHERE deleted_at < now() - make_interval(days => $1)",
    )
    .bind(retention)
    .execute(&mut *tx)
    .await?
    .rows_affected();

    let workspaces =
        sqlx::query("DELETE FROM workspaces WHERE deleted_at < now() - make_interval(days => $1)")
            .bind(retention)
            .execute(&mut *tx)
            .await?
            .rows_affected();

    // Idempotency keys only matter while a client could still retry the same
    // operation, which is well inside the retention window.
    let ledger_operations = sqlx::query(
        "DELETE FROM sync_operation_ledger WHERE processed_at < now() - make_interval(days => $1)",
    )
    .bind(retention)
    .execute(&mut *tx)
    .await?
    .rows_affected();

    let compacted_server_seq = match purged {
        Some(seq) => {
            sqlx::query(
                r#"
                UPDATE sync_compaction
                   SET compacted_server_seq = GREATEST(compacted_server_seq, $1),
                       compacted_at = now()
                 WHERE id = 1
                "#,
            )
            .bind(seq)
            .execute(&mut *tx)
            .await?;
            seq
        }
        None => {
            sqlx::query_scalar("SELECT compacted_server_seq FROM sync_compaction WHERE id = 1")
                .fetch_one(&mut *tx)
                .await?
        }
    };

    tx.commit().await?;

    Ok(CompactionReport {
        tasks,
        lists,
        list_items,
        labels,
        memberships,
        workspaces,
        ledger_operations,
        compacted_server_seq,
    })
}
