# NeoList — Guía del repositorio

NeoList son dos codebases independientes sin código generado compartido: una app Android
(`android/`, Kotlin + Compose Material 3) y un backend Rust autohospedable (`backend/`). `docs/` es
la fuente de verdad del diseño y del contrato: cuando cambia la API se actualizan a la vez los DTOs
del backend, `docs/api-contract.md` y los DTOs de red de Android.

Repositorio: <https://github.com/alexis900/NeoLists> (privado). La app muestra la versión, el commit
de build y la versión del servidor desde `/v1/meta` en **Spaces → About**. El commit se resuelve
automáticamente desde la metadata de `.git` (también en worktrees); `GIT_COMMIT` o `-PgitCommit`
solo son overrides para copias sin `.git` (por ejemplo el homelab).

## Estructura

- `backend/` — monolito modular Rust (workspace Cargo). Dirección de dependencias:
  `neolist-api` → `neolist-domain`/`neolist-auth`/`neolist-persistence`/`neolist-sync`;
  `neolist-sync` → `neolist-domain` + `neolist-persistence`; `neolist-domain` son reglas puras sin
  E/S. `neolist-server` es el único binario y posee configuración, pool, migraciones y arranque.
- `android/` — app Gradle multi-módulo, paquete `io.alexis900.neolists`. Módulos:
  `core:{model,domain,data,database,network,sync,auth,designsystem}` y
  `feature:{auth,workspaces,tasks,lists}`. `feature:*` puede depender de `core:domain`,
  `core:model` y `core:designsystem`, pero nunca de entidades Room ni DTOs Retrofit; `core:domain`
  es Kotlin puro de JVM. La inyección de dependencias es Hilt en todo el proyecto.
- `backend/migrations/` — esquema ejecutable, forward-only.
- `docs/` — arquitectura, contrato, sync, seguridad, UX, operación y ADRs.

## Organización del código

- Ficheros pequeños y con una responsabilidad. Cuando un fichero pase de ~400–500 líneas o mezcle
  responsabilidades, se divide (Composables, mappers o helpers) en lugar de dejarlo crecer. La UI
  reutilizable va a `core:designsystem`.

## Comandos

Backend, desde `backend/`:

```bash
cargo check --workspace --all-targets
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo fmt --all -- --check          # cargo fmt --all para corregir
cargo run -p neolist-server         # con NEOLIST_DATABASE_URL definida
cargo run -p neolist-admin -- list  # rescate: cuentas y contraseña local (set-password)
podman compose up -d postgres       # o docker compose
```

El test de integración se omite en silencio si no existe `NEOLIST_TEST_DATABASE_URL`, así que un
`cargo test` verde no demuestra que la API funcione. Ejecútalo contra una base desechable: trunca
todas las tablas.

```bash
cd backend
NEOLIST_TEST_DATABASE_URL=postgres://neolist:neolist_dev_change_me@localhost:5432/neolist \
  cargo test -p neolist-api --test api_integration
```

Android, desde `android/`: no hay Gradle wrapper y Gradle/JDK no están garantizados en `PATH`. Usa
JDK 17 + Gradle 9.3.1 (AGP 9.1.1, Kotlin 2.2.10 con Kotlin integrado) y ejecuta
`gradle :app:assembleDebug` o `gradle test`. Hay tests unitarios en `core:model`,
`core:domain`, `core:database` y `core:sync`; no hay tests instrumentados. Las versiones de dependencias viven en
`gradle/libs.versions.toml`, no inline en los módulos.

En este checkout el toolchain está en `~/.local/opt/jdk17` y `~/.local/opt/gradle-9.3.1`. Las
compilaciones incrementales son mucho más rápidas en el homelab (`10.0.1.10`), que tiene JDK 17,
SDK 37 y Gradle 9.3.1:

```bash
rsync -az --delete --exclude build --exclude .gradle --exclude local.properties \
  android/ 10.0.1.10:~/Proyectos/NeoLists/android/
ssh 10.0.1.10 "cd ~/Proyectos/NeoLists/android && \
  JAVA_HOME=~/.local/opt/jdk17 ANDROID_HOME=~/Android/Sdk \
  GIT_COMMIT=$(git rev-parse --short=12 HEAD) \
  ~/.local/opt/gradle-9.3.1/bin/gradle :app:assembleDebug"
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`; se instala con `adb install -r`.

**CI:** `.github/workflows/ci.yml` ejecuta fmt, clippy, tests e integración con PostgreSQL 16 en
backend, y build + tests unitarios en Android; `.github/workflows/release.yml` publica releases. Aun
así, el test de integración local sigue siendo obligatorio antes de un cambio de contrato.

## Versiones

No se sube la versión en cada cambio. `versionName`/`versionCode` de Android y `version` del workspace
Rust solo se mueven al **preparar una release**, no por commit:

- Durante el desarrollo, los cambios van a `android/CHANGELOG.md` bajo `## Unreleased`.
- Al publicar, se agrupan los cambios pendientes en una sola versión: minor si hay funcionalidad
  nueva, patch si solo hay correcciones. `versionCode` sube de uno en uno por release.
- Los cambios de solo documentación, CI o refactor sin efecto visible no justifican versión propia.
- Al cerrar la release se actualizan a la vez `android/app/build.gradle.kts`, `android/CHANGELOG.md`,
  `backend/Cargo.toml`, `README.md`, `PLAN.md` y `docs/operations.md`.

## Notas del backend

- Precedencia de configuración: las variables `NEOLIST_*` sobrescriben un TOML opcional cargado con
  `NEOLIST_CONFIG`; los valores por defecto son inseguros para desarrollo (bind `0.0.0.0:8080`,
  secreto JWT de desarrollo). `neolist.toml` está ignorado; parte de `neolist.toml.example`.
- Las migraciones se aplican al arrancar. `sqlx::migrate!("../../migrations")` las embebe en
  compilación: añade un fichero numerado, nunca edites una migración aplicada y recompila.
- SQL con `sqlx::query`/`query_scalar` enlazado en ejecución, no con las macros `query!`, para no
  necesitar `DATABASE_URL` al compilar. La dependencia `sqlx` necesita la feature `macros` (no solo
  `derive`) para resolver `sqlx::migrate!`.
- Contrato de sync: push devuelve estados por operación `applied`, `conflict_resolved` o `rejected`.
  El `SyncEngine` de Android compara esas cadenas; la idempotencia se basa en
  `(workspace_id, operation_id)` y `server_seq` sale de `sync_global_seq`. Mantén backend, docs y
  DTOs de Android alineados; `SyncDtoContractTest` protege el lado Android.
- Todas las rutas se registran en `neolist-api/src/lib.rs::build_router`; los handlers viven en
  `src/routes/`. Los errores son `{"error":{"code","message"}}`.
- Los IDs son UUIDv7 generados en el cliente para que la creación offline no requiera remapeo. Las
  marcas de tiempo son UTC. `uuid` está fijado a `=1.16.0` en el manifiesto del workspace.

## NeoID / OIDC

El login con NeoID es opcional y se configura con `NEOLIST_NEODID_ISSUER`,
`NEOLIST_NEODID_CLIENT_ID`, `NEOLIST_NEODID_REDIRECT_URI`, `NEOLIST_NEODID_SCOPES` y
`NEOLIST_NEODID_INSECURE_TLS` (solo para emisores con CA propia). Sin issuer, la app mantiene solo
contraseña local.

`NEOLIST_AUTH_MODE` (`both` por defecto) decide qué credenciales acepta el servidor: `local`, `neoid`
o ambas. Con `neoid`, `/auth/login` y `/auth/register` responden `403 LOCAL_AUTH_DISABLED` y el
servidor no arranca sin issuer y client id; la app lee `auth_providers` de `/v1/meta` y oculta el
formulario. El despliegue del homelab usa `neoid`.

- La app ejecuta Authorization Code + PKCE en una Custom Tab. La redirect es el loopback
  `http://127.0.0.1:53682/callback`, que la app escucha; NeoID solo permite HTTPS o loopback, no
  esquemas personalizados.
- La app envía el código y el verifier a `POST /v1/auth/neoid/exchange`. El backend canjea en NeoID,
  verifica el ID token (RS256 vía JWKS, issuer, audience y nonce) y aprovisiona o enlaza
  `auth_identities(provider = 'oidc_neoid', provider_subject = '<issuer>|<sub>')`. Un email
  verificado puede enlazar con una cuenta local existente.
- El cliente de NeoID es público (`client_id = neolist`), `require_pkce = true` y redirect loopback
  exacta.
- `GET /v1/auth/me` devuelve los proveedores enlazados; Spaces muestra "NeoID: connected" cuando
  existe `oidc_neoid`.
- NeoList sigue emitiendo su propio JWT de acceso de 15 minutos y refresh rotatorio de 30 días. Los
  tokens de NeoID solo se usan durante el intercambio y no se almacenan, así que un login con NeoID
  no alarga la sesión más allá de `refresh_token_ttl_days`.

## Notas de Android

- Invariante offline-first: una mutación local escribe su fila Room y su fila en `sync_operations`
  dentro de la misma `@Transaction`; el pull no sobrescribe entidades con operaciones pendientes.
- La base Room está en versión 11, con `exportSchema = false` y `fallbackToDestructiveMigration()`.
  Las migraciones viven en `NeoListDatabase.kt` (`MIGRATION_1_2` etiquetas, `2_3` subtareas, `3_4`
  recurrencia, `4_5` índices de completado, `5_6` índice de vencimiento para el calendario, `6_7`
  avatar de miembro, `7_8` hábitos como tareas, `8_9` hábitos, categorías y registros propios,
  `9_10` recordatorios locales de hábito, `10_11` retirada de `habit_entries`); cambiar entidades
  sin migración descarta datos locales.
- Los tokens y el `device_id` se guardan con Tink AEAD + Android Keystore + DataStore. No uses
  `EncryptedSharedPreferences`.
- La URL del servidor es configurable en ejecución con un interceptor de OkHttp; el
  `http://10.0.1.10:8080/` de Retrofit es solo un placeholder. La configuración de release prohíbe
  tráfico en claro; el source-set de debug permite HTTP para desarrollo en LAN.
- El tema Neo Material 3 usa una paleta fija; el color dinámico está desactivado por defecto. La
  Activity necesita el `Theme.NeoList` (NoActionBar) y el `Surface` raíz; sin ellos aparecen la
  ActionBar y el fondo de ventana con colores incorrectos.

## Idioma

Documentación y textos de producto en español. Identificadores, tablas, columnas, códigos de error
y código en inglés. En la app, todo texto visible pasa por los recursos de cadena; no se hardcodea
en Composables.
