# NeoList — Master Plan (`/plan`)

## 1. Executive Summary

NeoList is an **offline-first collaborative organization application** for Android (Material 3) backed by an **independent Rust API service**. It is tailored for couples sharing a household and daily routines while strictly protecting each person's private space.

This document establishes the foundational architecture, milestone plan, dependency graph, technical risks, and open decisions prior to Milestone 1 implementation.

---

## 2. Ecosystem & Convention Alignment

Inspection of existing Neo repositories (`neodos`, `neodos-web`, `NeoUI`) and user constraints yields these alignments:

1. **Backend conventions:** Neo services adopt a **Rust + Axum + SQLx + PostgreSQL** modular-monolith layout (`crates/` + forward-only `migrations/` + Docker/Compose deployment).
2. **Identity independence:** NeoList **must not** require NeoID. Local email/password authentication is first-class in M1, isolated behind an `IdentityProvider` abstraction so optional NeoID (OIDC/OAuth 2.0) linking can be added in M3+ without schema rewrites or app rewrites.
3. **Android Material 3 visual identity:** While Neo web products use `@neoui/tokens` CSS variables, NeoList is a **native Android Material 3** application. It translates Neo's core palette from `NeoUI` (emerald/forest green accent `#176b58` light / `#4fb79b` dark, sage-tinted surfaces `#f6f8f7` / `#0e1512`, high-contrast AA pairs) into a Material 3 `ColorScheme` with optional Material You (`dynamicColor = false` by default to preserve Neo identity, user-toggleable).
4. **Target Android SDK baseline:** Host environment currently provides Android SDK `android-34` and build-tools `34.0.0`. `minSdk = 26` (Android 8.0), `targetSdk = 34` / `compileSdk = 34` (upgradeable to 35).

---

## 3. Architecture at a Glance

```text
┌─────────────────────────────────────────────────────────────────────────┐
│                    Android Client (Kotlin + Material 3)                 │
│                                                                         │
│  ┌──────────────┐   ┌──────────────┐   ┌──────────────┐                 │
│  │ feature/*    │──▶│ core:domain  │◀──│ core:data    │                 │
│  │ (Compose UI) │   │ (Use Cases)  │   │ (Repos)      │                 │
│  └──────────────┘   └──────────────┘   └──────┬───────┘                 │
│                                               │                         │
│                          ┌────────────────────┼────────────────────┐    │
│                          ▼                    ▼                    ▼    │
│                 ┌────────────────┐   ┌────────────────┐   ┌──────────┐  │
│                 │ core:database  │   │ core:sync      │   │ core:auth│  │
│                 │ (Room + Outbox)│   │ (WorkManager)  │   │ (Tink/KS)│  │
│                 └────────────────┘   └───────┬────────┘   └────┬─────┘  │
│                                              │                 │        │
│                                              ▼                 ▼        │
│                                        ┌───────────────────────────┐    │
│                                        │ core:network (OkHttp/Ret.)│    │
│                                        └─────────────┬─────────────┘    │
└──────────────────────────────────────────────────────┼──────────────────┘
                                                       │ HTTPS / JSON
┌──────────────────────────────────────────────────────┼──────────────────┐
│                Independent Backend (Rust + Axum)     ▼                  │
│  ┌────────────────┐   ┌────────────────┐   ┌───────────────────────┐    │
│  │ neolist-api    │──▶│ neolist-domain │──▶│ neolist-persistence   │    │
│  │ (REST + Sync)  │   │ (Authz/Rules)  │   │ (SQLx + PostgreSQL)   │    │
│  └───────┬────────┘   └───────▲────────┘   └───────────────────────┘    │
│          │                    │                                         │
│          ▼                    │                                         │
│  ┌────────────────┐   ┌───────┴────────┐                                │
│  │ neolist-auth   │   │ neolist-sync   │                                │
│  │ (Local / OIDC*)│   │ (Outbox/Delta) │  (*OIDC/NeoID adapter future)  │
│  └────────────────┘   └────────────────┘                                │
└─────────────────────────────────────────────────────────────────────────┘
```

Deep-dive specifications:
- [docs/architecture.md](docs/architecture.md)
- [docs/tech-stack.md](docs/tech-stack.md)
- [docs/data-model.md](docs/data-model.md)
- [docs/sync-design.md](docs/sync-design.md)
- [docs/security-model.md](docs/security-model.md)
- [docs/api-contract.md](docs/api-contract.md)
- [docs/ux-design.md](docs/ux-design.md)

---

## 4. Milestones & Dependencies

### Milestone 0 — Foundational Architecture & Skeleton (Current)
- **Scope:** Architecture docs, data model, PostgreSQL DDL, API contract, sync protocol, security model, UX spec, `/plan`, and build-ready directory/module skeleton.
- **Exit gate:** Architecture & unresolved decisions reviewed and approved.

### Milestone 1 — Core Offline-First MVP (First Implementation Milestone)
- **Scope:**
  1. Backend foundation (`neolist-server`, config, healthcheck, PostgreSQL migrations).
  2. Independent auth (register, login, Argon2id, JWT + rotating device-bound refresh tokens).
  3. Personal workspace auto-provisioning + shared workspace CRUD + invite token flow.
  4. Backend + Android Room schema (`User`, `Workspace`, `WorkspaceMember`, `Invitation`, `Task`, `List`, `ListItem`, `Device`, `SyncOperation`).
  5. Basic Task CRUD & List/ListItem CRUD (offline-first via Room + Transactional Outbox).
  6. Initial delta synchronization (`POST /v1/sync/push`, `GET /v1/sync/pull`) with idempotency keys, monotonic `server_seq`, LWW + field/item merge rules, and WorkManager scheduling.
  7. Material 3 Android UI: Auth screens, Workspace switcher, Task inbox/today, Lists & Shopping checklist, Quick-add FAB, Sync status pill.
  8. Automated tests: domain unit tests, backend RBAC/isolation integration tests, sync conflict & idempotency tests, Room migration & outbox tests.
- **Dependencies:** M0 sign-off, local PostgreSQL (via Docker/Compose), Android SDK 34 + JDK 17+.

### Milestone 2 — Collaboration Polish & Real-Time Hints
- **Scope:**
  - Server-Sent Events (SSE) or WebSocket wake-up signal ("pull now" nudge) when partner modifies a shared workspace, keeping REST pull as source of truth.
  - Android home-screen widget (quick-add & grocery list view).
  - Lightweight activity timeline ("Elena checked Milk · 3m ago").
  - Task recurrence & reminders (local `AlarmManager` / `WorkManager` notifications).
  - Explicit "Move to Shared / Make Personal" workflow.
- **Dependencies:** M1 stable sync protocol.

### Milestone 3 — Platform Evolution & Optional NeoID Adapter
- **Scope:**
  - `OidcIdentityProvider` implementation in `neolist-auth` (supporting optional NeoID login & account linking without breaking local-only users).
  - Household modules: categories/aisles for shopping lists, recurring chores rotation, attachments/receipts, export/backup.
  - Multi-device conflict diagnostics screen.
- **Dependencies:** M2 complete; external NeoID OIDC configuration (only if user enables it).

### Milestone 4 — Hardening & Production Readiness
- **Scope:**
  - Audit log, rate-limiting hardening, tombstone compaction jobs, TLS pinning option, E2E sync chaos tests (offline partitions, concurrent edits, clock skew).
- **Dependencies:** M3 complete.

---

## 5. Technical Risks & Mitigations

| Risk | Severity | Impact | Mitigation |
|---|---|---|---|
| **Clock skew between partner phones** | High | Last-Write-Wins (LWW) using client wall-clock timestamps can cause older edits from a fast-clock phone to overwrite newer edits. | Never trust client clocks for ordering. Server assigns monotonic `server_seq` per workspace and `server_updated_at` on push; client tracks `base_version` (`server_seq` last seen) to detect true concurrent conflicts. |
| **Duplicate entity creation on flaky networks** | High | Retrying a `CREATE` operation after timeout creates duplicate tasks/list items. | Client generates **UUIDv7** IDs locally and attaches an `operation_id` (UUIDv4/v7) to every `SyncOperation`. Backend enforces `UNIQUE(workspace_id, operation_id)` idempotency ledger. |
| **Member removal while offline** | High | Removed partner still has cached shared data and queued edits offline. | Backend rejects push ops with `403 WORKSPACE_ACCESS_REVOKED` (per-op status) and emits a membership tombstone / revocation directive in `pull`; Android client purges revoked workspace rows locally and notifies user. |
| **Room ↔ Sync outbox atomicity** | Medium | App crash between updating `tasks` table and inserting `sync_operations` leaves state out of sync. | All local mutations execute inside `@Transaction` in Room (Transactional Outbox pattern). |
| **Token storage deprecation (`EncryptedSharedPreferences`)** | Medium | `androidx.security:security-crypto` is deprecated in recent Jetpack releases. | Use **Android Keystore + Google Tink AEAD** wrapping **Jetpack DataStore** directly for auth tokens and device secret. |
| **No shared code between Rust backend & Kotlin Android** | Medium | DTOs and validation limits could drift between server and client. | Define canonical OpenAPI / JSON Schema contracts in `docs/api-contract.md` and run contract tests on both sides in CI. |
| **JDK / Docker not in default PATH on dev host** | Low | Current shell environment lacks `java`, `gradle`, and `docker` on `PATH` (though `rustc 1.100.0` and `~/Android/Sdk` exist). | Verify Android Studio's embedded JBR (`jbr/bin/java`) and container runtime (Podman/Docker) before M1 build execution. |

---

## 6. Unresolved Decisions (For Review Before M1)

Please confirm your preferences on these open items before we start Milestone 1 coding:

1. **Task visibility inside Shared Workspaces:** Should every task inside a Shared Workspace be visible to all workspace members by default, with personal tasks living strictly in the user's Personal Workspace? *(Recommended: Yes — keeps the mental model simple and guarantees zero accidental leakage; private items live in Personal Workspace, shared items live in Shared Workspace, with a 1-tap "Move to Shared" action.)*
2. **Conflict resolution on simultaneous `Task` title/notes edits:** When two partners edit the same task's title/notes offline concurrently, should we use **field-level Last-Write-Wins (by server receipt / base_version)** OR **keep a conflict copy / non-destructive merge banner**? *(Recommended: Field-level LWW for scalar fields like status/priority/due_date, and conflict-safe banner or non-destructive append for notes when `base_version` mismatches.)*
3. **Hosting model for the independent backend:** Will you primarily self-host it in your homelab/Docker (single instance + PostgreSQL) or deploy to a cloud VPS? *(Affects whether we include an embedded TLS/reverse-proxy Caddy/Nginx example and whether push notifications via FCM are optional vs polling/SSE.)*
4. **Account registration policy:** Should the self-hosted backend allow open registration, or invite-only / admin-seeded registration via config? *(Recommended: Configurable `registration_mode = "open" | "invite_only"` in `neolist.toml`.)*
5. **Android minSdk:** `minSdk = 26` (Android 8.0, ~96%+ devices, clean `java.time` API without desugaring overhead) vs `minSdk = 24`. *(Recommended: `minSdk = 26`.)*
