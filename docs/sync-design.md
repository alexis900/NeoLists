# NeoList — Synchronization Engine Design

## 1. Requirements Addressed

- Immediate offline creation, editing, and deletion of tasks, lists, and list items.
- Idempotent push retries under flaky mobile networks.
- Conflict detection and predictable resolution for concurrent couple edits.
- Clear sync status visibility in the Android UI (`Synced`, `Syncing…`, `Pending (N)`, `Offline`, `Attention needed`).
- Workspace revocation consistency (removing a partner purges cached shared data).

---

## 2. Client-Side Transactional Outbox

Every local mutation on Android runs inside a single Room `@Transaction`:

1. **Mutate local projection table** (`tasks`, `lists`, `list_items`):
   - `CREATE`: Insert row with client-generated **UUIDv7** `id`, `version = 0`, `local_sync_state = PENDING_CREATE`.
   - `UPDATE`: Update only modified fields on row, set `local_sync_state = PENDING_UPDATE` (or keep `PENDING_CREATE` if not yet pushed!).
   - `DELETE`: Set `deleted_at = now()`, `local_sync_state = PENDING_DELETE`. *(If the row was `PENDING_CREATE` and never reached the server, simply delete the row and cancel its pending `CREATE` outbox entry!)*
2. **Append/Coalesce into `sync_operations`:**
   - Insert `SyncOperationEntity` with `operation_id = UUIDv7`, `base_version = row.version`, and **only the changed fields** in `payload_json` (partial patch for `UPDATE`, full initial state for `CREATE`).
   - *Coalescing optimization (optional in M1, safe when `status = PENDING`):* Multiple offline edits to the same `PENDING_CREATE` task before going online can merge into the single pending `CREATE` payload, or send sequentially with independent `operation_id`s. Sending sequentially in M1 is simpler and easier to audit; we can coalesce rapid slider/typing updates with a 500ms debounce in UI.

---

## 3. Server-Side Processing & Ordering

### 3.1 Monotonic `server_seq`
- PostgreSQL owns a single sequence `sync_global_seq`.
- Every accepted write increments `server_seq = nextval('sync_global_seq')` and `version = version + 1`.
- **Why server sequence instead of client timestamps?** Mobile clocks can be skewed by minutes or hours. Server receipt order provides a strict total order per entity and across a user's workspaces.

### 3.2 Idempotency Ledger
Inside the database transaction for each operation in `POST /v1/sync/push`:
1. Check `sync_operation_ledger` for `(workspace_id, operation_id)`.
2. If found: return the stored `response_json` immediately (`status = applied` or whatever original outcome was) **without re-applying the mutation**.
3. If not found:
   - Verify caller is an `active` member of `workspace_id` with write role (`owner | admin | member`).
   - Apply mutation + conflict check.
   - Insert into `sync_operation_ledger`.
   - Commit.

---

## 4. Conflict Detection & Resolution Policy

Conflicts happen when Partner A and Partner B modify the **same entity** while at least one was offline, so Partner B sends `base_version = 4` when the server is already at `version = 5`.

### 4.1 Resolution Rules by Entity & Operation

| Scenario | Policy | Rationale |
|---|---|---|
| **Simultaneous `CREATE` of different items** | No conflict (UUIDv7 primary keys) | Both items appear cleanly in shared list/task view. |
| **Different fields updated on same `Task`** (e.g., Partner A sets `due_at`, Partner B sets `assigned_to_user_id`) | **Field-level merge** (non-conflicting patch!) | Because client sends partial field patches, server applies Partner B's changed fields onto current `version = 5` -> `version = 6`, returning `status = conflict_resolved` + merged entity. |
| **Same scalar field updated on `Task`** (`status`, `priority`, `due_at`) | **Server-receipt LWW** (latest push wins) | Deterministic; toggling completion twice resolves cleanly to the latest user intent. |
| **Same text field (`title` / `notes`) updated concurrently** (`base_version < current.version` and field already modified since `base_version`) | **LWW on server + Non-destructive Conflict Copy / Banner** | Server accepts incoming `title`/`notes` (or keeps newer) and returns `conflict.previous_value` in `SyncResult`; Android stores a `SyncConflict` notice so no typed grocery note or long text is silently lost! |
| **`ListItem.is_checked` toggled concurrently** | **Server-receipt LWW** | Checking off milk in a shopping list is idempotent/boolean; latest action wins cleanly. |
| **Update vs. Soft-Delete (`deleted_at != NULL`)** | **Delete wins by default** (unless the client sends an explicit `restore` op) | Prevents "zombie tasks" reappearing after the partner intentionally deleted them. Rejected with `ENTITY_DELETED` / `conflict_resolved`. A `restore` clears `deleted_at` and increments the version; it does not restore subtasks. |

> **Trade-off note:** True per-field conflict tracking requires knowing *which* fields changed between `base_version` and `current_version`. In M1, if `base_version == current.version`, no conflict occurred. If `base_version < current.version`, M1 can detect version mismatch cleanly and apply partial-patch merge (overwriting only fields present in the incoming patch, while emitting a `SyncConflict` notice if `notes`/`title` were overwritten). M2+ can add an `entity_field_versions` column if finer-grained character/field history is needed.

---

## 5. Client Pull & Local Merge Rules

When `GET /v1/sync/pull` returns updated entities:
1. Run inside a single Room `@Transaction`:
   - For each remote entity `(entity_type, entity_id)`:
     - Check if `sync_operations` has any `pending` / `in_flight` ops for `(entity_type, entity_id)`.
     - **If NO pending local ops:** Upsert remote row (or soft-delete if `deleted_at != null`) with `local_sync_state = SYNCED`.
     - **If YES pending local ops:** Do **not** overwrite the user's unpushed local edits yet! Wait until the next `push` completes and resolves against the server's latest version.
   - For any `revoked_workspace_ids` (or `workspace_members` rows where `user_id == self` and `status != 'active'`):
     - Immediately delete all local tasks, lists, list items, and pending outbox ops for that `workspace_id` and surface a non-intrusive toast/banner.
   - Persist `next_cursor` in `sync_state`.
2. If `has_more == true`, loop immediately until `has_more == false`.

---

## 6. Retry, Backoff & Sync Status UX

- **Triggers:**
  1. App foregrounded (`ProcessLifecycleOwner`).
  2. Local mutation committed (debounced 500ms so rapid item checks batch into 1 push).
  3. Manual pull-to-refresh.
  4. WorkManager periodic sync (every 15–30 minutes when connected + battery not low).
- **Retry Policy:**
  - Network/5xx errors: WorkManager `BackoffPolicy.EXPONENTIAL` starting at 10s (capped at 15 min); `retry_count` incremented on outbox rows.
  - `401 Unauthorized`: OkHttp `Authenticator` refreshes JWT once under a `Mutex`; if refresh fails (`401`/`403`), pause sync and prompt re-login **without wiping local offline data** (unless user explicitly switches account!).
  - Permanent `4xx` operation rejection: Mark op `failed_permanent` (do not block subsequent valid ops in the queue!) and surface in Sync Diagnostics / Alert.
- **Sync Status Visibility:**
  - Exposed as `Flow<SyncSummary>` (`Synced`, `Syncing`, `PendingChanges(count)`, `Offline(pendingCount)`, `AuthExpired`, `Error`).
  - Rendered as a compact, calm status pill in the top app bar (only emphasized when offline with pending edits or when attention is needed).
