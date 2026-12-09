# NeoList — API Contract (`v1`)

- **Base path:** `/v1`
- **Content type:** `application/json; charset=utf-8`
- **Timestamps:** RFC 3339 / ISO-8601 UTC (`2026-12-06T00:00:00Z`)
- **Identifiers:** UUIDv7 strings
- **Auth header:** `Authorization: Bearer <access_token_jwt>`

## 1. Standard Error Envelope

```json
{
  "error": {
    "code": "WORKSPACE_ACCESS_REVOKED",
    "message": "You are no longer an active member of this workspace.",
    "details": { "workspace_id": "0193..." },
    "request_id": "req_0193..."
  }
}
```

Standard HTTP status codes: `400` validation, `401` invalid/expired token, `403` forbidden/revoked, `404` not found (avoid leaking existence of non-member resources by returning `403`/`404` consistently), `409` state conflict, `429` rate limited.

---

## 2. Authentication & Session Endpoints (NeoID-Independent)

### `POST /v1/auth/register`
Creates a `User`, `AuthIdentity(local_password)`, default `Personal` workspace, `Device`, and initial `RefreshSession`.
- **Request:**
  ```json
  {
    "email": "alex@example.com",
    "password": "correct-horse-battery-staple",
    "display_name": "Alex",
    "device": { "id": "0193...", "name": "Pixel 8", "platform": "android", "app_version": "0.1.0" }
  }
  ```
- **Response (`201 Created`):**
  ```json
  {
    "user": { "id": "0193...", "email": "alex@example.com", "display_name": "Alex", "avatar_color": "emerald" },
    "tokens": { "access_token": "eyJ...", "expires_in": 900, "refresh_token": "nlt_rt_..." }
  }
  ```

### `POST /v1/auth/login`
Authenticates via `IdentityProvider` (`local_password` in M1; extensible to `oidc_neoid` exchange in M3).
- **Request:** `{ "email": "...", "password": "...", "device": { ... } }`
- **Response (`200 OK`):** Same shape as `register`.

### `POST /v1/auth/refresh`
Rotates the opaque refresh token (detecting reuse across token families).
- **Request:** `{ "refresh_token": "nlt_rt_...", "device_id": "0193..." }`
- **Response (`200 OK`):** New `{ "access_token", "expires_in", "refresh_token" }`.

### `POST /v1/auth/logout` *(Authenticated)*
Revokes current device's active refresh session(s).
- **Request:** `{ "device_id": "0193..." }`
- **Response (`204 No Content`)**

### `GET /v1/devices` & `DELETE /v1/devices/{device_id}` *(Authenticated)*
Lists active/recent user devices and allows revoking a lost phone's sessions immediately.

---

## 3. Workspaces, Members & Invitations

### `GET /v1/workspaces` *(Authenticated)*
Lists active workspaces (`personal` and `shared`) and the caller's role in each.

### `POST /v1/workspaces` *(Authenticated)*
Creates a new `shared` workspace (rejects creating a second `personal` workspace).
- **Request:** `{ "id": "0193...", "name": "Home", "icon_key": "home" }`
- **Response (`201 Created`):** Workspace object with `owner` membership.

### `DELETE /v1/workspaces/{workspace_id}` *(Authenticated, `owner` on `shared` only)*
Soft-deletes a shared workspace. Every membership is revoked, so each member's next pull returns the workspace in `revoked_workspace_ids` and the client purges its local copy. Pending invitations are revoked. `403` for personal workspaces or non-owners, `404` if the workspace is already gone.

### `PATCH /v1/workspaces/{workspace_id}` *(Authenticated, `owner` or `admin` on `shared` only)*
- **Request:** `{ "name": "Home", "icon_key": "home" }` (both optional, at least one)
- **Response (`200 OK`):** updated workspace summary. Bumps `server_seq`, so other members receive the change on their next pull.

### `GET /v1/workspaces/{workspace_id}/invitations` *(Authenticated, `owner` or `admin`)*
Returns pending invitations (`id`, `invited_email`, `role`, `expires_at`, `created_at`). Raw invite codes are never stored, so they cannot be shown again.

### `DELETE /v1/workspaces/{workspace_id}/invitations/{invitation_id}` *(Authenticated, `owner` or `admin`)*
Revokes a pending invitation (`204`). Unknown or already-used invitations return `404`.

### `POST /v1/workspaces/{workspace_id}/transfer` *(Authenticated, `owner`)*
- **Request:** `{ "user_id": "<active member>" }`
- **Response (`200 OK`):** updated workspace summary. The target becomes `owner`, the caller becomes `admin`, and `owner_user_id` changes. The caller must transfer ownership before leaving when they are the only owner.

### `GET /v1/workspaces/{workspace_id}/members` *(Authenticated)*
Returns active members (`user_id`, `display_name`, `avatar_color`, `has_avatar`, `role`, `joined_at`).

### `GET /v1/workspaces/{workspace_id}/members/{user_id}/avatar` *(Authenticated member)*
Returns the member's profile image bytes, proxied from NeoID. Requires the caller to be an active member of the workspace. `404 AVATAR_NOT_FOUND` when the member has no image; `404 NEODID_DISABLED` when NeoID is not configured.

### `POST /v1/workspaces/{workspace_id}/invitations` *(Authenticated, `owner` or `admin` on `shared` only)*
- **Request:** `{ "invited_email": "sam@example.com", "role": "member", "ttl_hours": 72 }` (`invited_email` optional for link/code invite)
- **Response (`201 Created`):** `{ "invitation_id": "...", "invite_code": "...", "expires_at": "..." }` *(Raw code returned once on creation; only SHA-256 hash stored in DB.)*
- When `invited_email` is present and `NEOLIST_MAIL_GATEWAY_URL` / `NEOLIST_MAIL_GATEWAY_TOKEN` are configured, NeoList asks NeoID to deliver the invitation. Email delivery is best effort: a gateway failure never rejects the invitation and the code remains available in the response.

### `POST /v1/invitations/accept` *(Authenticated)*
- **Request:** `{ "invite_code": "..." }`
- **Response (`200 OK`):** Joined `workspace` + `workspace_member` summary.

### `DELETE /v1/workspaces/{workspace_id}/members/{user_id}` *(Authenticated)*
Removes a member (`owner`/`admin`) or leaves workspace (`self`, unless sole owner).

---

## 4. Synchronization Endpoints (Primary Data Plane)

While standard REST CRUD endpoints (`/v1/workspaces/{id}/tasks`, `/v1/lists`) may exist for diagnostics/web clients, the **Android app mutates locally and syncs exclusively via batch `push` + `pull`** to ensure atomic offline-first consistency.

### `POST /v1/sync/push` *(Authenticated)*
Applies a batch of client-queued `SyncOperation`s (max 100 ops per request).

- **Request:**
  ```json
  {
    "device_id": "0193...",
    "operations": [
      {
        "operation_id": "0193b1...",
        "workspace_id": "0193a0...",
        "entity_type": "task",
        "entity_id": "0193b2...",
        "op_type": "create",
        "base_version": null,
        "client_timestamp": "2026-12-06T00:15:00Z",
        "payload": {
          "title": "Pick up pharmacy order",
          "notes": "",
          "status": "open",
          "priority": "medium",
          "due_at": "2026-12-06T18:00:00Z",
          "assigned_to_user_id": "0193u2...",
          "position": 1000.0,
          "label_ids": ["0193c0..."],
          "parent_task_id": null,
          "recurrence": null
        }
      },
      {
        "operation_id": "0193b3...",
        "workspace_id": "0193a0...",
        "entity_type": "list_item",
        "entity_id": "0193c9...",
        "op_type": "update",
        "base_version": 4,
        "client_timestamp": "2026-12-06T00:16:10Z",
        "payload": {
          "is_checked": true
        }
      }
    ]
  }
  ```

- Task operations also accept `op_type: "restore"`, which clears `deleted_at` for a soft-deleted task. Subtasks are restored independently, not with the parent.
- **Response (`200 OK`):**
  ```json
  {
    "results": [
      {
        "operation_id": "0193b1...",
        "status": "applied",
        "entity_version": 1,
        "server_seq": 412,
        "conflict": null
      },
      {
        "operation_id": "0193b3...",
        "status": "applied",
        "entity_version": 5,
        "server_seq": 413,
        "conflict": null
      }
    ],
    "latest_server_seq": 413
  }
  ```

- **Per-operation `status` values:**
  - `applied`: Mutation committed cleanly (or idempotent replay of an already-applied `operation_id`).
  - `conflict_resolved`: `base_version` was stale, server applied resolution policy (e.g., field-level merge or LWW) and returns authoritative entity snapshot in `conflict.server_entity`.
  - `rejected`: Authorization error (`WORKSPACE_ACCESS_REVOKED`, `INSUFFICIENT_ROLE`), invalid parent (`LIST_NOT_FOUND`), or validation failure (`VALIDATION_ERROR`). Rejected ops must NOT be retried blindly by client.
- **Nullable fields:** `due_at`, `assigned_to_user_id`, `archived_at`, `quantity_text` and `category` are cleared by sending an explicit JSON `null`; omitting the field leaves the current value unchanged.

### `GET /v1/sync/events` *(Authenticated, SSE)*
Long-lived `text/event-stream` connection. Emits `event: sync` with the workspace id whenever a push changes a workspace the caller belongs to. Clients pull deltas on each event. The app keeps it open only in the foreground and falls back to polling if the stream fails.

### `GET /v1/sync/pull?cursor=400&limit=200` *(Authenticated)*
Returns incremental deltas across all workspaces where the user is currently an active member (`server_seq > cursor`).

- **Response (`200 OK`):**
  ```json
  {
    "cursor": 400,
    "next_cursor": 413,
    "has_more": false,
    "full_resync_required": false,
    "revoked_workspace_ids": [],
    "changes": {
      "workspaces": [ ... ],
      "workspace_members": [ ... ],
      "tasks": [ ... ],
      "lists": [ ... ],
      "list_items": [ ... ],
      "labels": [ ... ]
    }
  }
  ```
- **Task labels:** tasks carry a `label_ids` array. Labels are workspace-scoped entities (`entity_type: "label"`) with `name` and `color_key`; names are unique per workspace (case-insensitive) and duplicates are rejected. Deleting a label tombstones it; clients hide it and drop the association when the task is next edited.
- **Subtasks:** tasks carry an optional `parent_task_id` pointing to another task in the same workspace. Only one level is allowed (a subtask cannot have subtasks, and a task with subtasks cannot become a subtask). Deleting a parent soft-deletes its subtasks with new `server_seq` values so clients receive the tombstones on `pull`.
- **Recurrence:** tasks may carry `recurrence` as `daily`, `weekdays`, `weekly`, `monthly` or `yearly`; `null` means no recurrence. Recurring tasks require a due date. The client advances the due date on completion; the server stores the rule and validates the combination.
- **Cold start / stale cursor:** If `cursor=0` (fresh install), server streams active non-deleted entities (plus recent tombstones). If `cursor` is older than tombstone retention window (90 days), server returns `full_resync_required: true` so the client wipes & rebuilds its local cache from `cursor=0`.

---

## 5. User preferences

- `GET /v1/preferences` *(Authenticated)*: returns the syncable preferences.
  ```json
  {"theme":"system","default_due_hour":9,"week_start":"monday","default_task_view":"all"}
  ```
- `PUT /v1/preferences` *(Authenticated)*: updates them. `theme` is required; the other fields are optional and keep their current value when omitted. Values: `theme` `system|light|dark`, `default_due_hour` 0..23, `week_start` `monday|sunday`, `default_task_view` `today|all|calendar`.

---

## 6. Health & Metadata

- `GET /healthz`: Liveness (`200 OK`)
- `GET /readyz`: Readiness including PostgreSQL ping (`200 OK` / `503`)
- `GET /v1/meta`: Server version, supported auth providers (`["local_password"]`), max push batch size, sync capabilities.
