# AGENTS.md

NeoList is two independent codebases with no shared generated code: an Android app (`android/`, Kotlin + Compose Material 3) and a self-hostable Rust backend (`backend/`). `docs/` is the design/contract source of truth; whenever the API changes, update backend DTOs, `docs/api-contract.md`, and the Android network DTOs together.

Repository: https://github.com/alexis900/NeoLists (private). The app shows app version, build commit, and the server version from `/v1/meta` in **Spaces → About**. Commit injection prefers `GIT_COMMIT`/`-PgitCommit`; when building from a synced copy without `.git` (e.g. the homelab), pass `GIT_COMMIT=$(git rev-parse --short=12 HEAD)`.

## Layout

- `backend/` — Rust modular monolith (Cargo workspace). Dependency direction: `neolist-api` → `neolist-domain`/`neolist-auth`/`neolist-persistence`/`neolist-sync`; `neolist-sync` → `neolist-domain` + `neolist-persistence`; `neolist-domain` is pure rules with no I/O. `neolist-server` is the only binary and owns config, pool, migrations, and startup.
- `android/` — Gradle multi-module app, package `io.alexis900.neolists`. Modules: `core:{model,domain,data,database,network,sync,auth,designsystem}` and `feature:{auth,workspaces,tasks,lists}`. `feature:*` may depend on `core:domain`/`core:model`/`core:designsystem` but never on Room entities or Retrofit DTOs; `core:domain` is pure JVM Kotlin. DI is Hilt throughout.
- `backend/migrations/` — executable schema; forward-only.

## Code organization

- Keep files focused and small. When a source file grows past roughly 400–500 lines or starts mixing unrelated responsibilities, split it into smaller files (for example separate Composables, mappers, or helpers) instead of letting it keep growing. Move reusable UI into `core:designsystem` and keep one clear responsibility per file.

## Commands

Backend, from `backend/`:

```bash
cargo check --workspace --all-targets
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo fmt --all -- --check          # cargo fmt --all to fix
cargo run -p neolist-server         # with NEOLIST_DATABASE_URL set
podman compose up -d postgres       # or docker compose, if installed
```

The integration test is skipped silently unless `NEOLIST_TEST_DATABASE_URL` is set, so a green `cargo test` does not prove the API works. Run it explicitly against a disposable database — it truncates every table:

```bash
cd backend
NEOLIST_TEST_DATABASE_URL=postgres://neolist:neolist_dev_change_me@localhost:5432/neolist \
  cargo test -p neolist-api --test api_integration
```

Android, from `android/`: no Gradle wrapper is committed and Gradle/JDK are not guaranteed on `PATH`. Use JDK 17 + Gradle 9.3.1 (AGP 9.1.1, Kotlin 2.2.10 with built-in Kotlin), then `gradle :app:assembleDebug` or `gradle test`. Unit tests exist only in `core:model`, `core:domain`, and `core:sync`; there are no instrumented tests. Dependency versions live in `gradle/libs.versions.toml` — add libraries there, not inline in module build files.

This checkout's toolchain is installed at `~/.local/opt/jdk17` and `~/.local/opt/gradle-9.3.1`. Incremental builds are much faster on the homelab (`10.0.1.10`), which has JDK 17, SDK 37, and Gradle 9.3.1 installed:

```bash
rsync -az --delete --exclude build --exclude .gradle --exclude local.properties \
  android/ 10.0.1.10:~/Proyectos/NeoLists/android/
ssh 10.0.1.10 "cd ~/Proyectos/NeoLists/android && \
  JAVA_HOME=~/.local/opt/jdk17 ANDROID_HOME=~/Android/Sdk \
  GIT_COMMIT=$(git rev-parse --short=12 HEAD) \
  ~/.local/opt/gradle-9.3.1/bin/gradle :app:assembleDebug"
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`; install it with `adb install -r`.

No CI is configured; run the checks locally.

## Backend notes

- Config precedence: `NEOLIST_*` env vars override an optional TOML file loaded via `NEOLIST_CONFIG`; defaults are development-insecure (bind `0.0.0.0:8080`, dev JWT secret). `neolist.toml` is gitignored — start from `neolist.toml.example`.
- Migrations run automatically at startup. `sqlx::migrate!("../../migrations")` embeds them at compile time: add a new numbered file, never edit an applied migration, and rebuild after adding one.
- SQL uses runtime-bound `sqlx::query`/`query_scalar`, not the compile-time `query!` macros, so builds do not need `DATABASE_URL`. The `sqlx` dependency still needs the `macros` feature (not just `derive`) for `sqlx::migrate!` to resolve.
- Sync contract: push returns per-operation statuses `applied`, `conflict_resolved`, or `rejected`. The Android `SyncEngine` matches those strings; idempotency is keyed by `(workspace_id, operation_id)` and `server_seq` comes from the global `sync_global_seq`. Keep backend, docs, and Android DTOs aligned; `SyncDtoContractTest` guards the Android side.
- All routes are registered in `neolist-api/src/lib.rs::build_router`; handlers live in `src/routes/`. Error responses are `{"error":{"code","message"}}`.
- IDs are UUIDv7, generated on the client so offline creation works without remapping. Timestamps are UTC. `uuid` is pinned to `=1.16.0` in the workspace manifest.

## NeoID / OIDC

NeoID login is optional and configured through `NEOLIST_NEODID_ISSUER`, `NEOLIST_NEODID_CLIENT_ID`, `NEOLIST_NEODID_REDIRECT_URI`, `NEOLIST_NEODID_SCOPES` and `NEOLIST_NEODID_INSECURE_TLS` (the last one is only for self-signed homelab issuers). Leave the issuer unset to keep local-password-only behaviour.

- The Android app runs Authorization Code + PKCE in a Custom Tab. The redirect is the loopback `http://127.0.0.1:53682/callback`, which the app listens on; NeoID only allows HTTPS or loopback redirects, not custom schemes.
- The app sends the code and verifier to `POST /v1/auth/neoid/exchange`. The backend exchanges it at NeoID, verifies the ID token (RS256 via JWKS, issuer, audience and nonce) and provisions/links `auth_identities(provider = 'oidc_neoid', provider_subject = '<issuer>|<sub>')`. Verified emails may link to an existing local account.
- The NeoID client is a public client (`client_id = neolist`) with `require_pkce = true` and the exact loopback redirect registered.
- `GET /v1/auth/me` returns the linked providers; Spaces shows "NeoID: connected" when `oidc_neoid` is present.
- NeoList still issues its own 15-minute access JWT and 30-day rotating refresh token. NeoID tokens are used only during the exchange and are not stored, so a NeoID login does not extend the app session beyond the normal `refresh_token_ttl_days`.

## Android notes

- Offline-first invariant: a local mutation must write its Room row and insert into `sync_operations` inside one `@Transaction`; pull must not overwrite entities that still have pending outbox operations.
- The Room database is version 7 with `exportSchema = false` and `fallbackToDestructiveMigration()`. Migrations live in `NeoListDatabase.kt` (`MIGRATION_1_2` adds labels, `MIGRATION_2_3` subtasks, `MIGRATION_3_4` recurrence, `MIGRATION_4_5` completion indices, `MIGRATION_5_6` the due-date index for the calendar, `MIGRATION_6_7` the member avatar flag); changing entities without adding a migration discards local data.
- Auth tokens and the device id are stored with Tink AEAD + Android Keystore + DataStore. Do not use `EncryptedSharedPreferences`.
- The server URL is runtime-configurable through an OkHttp interceptor; Retrofit's `http://10.0.1.10:8080/` is only a placeholder. The release security config forbids cleartext; the debug source-set override permits plain HTTP for LAN development.
- The Neo Material 3 theme uses a fixed palette; dynamic color is off by default. The Activity also needs the XML `Theme.NeoList` (NoActionBar) and the root `Surface`; without them the platform ActionBar and window background leak through with the wrong colors.
- When a library module's public types extend a dependency (e.g. `NeoListDatabase : RoomDatabase`, `DynamicBaseUrlInterceptor : okhttp3.Interceptor`), expose that dependency with `api`, not `implementation`, or downstream modules fail to compile.
- The app disables WorkManager's default startup initializer on purpose so `NeoListApp`'s `Configuration.Provider` supplies `HiltWorkerFactory`. Do not remove that manifest block or `SyncWorker` cannot be instantiated and the outbox stays pending forever.
- The server configuration screen stores the chosen URL in DataStore and is prefilled with `https://neolist.home.arpa` (needs local DNS and the homelab CA installed in the phone's user store); `https://10.0.1.10/neolist` remains the no-DNS fallback. Debug builds allow cleartext LAN traffic; release builds are HTTPS-only and trust user-installed CAs for the homelab CA.
- Task due dates live in `dueAtMillis` and already travel in the sync `due_at` payload. Reminders are one `TaskReminderWorker` per task (`core:sync/TaskReminders.kt`, `ExistingWorkPolicy.REPLACE`) fired at 09:00 local; the worker re-reads the task so completed/deleted/re-dated tasks never notify. Completing or deleting cancels the work and the notification.
- UI strings live in each module's `res/values/strings.xml`, with Spanish translations in `res/values-es/` and a per-app `locales_config.xml`. Add new user-facing text as a resource, not a literal in Compose.

## Versioning

- `versionCode` increments for every build published to NeoStore; Android requires it.
- `versionName` moves slower: patch (`0.16.x`) for fixes and small adjustments, minor (`0.17.0`) for a feature block.
- Intermediate builds go to the Beta/Dev store channel; stable only moves when the block is closed.
- The backend keeps its own version and bumps when a functional block is deployed.

## Current state

`README.md` still labels the project Phase 0, but milestone 1 functionality is implemented: local auth, workspaces/invitations, task and list CRUD, and push/pull sync. `PLAN.md` holds the milestones, risks, and open decisions. Test coverage is deliberately thin — add a negative/authorization case with each behavior change.
