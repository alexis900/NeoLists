# NeoList — System Architecture

## 1. Design Goals & Architectural Principles

1. **Offline-First by Default:** Every user action (create task, check off grocery item, rename list) succeeds immediately against the local Android SQLite database without waiting for network I/O.
2. **Strict Personal/Shared Boundary:** Personal tasks and lists are isolated in a user's single-member **Personal Workspace**; shared items reside in **Shared Workspaces**. Authorization is enforced server-side on every request and every sync operation.
3. **Couple-Friendly, Multi-Member Capable:** The data model and permissions never hardcode `max_members = 2`. Shared workspaces support `2..N` members (e.g., partner, roommate, family).
4. **Independent Identity, Modular Auth:** Authentication uses local credentials out of the box (Argon2id + JWT + rotating device refresh tokens), abstracted behind an `IdentityProvider` port so optional NeoID (OIDC/OAuth 2.0) can be plugged in later with zero changes to tasks, lists, or sync logic.
5. **Boring, Inspectable Synchronization:** Avoid fragile custom CRDT state machines in M1. Instead, use a **Transactional Outbox (push) + Monotonic Sequence Delta Pull** model with idempotency keys and explicit conflict semantics.

---

## 2. High-Level Component Architecture

### 2.1 Android Client (Clean Modular Architecture)

```text
app (Application, Navigation Host, DI Root, WorkManager Config)
 ├── feature:auth        (Login, Register, Server URL setup)
 ├── feature:workspaces  (Switcher, Shared Space creation, Invites, Members)
 ├── feature:tasks       (Personal/Shared Tasks, Quick Capture, Detail Sheet)
 └── feature:lists       (Lists overview, Shopping checklist, Item quick-add)
       │
       ▼  depends on
core:designsystem        (Material 3 Neo Theme, Colors, Typography, Shared Components)
core:domain              (Pure Kotlin models, Use Cases, Validation, Conflict rules)
       ▲  implemented by
core:data                (Offline-first Repositories, Local-first streams + Outbox enqueue)
 ├── core:database       (Room DAOs, Entities, SyncOutboxEntity, Migrations)
 ├── core:sync           (SyncEngine, Push/Pull orchestrator, WorkManager SyncWorker)
 ├── core:network        (Retrofit + OkHttp, Auth Interceptor, Token Authenticator, DTOs)
 └── core:auth           (SessionManager, Tink AEAD + DataStore encrypted token store)
core:model               (Pure Kotlin primitives, UUIDv7, Timestamps, SyncStatus)
```

**Dependency Rule:**
- `feature:*` depends only on `core:domain`, `core:model`, and `core:designsystem`. Feature modules never import Room entities or Retrofit DTOs.
- `core:domain` is pure Kotlin (no Android framework imports), making domain rules and conflict policies fast to unit-test on the JVM.
- `core:data` coordinates `core:database` (source of truth for UI `Flow`s) and triggers `core:sync` asynchronously.

### 2.2 Independent Backend (Modular Monolith in Rust)

Following Neo ecosystem server conventions (`crates/` + `migrations/`), the backend is a **modular monolith** rather than microservices:

```text
crates/
 ├── neolist-domain       # Domain entities, invariants, workspace roles, conflict policy
 ├── neolist-auth         # IdentityProvider trait, LocalPasswordProvider, JWT, RefreshSession
 ├── neolist-persistence  # SQLx PostgreSQL repositories, transactional outbox/changelog queries
 ├── neolist-sync         # Push idempotency ledger, delta pull engine, server_seq assignment
 ├── neolist-api          # Axum HTTP routers, extractors, validation, OpenAPI/DTO mapping
 └── neolist-server       # Binary entry point: config, pool, migrations, graceful shutdown
```

---

## 3. Key Architectural Trade-offs

### 3.1 Modular Monolith vs. Microservices (Backend)
- **Chosen:** Modular Monolith (`crates/*` compiled into one `neolist-server` binary).
- **Disadvantages of Microservices:** Network serialization overhead, distributed transactions between auth/workspaces/sync, complex local Docker setup, overkill for an independent self-hostable app.
- **Disadvantages of Monolith:** Tighter release coupling between auth and sync modules (mitigated by strict crate boundaries where `neolist-sync` cannot bypass `neolist-domain` authorization checks).

### 3.2 Personal Workspace vs. Nullable `workspace_id`
- **Chosen:** Every user automatically owns a `personal` workspace (`kind = 'personal'`, max 1 member, invitations forbidden) alongside `0..N` `shared` workspaces (`kind = 'shared'`). Every `Task` and `List` has a non-null `workspace_id`.
- **Advantages:**
  - Uniform queries, permissions, indexes, and sync cursors across all resources.
  - Personal resources are structurally unreachable by shared workspace queries or member invitations.
  - Moving a task from personal to shared is an explicit cross-workspace transfer operation rather than flipping a subtle boolean.
- **Disadvantages:**
  - Slightly more setup during user registration (must create User + Personal Workspace + `owner` membership in one DB transaction).
  - Moving an item between Personal and Shared requires a dedicated domain operation (creating/updating in target workspace + soft-deleting or tombstone-moving in source) so offline peers see a clean transition.

### 3.3 Transactional Outbox + Monotonic Delta Sync vs. Full CRDTs (Automerge/Yjs)
- **Chosen:** Transactional Outbox (`sync_operations`) + server-assigned monotonic `server_seq` + field-level LWW / item-level merge.
- **Advantages:**
  - Predictable relational schema in PostgreSQL and Room (SQL queries, filtering, indexing, due-date sorting remain trivial).
  - Debuggable operation log and small payloads over mobile networks.
- **Disadvantages:**
  - Concurrent offline edits to the *exact same field* of the *exact same task* (e.g., both partners rewrite the task title offline) cannot automatically merge character-by-character; one wins or surfaces a conflict copy. (Acceptable for tasks/shopping lists where items are short and discrete.)

### 3.4 REST Push/Pull + Optional SSE Wake-up vs. WebSocket-First State
- **Chosen:** REST `POST /v1/sync/push` + `GET /v1/sync/pull` as the **only** source of truth, with an optional SSE/WebSocket "nudge" in M2.
- **Advantages:** Works reliably across flaky mobile connections, Doze mode, and WorkManager background constraints.
- **Disadvantages:** Without M2's real-time nudge (or FCM push), changes made by Partner A take until Partner B's next foreground resume, pull-to-refresh, or periodic WorkManager interval (min 15 min) to appear.

### 3.5 Separate Rust Backend vs. Shared Kotlin (Ktor + KMP)
- **Chosen:** Rust (Axum + SQLx) backend + Kotlin Android client.
- **Advantages:** Matches existing Neo backend conventions (`neodos` / Neo ecosystem Rust expertise), low memory footprint (~15–30 MB RAM vs JVM 150+ MB) for homelab/VPS self-hosting, compile-time checked SQL via SQLx.
- **Disadvantages:** **No shared code** between backend and Android (DTOs, validation constraints, and conflict rules must be kept aligned via `docs/api-contract.md` and contract tests). This is the single largest maintenance trade-off of the stack and is mitigated by keeping the API surface small and well-specified.

---

## 4. Runtime Data Flows

### 4.1 Offline Task Creation / Toggle
1. User taps `+` or checks an item in `feature:tasks` / `feature:lists`.
2. `core:data` executes a Room `@Transaction`:
   - Writes/updates row in `tasks` or `list_items` with `sync_state = PENDING_CREATE | PENDING_UPDATE` and `updated_at_local`.
   - Inserts a `SyncOperationEntity` row into `sync_operations` with a client-generated `operation_id` (UUIDv7) and JSON payload.
3. UI `Flow` subscribed to Room emits immediately (<16ms local feedback).
4. `SyncScheduler` requests an expedited WorkManager `OneTimeWorkRequest` (constrained to `NetworkType.CONNECTED`).

### 4.2 Synchronization Cycle (Push then Pull)
1. **Push:** Client reads pending `sync_operations` ordered by local sequence, sends batch to `POST /v1/sync/push`.
   - Server validates membership/permissions per operation, checks `(workspace_id, operation_id)` idempotency ledger, applies mutations in a PostgreSQL transaction, stamps `server_seq`, and returns per-op results (`APPLIED`, `DUPLICATE_IGNORED`, `CONFLICT`, `REJECTED`).
   - Client deletes/marks `APPLIED` outbox ops inside a Room transaction.
2. **Pull:** Client calls `GET /v1/sync/pull?cursor=<last_server_seq>&limit=200`.
   - Server returns all changed entities (including soft deletes / tombstones) across workspaces where the user is an active member, ordered by `server_seq`.
   - Client applies remote changes carefully: **never overwrite fields that still have unpushed local operations in `sync_operations`** (pending local ops win locally until pushed/resolved).
   - Client updates `sync_cursor` only after Room transaction commits.
