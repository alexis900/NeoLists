# NeoList — Security & Privacy Model

## 1. Core Security Guarantees

1. **Zero Cross-User Leakage of Personal Data:**
   - Every query, mutation, and `pull` delta strictly filters by `workspace_members` (`user_id = caller.id AND status = 'active'`).
   - `personal` workspaces have a database-enforced single-owner constraint and reject all invitation creation/acceptance calls at both domain and persistence layers.
2. **Modular Authentication (NeoID-Independent):**
   - M1 ships with `LocalPasswordProvider`: email + password verified via **Argon2id** (`m=19456 KiB, t=2, p=1` minimum OWASP baseline, configurable).
   - `neolist-auth` defines an `IdentityProvider` trait/port. Future NeoID integration (`OidcIdentityProvider`) authenticates via OIDC Authorization Code + PKCE and maps `(iss, sub)` in `auth_identities` to a NeoList `user_id` without altering tasks, lists, or sync APIs.

---

## 2. Session & Token Architecture

| Token | Format | Lifetime | Storage (Client) | Storage (Server) |
|---|---|---|---|---|
| **Access Token** | Signed JWT (EdDSA/Ed25519 or HS256 rotated key; Ed25519 preferred) | **15 minutes** | In-memory + encrypted DataStore | Stateless verification |
| **Refresh Token** | 256-bit CSPRNG opaque string (`nlt_rt_...`) | **30 days** (sliding on rotation) | **DataStore encrypted via Tink AEAD + Android Keystore** | SHA-256 hash in `refresh_sessions` |

### Refresh Token Rotation & Reuse Detection
- Each login creates a `family_id` bound to `(user_id, device_id)`.
- Every `POST /v1/auth/refresh` issues a new refresh token in the same `family_id` and marks the old row `rotated_at = now()`.
- If an already-rotated token is presented again (indicating theft or replay), the server **immediately revokes the entire `family_id`** and requires fresh login on that device.

---

## 3. Backend Authorization Model

Authorization is enforced in `neolist-domain` before any data access (defense in depth — never rely on client UI hiding):

1. **Workspace Access Guard:** Every workspace-scoped operation verifies an `active` row in `workspace_members(workspace_id, caller_user_id)`.
2. **Role Enforcement:**
   - `viewer`: read-only; `push` operations from a `viewer` are rejected (`INSUFFICIENT_ROLE`).
   - `member`: full CRUD on tasks, lists, list items.
   - `admin`: `member` permissions + manage invitations & remove `member`/`viewer`.
   - `owner`: full workspace administration including workspace deletion.
3. **Cross-Entity Parent Integrity:**
   - Creating/updating a `ListItem` verifies `list.workspace_id == operation.workspace_id` so an attacker cannot inject a `list_item` into someone else's `list_id` by spoofing their own `workspace_id`.
   - Setting `task.assigned_to_user_id` verifies the assignee is an active member of `task.workspace_id`.

---

## 4. Android Client Security

1. **Encrypted Credential Storage:**
   - Do **not** use deprecated `EncryptedSharedPreferences`.
   - Use **Google Tink (`AndroidKeysetManager`)** backed by **Android Keystore** (`AES256_GCM`) to encrypt tokens and the installation's `device_id` stored in Jetpack DataStore.
2. **Database Encryption Trade-off (Room vs. SQLCipher):**
   - **M1 Decision:** Standard Android Room SQLite relying on Android's mandatory File-Based Encryption (FBE, Android 10+) + OS app sandbox (`MODE_PRIVATE`).
   - **Disadvantage:** On a rooted device with unlocked screen, raw SQLite files are readable.
   - **Future Option (M3/M4):** If users demand app-level PIN/biometric vault locking, swap `SupportSQLiteOpenHelper` factory in `core:database` to **SQLCipher** with a Keystore-wrapped database passphrase (requires ~1.5 MB native `.so` per ABI).
3. **Account Switch / Logout Hygiene:**
   - Explicit logout revokes server refresh token, cancels WorkManager sync jobs, wipes encrypted DataStore tokens, and clears all Room tables (`clearAllTables()`).
   - **Important distinction:** Expired session (`401` when refresh token expires after 30+ days offline) does **not** wipe Room — the user re-authenticates into the *same* `user_id` so offline edits are preserved! Switching to a *different* `user_id` warns and clears the previous user's Room data.
4. **Network Transport:**
   - Enforce HTTPS in production builds (`android:usesCleartextTraffic="false"` in release manifest; allow local HTTP only in `debug` build type for homelab/emulator testing via `network_security_config.xml`).
   - Optional user-configurable server URL. Release builds keep cleartext forbidden but trust **user-installed CAs** so the internal homelab CA (`MyHomeCA`) works; that widens the trust store to any CA the device user installs, an accepted trade-off until per-host trust anchors or pinning are implemented.

---

## 5. Threat Model Highlights & Mitigations

| Threat | Mitigation |
|---|---|
| Brute-force login / invite code guessing | Argon2id password hashing + Tower IP/account rate-limiting + 128-bit invite tokens (hashed with SHA-256 at rest) + invite expiry. |
| Stolen phone / lost device | User revokes device via `DELETE /v1/devices/{id}` from partner/second device -> refresh sessions invalidated immediately. |
| Malicious partner modifying personal tasks | Impossible by design: personal tasks live in a single-member `personal` workspace with DB + domain guards blocking invitations/other members. |
| SQL injection | Compile-time parameterized queries via SQLx (`sqlx::query!` / bound parameters). |
| Oversized sync payload DoS | Request body cap (1 MB), max 100 operations per `push`, strict string length checks in domain & PostgreSQL `CHECK` constraints. |
