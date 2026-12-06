# NeoList — Technology Stack & Justification

## 1. Summary Table

| Layer | Choice | Primary Alternative Evaluated | Reason for Choice |
|---|---|---|---|
| **Android Language** | Kotlin 2.x + Coroutines/Flow | Flutter / React Native | Native Android performance, Material 3 first-class support, WorkManager/Keystore integration. |
| **Android UI** | Jetpack Compose + **Material 3** | XML Views / Custom NeoUI port | Explicit requirement for Material 3; adaptive layouts, fast iteration, clean state hoisting. |
| **Android Local DB** | **Room** (SQLite) | SQLDelight | Native Android reactive `Flow`, `@Transaction` outbox support, compile-time SQL checks. |
| **Android Networking** | **OkHttp + Retrofit + Kotlinx Serialization** | Ktor Client | Mature `Authenticator` for mutex-protected 401 refresh, HTTP/2, TLS pinning support. |
| **Android Background** | **WorkManager** + HiltWorker | Raw `JobScheduler` / Foreground Service | Constraint-aware (`CONNECTED`), survives process death & Doze, exponential backoff built-in. |
| **Android DI** | **Hilt** | Koin | Compile-time dependency graph verification, native `@HiltViewModel` & `@HiltWorker`. |
| **Android Token Crypto** | **Jetpack DataStore + Google Tink (Android Keystore)** | `EncryptedSharedPreferences` | `security-crypto` is deprecated; Tink + Keystore + DataStore is modern and async-safe. |
| **Backend Language** | **Rust** (Edition 2021/2024) | Kotlin (Ktor) / TypeScript (Fastify) | Aligns with Neo ecosystem Rust services, tiny memory footprint, strong safety guarantees. |
| **Backend Web Framework** | **Axum** + Tower | Actix-web / Rocket | Ergonomic extractors, composable Tower middleware (auth, tracing, rate limits), Neo standard. |
| **Backend Database** | **PostgreSQL 16+** | SQLite (server-side) / MySQL | ACID transactions, partial indexes, advisory/row locks for `server_seq`, JSONB for sync ledger. |
| **Backend Persistence** | **SQLx** (compile-time checked SQL) | Diesel / SeaORM | Explicit SQL control for complex sync queries, forward-only migrations, zero heavy ORM magic. |
| **Password Hashing** | **Argon2id** (`argon2` crate) | bcrypt / scrypt | Memory-hard OWASP standard; consistent with Neo ecosystem security controls. |
| **ID Generation** | **UUIDv7** (time-ordered) | UUIDv4 / Auto-increment BIGINT | Generated offline on Android without collisions; sequential prefix prevents B-tree fragmentation. |

---

## 2. Detailed Alternatives & Disadvantages

### 2.1 Backend: Rust (Axum + SQLx) vs. Kotlin (Ktor)
- **Why not Kotlin/Ktor?**
  - Ktor would let us share `core:model` DTOs and validation logic via Kotlin Multiplatform (`shared/`).
  - However, the existing Neo server ecosystem is standardized on **Rust + Axum + SQLx + PostgreSQL**, and `rustc 1.100.0` is natively installed on the host. A Rust binary also runs in ~20 MB RAM alongside PostgreSQL on a homelab/VPS without JVM tuning.
- **Disadvantage accepted:**
  - Dual-language maintenance (Rust backend, Kotlin Android). Mitigated by maintaining a strict OpenAPI/JSON contract in [docs/api-contract.md](api-contract.md) and running contract verification tests in both test suites.

### 2.2 Android Persistence: Room vs. SQLDelight
- **Why Room over SQLDelight?**
  - NeoList targets Android as its primary platform. Room integrates seamlessly with Hilt, Jetpack Paging (if ever needed for long archives), `@Transaction` outbox writes, and automated `MigrationTestHelper`.
- **Disadvantage accepted:**
  - Room is Android-only. If NeoList later expands to Desktop/iOS via Kotlin Multiplatform, `core:database` would need a SQLDelight migration. Keeping `core:database` strictly behind `core:data` repository interfaces isolates that future cost.

### 2.3 Android Networking: Retrofit + OkHttp vs. Ktor Client
- **Why Retrofit + OkHttp?**
  - OkHttp's `Authenticator` + synchronized refresh-token handling is the most battle-tested pattern for concurrent API calls returning `401 Unauthorized` when an access token expires mid-sync.
- **Disadvantage accepted:**
  - Annotation/reflection-based proxy generation on Retrofit (minimal overhead; `kotlinx-serialization-converter` avoids Gson reflection issues).

### 2.4 Client-Generated IDs: UUIDv7 vs. Server-Assigned IDs with Local Temp Mapping
- **Why UUIDv7?**
  - When a user creates a `List` and 5 `ListItem`s while on the subway (offline), `ListItem.list_id` must already reference a stable `List.id`. With temporary local IDs, the sync engine has to rewrite foreign keys across multiple tables after the server responds.
  - **UUIDv7** embeds a 48-bit millisecond Unix timestamp + 74 bits of cryptographic randomness, enabling collision-free offline creation with zero ID remapping and good PostgreSQL/SQLite B-tree insert locality.
- **Disadvantage accepted:**
  - 128-bit UUIDs take 16 bytes instead of 8 bytes for `BIGINT` keys. Negligible at household/couple scale (thousands of rows).

### 2.5 Sync Transport: Cursor-Based Delta Pull vs. Full Snapshot Sync
- **Why Cursor-Based Delta Pull (`server_seq`)?**
  - Fetching the entire workspace on every sync wastes mobile battery and bandwidth as completed tasks/lists grow over months/years.
  - A monotonic per-user/workspace `server_seq` cursor pulls only records changed since the last sync, including tombstones (`deleted_at IS NOT NULL`).
- **Disadvantage accepted:**
  - Requires soft deletion (`deleted_at`) and a server tombstone retention policy (e.g., 90 days; clients offline longer than 90 days trigger a `FULL_RESYNC_REQUIRED` fallback).
