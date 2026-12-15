# Auditoría de seguridad — 2026-12-15

- **Alcance:** backend Rust (`backend/`), panel web `/admin`, base de datos y despliegue Compose,
  CI/release y app Android (`android/`).
- **Método:** revisión estática completa del árbol más pruebas unitarias e integración del
  repositorio (`cargo test --workspace`, integración con PostgreSQL, `cargo clippy -D warnings`,
  `cargo deny check advisories`, `gradle test`, `gradle :app:assembleDebug`). No se ejecutó pentest
  externo ni prueba dinámica contra producción salvo comprobaciones locales descritas al final.
- **Base:** commit `c2defa3` (0.35.0 / backend 0.26.0); las correcciones van en esta rama.
- **Veredicto:** PASS con riesgos residuales documentados al final.

## Hallazgos corregidos

| ID | Severidad | Área | Hallazgo | Corrección |
|---|---|---|---|---|
| SE-01 | Alta | Backend | `/metrics` público sin token y comparación no constante | Endpoint `404` sin `NEOLIST_METRICS_TOKEN`; comparación en tiempo constante |
| SE-02 | Alta | Backend | Rate limit evadible con `Authorization: Bearer` aleatorio y mapa de buckets sin cota | Bucket por IP en rutas anónimas, por token solo en `/v1/*` autenticadas; cota dura de 4096 claves; hash completo |
| SE-03 | Alta | Backend | `X-Forwarded-For` confiado sin validar el proxy | `NEOLIST_TRUSTED_PROXIES` (CIDR), normalización de IPv4 mapeada, cabecera reescrita antes de auditoría |
| SE-04 | Alta | Android | Residuo de DB/cachés del usuario anterior al invalidarse la llave biométrica | `clearInvalidatedSession` ejecuta logout/limpieza completa (Room, cachés, avisos, exportaciones, workers) |
| SE-05 | Alta | Android | `changeServer` enviaba tokens al servidor nuevo y no limpiaba datos | Cambio de servidor revoca/limpia la sesión local y exige login; rutas públicas nunca heredan Bearer ni URL antigua |
| SE-06 | Alta | Backend/DB | SSRF de avatar por prefijo de URL (`issuer.evil`, `issuer@evil`), SVG activo y lectura sin cota | Validación estricta de origen/ruta, allowlist PNG/JPEG/WebP/GIF + magic bytes, lectura limitada a 2 MiB |
| SE-07 | Media | Backend | CORS permisivo global | Eliminado `CorsLayer`; cabeceras de seguridad globales (nosniff, HSTS, Referrer-Policy, X-Frame-Options, Permissions-Policy, COOP/CORP, `no-store`) |
| SE-08 | Media | Backend | Logout no invalidaba el access token; dispositivos revocados seguían usando JWT hasta 15 min | `AuthUser` valida cuenta activa y dispositivo no revocado en cada petición; logout marca el dispositivo revocado; test negativo |
| SE-09 | Media | Backend/Admin | Cookie de admin sin `Secure` por HTTP, sin validación explícita de origen, token corto permitido | Cookie siempre `Secure`, middleware same-origin/`Sec-Fetch-Site`, token mínimo 32, búsqueda `LIKE` escapada, redirect `/admin` respeta deshabilitado |
| SE-10 | Media | Backend/Sync | Paginación de pull podía saltar deltas si una membresía revocada tenía `server_seq` mayor | Secuencias de membresías revocadas incluidas en la ventana paginada; test de regresión |
| SE-11 | Media | Backend/Sync | `invite_only` no bloqueaba autoaprovisionamiento por NeoID | `neoid/exchange` exige identidad enlazada o cuenta activa existente en `invite_only` |
| SE-12 | Media | Backend/Sync | Clasificación/precio de categorías de hábitos y purga de hábitos de otros | Pull filtra categorías por dueño o uso en hábito compartido/propio; purga de hábitos solo borra registros y recordatorios propios |
| SE-13 | Media | Backend/Sync | Payloads de sync incompletos provocaban errores SQL 500 a mitad de lote | Validación de `quantity_text`, `category`, `color_key`, `position`, hábitos, `icon_key`, fechas/notas en update; errores de BD ya no se filtran al cliente |
| SE-14 | Media | Backend | Carrera de idempotencia en push y eventos SSE de operaciones rechazadas/ajenas | `pg_advisory_xact_lock` por operación, ledger filtrado por usuario, eventos solo de operaciones aceptadas, SSE revalida cuenta/dispositivo y caduca |
| SE-15 | Media | Backend/Config | Configuración permisiva: TOML corrupto ignorado, `auth_mode` desconocido → `both`, `invite_only` con espacios → `open`, TTLs sin rango | Arranque fail-closed con errores explícitos y rangos validados; `AuthMode::parse` estricto; test unitario |
| SE-16 | Media | Backend/Auth | `device.id` ajeno ensuciaba sesiones; reutilización de dispositivo resucitaba `revoked_at` sin control | `upsert_device ... RETURNING id` y rechazo si el dispositivo pertenece a otra cuenta |
| SE-17 | Media | Backend | Endpoints sensibles/abusables sin rate limit (pull, SSE, avatares, invitaciones) | Nuevos cupos por ruta y pruebas de política |
| SE-18 | Media | Backend/Admin | `neolist-admin set-password` generaba ~42 bits reales por truncado de UUIDv7 | CSPRNG alfanumérico de 20 caracteres (~119 bits); revoca dispositivos/sesiones tras el rescate |
| SE-19 | Media | Android | Bloqueo biométrico no ocultaba widget/notificaciones; sin `FLAG_SECURE` | Widget oculta tareas sin sesión; notificaciones con versión pública y `VISIBILITY_PRIVATE`; `FLAG_SECURE`; widget protegido con `BIND_APPWIDGET` |
| SE-20 | Media | Android | Backup JSON sin límites ni validación | Lectura acotada a 5 MiB, validación de esquema/UUID/longitudes/enums/fechas, omisión de huérfanos; tests negativos |
| SE-21 | Media | Android | OIDC aceptaba issuer/redirect arbitrarios y callback abortable por error antes de `state` | Issuer HTTPS validado, redirect loopback con puerto/path, `state` antes de `error`, rechazo de conexiones no loopback, lectura de línea acotada; tests unitarios |
| SE-22 | Media | Android | Exportaciones y cachés sobrevivían a logout/cambio de cuenta; logout competía con sync | `clearLocalData` bajo el mutex de sync, cancelación de WorkManager, borrado de exportaciones/notificaciones/cachés y limpieza al exportar |
| SE-23 | Media | Android | Logging HTTP activo en release; SSE sin sesión contactaba el placeholder HTTP | Logging solo en `BuildConfig.DEBUG` con `Authorization` redactado; SSE solo con sesión firmada y placeholder HTTPS |
| SE-24 | Media | Android | `Validation` aceptaba HTTP a hosts remotos y credenciales/query en URL | Solo HTTP para hosts locales; sin userinfo/query/fragment; test unitario |
| SE-25 | Baja | Backend/NeoID | Perfil de sesión filtraba email por tiempo; `DevicePayload` sin límite de versión; webhook de correo seguía redirects | Verificación Argon2 ficticia, validación de `app_version`/controles, `redirect::Policy::none` |
| SE-26 | Baja | Backend/Auth | `id_token` de NeoID en claro no coincidía con el modelo de seguridad | Documentado como riesgo residual (la BD debe protegerse; cifrado dedicado pendiente) y corregido el modelo |
| SE-27 | Baja | Backend/BD | Contenedor root, base mutable, `cargo build` sin `--locked`, contraseña de PostgreSQL hardcodeada, puerto expuesto en todas las interfaces, sin `.dockerignore` | Dockerfile multi-stage con `rust:1.95-bookworm`, `--locked`, usuario UID 10001 no root; Compose con `POSTGRES_PASSWORD` obligatoria, `NEOLIST_APP_PASSWORD` y rol de app `neolist_app` sin superuser/createdb/createrole, `NEOLIST_BIND_IP`, `no-new-privileges` + `cap_drop: ALL`; `.dockerignore` |
| SE-28 | Baja | CI/Release | Acciones mutables sin SHA, token persistente en checkout, keystore temporal no limpiado | Acciones fijadas por commit SHA, `persist-credentials: false`, `permissions: contents: read` y `contents: write` solo en el job de release, limpieza `if: always()` |
| SE-29 | Baja | Android | `allowBackup=false` sin reglas explícitas D2D/OEM | `backup_rules.xml` y `data_extraction_rules.xml` excluyendo todos los dominios |
| SE-30 | Baja | Dependencias | `serde_json` 1.0.154 con RUSTSEC-2026-0649/0650/0659 y crates `serde*` yanked | `cargo update` a `serde_json 1.0.157` / `serde 1.0.230`; `cargo deny` sin vulnerabilidades conocidas restantes |

## Verificación ejecutada

- Backend: `cargo fmt --all -- --check`, `cargo clippy --workspace --all-targets -- -D warnings`,
  `cargo test --workspace`, integración `18 passed` (incluye tests nuevos de logout/revocación,
  paginación con membresía revocada, rate limit con Bearer falso, admin cross-origin, purga aislada,
  desactivación de cuenta, dispositivo y métricas).
- `cargo deny check advisories`: única alerta restante `chrono` no mantenido (RUSTSEC-2026-0543, sin
  versión corregida).
- Android: `gradle test :app:assembleDebug --rerun-tasks` (62 tests, 0 fallos) y
  `gradle :app:assembleRelease` con firma de release.
- Panel admin servido por `neolist-server` bajo HTTPS/Caddy con cookie `Secure`; se verificó login,
  rechazo cross-origin y carga de assets en local.
- No se ejecutaron pruebas de penetración ni escaneos dinámicos de terceros.

## Riesgos residuales

1. `chrono` no mantenido (RUSTSEC-2026-0543); sin CVE conocida, migración a `jiff`/`time` como
   cambio dedicado.
2. `id_token` de NeoID en `neoid_logout_tokens` en texto claro; requiere acceso controlado a
   PostgreSQL/backups o cifrado dedicado en una iteración futura.
3. La build Android de release confía en CAs de usuario por decisión explícita para la CA interna
   del homelab; no hay pinning porque el servidor es configurable. Usar solo en dispositivos propios.
4. Room depende del cifrado de fichero de Android (FBE); SQLCipher queda como opción futura.
5. Logout desde la pantalla de bloqueo biométrico sin sesión descifrada borra los tokens y datos
   locales, pero no puede revocar el refresh upstream; caduca por TTL.
6. El proxy Caddy y el firewall del host están fuera del repositorio; `NEOLIST_PORT` sigue siendo
   HTTP directo si se expone fuera de la red de confianza.
