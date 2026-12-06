# NeoList — Development Roadmap

## Milestone 0: Foundational Architecture & Skeleton (Current)
- Ecosystem inspection (`neodos`, `neodos-web`, `NeoUI` tokens, `android-34` SDK).
- Architecture, tech stack, PostgreSQL DDL, API contract, sync protocol, security model, UX spec, and `/plan`.
- Initial multi-module Android (`io.alexis900.neolists`) & Rust backend (`crates/*`) skeleton.
- **Gate:** User review & approval of architecture and open decisions in [PLAN.md](../PLAN.md).

---

## Milestone 1: Core Offline-First MVP
**Goal:** Two people can install the Android app, register independently on the Rust backend, create/join a shared space, and reliably create/edit/complete tasks & shopping lists offline and online.

### Backend Track
1. `neolist-server` configuration (`neolist.toml` + env overrides), tracing, health endpoints (`/healthz`, `/readyz`), SQLx migration runner.
2. `neolist-auth`: `IdentityProvider` trait + `LocalPasswordProvider` (Argon2id), JWT signing (Ed25519/HS256), `Device` + `RefreshSession` rotation & reuse detection.
3. `neolist-domain` & `neolist-persistence`: User + Personal Workspace atomic registration, Shared Workspace CRUD, Invite token generation/acceptance, RBAC guards.
4. `neolist-sync` & `neolist-api`: `POST /v1/sync/push` (idempotency ledger + `server_seq` + conflict resolution) and `GET /v1/sync/pull` (cursor delta + revocation detection).
5. Automated integration test suite (Testcontainers/Postgres: personal isolation, invite flow, concurrent conflict resolution, idempotent retry).

### Android Track
1. Gradle build setup (`libs.versions.toml`, Hilt, Room, Compose Material 3, Tink + DataStore, Retrofit/OkHttp, WorkManager).
2. `core:designsystem`: Material 3 Neo Light/Dark theme, typography, reusable workspace/sync/avatar components.
3. `core:auth` & `core:network`: Encrypted session storage, login/register/server-URL screens, OkHttp `Authenticator` for 401 refresh.
4. `core:database` & `core:data`: Room schema + DAOs + Transactional Outbox (`sync_operations`).
5. `core:sync`: `SyncEngine` (push then pull), `WorkManager` worker, lifecycle/mutation triggers, `Flow<SyncSummary>`.
6. `feature:workspaces`, `feature:tasks`, `feature:lists`: Workspace switcher, invites, task CRUD + quick-add sheet, shopping & checklist UI.
7. Automated tests: Domain & conflict JVM tests, Room DAO & Outbox tests, SyncEngine mock-server tests.

---

## Milestone 2: Collaboration Polish & Real-Time Hints
- SSE (`GET /v1/sync/events`) wake-up channel while app is foregrounded -> triggers immediate `pull`.
- Lightweight workspace activity feed ("Sam added Olive Oil · 5m ago").
- Task recurrence (daily/weekly/monthly chores) & local Android notifications (`WorkManager` / `AlarmManager`).
- Explicit "Move to Shared / Move to Personal" action.
- Android home-screen widget (Glance Compose) for quick grocery check-off & task capture.

---

## Milestone 3: Platform Evolution & Optional NeoID
- Implement `OidcIdentityProvider` in `neolist-auth` so users on a Neo community deployment can optionally sign in or link their NeoID account via OIDC + PKCE.
- Shopping list category/aisle sorting & saved templates.
- JSON/Markdown export & backup.
- Multi-device conflict review UI.

---

## Milestone 4: Hardening & Production Readiness
- Security audit, strict rate-limiting, tombstone compaction job (`>90 days` retention), optional mTLS/cert-pinning guide for homelab reverse proxies, chaos sync test suite.
