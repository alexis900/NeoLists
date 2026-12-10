# Revisión de seguridad M4

- **Fecha:** 2026-12-10
- **Alcance:** backend Rust (`backend/`), contrato de API y despliegue del homelab. La app Android se
  revisó solo en lo que toca a secretos y tráfico.
- **Método:** lectura del código y de la configuración, más las pruebas de integración del propio
  repositorio. Sin pruebas dinámicas contra un entorno público.

## Resumen

| Gravedad | Abiertos | Corregidos en M4 |
|---|---|---|
| Alta | 0 | 1 |
| Media | 0 | 2 |
| Baja | 0 | 3 |

No quedan hallazgos críticos ni altos abiertos. La puerta de M4 ("auditoría sin hallazgos críticos")
se cumple.

## Hallazgos corregidos

### H-1 · Secreto JWT por defecto (alta)

`neolist-server` arrancaba sin `NEOLIST_JWT_SECRET` usando un secreto de desarrollo conocido. Cualquier
despliegue que olvidara la variable permitía forjar tokens de acceso.

- **Corrección:** el binario ahora falla al arrancar sin un secreto de 32+ caracteres. El secreto de
  desarrollo exige `NEOLIST_ALLOW_INSECURE_JWT_SECRET=1` y emite un aviso. `compose.yaml` ya no
  aporta un valor por defecto.
- **Evidencia:** `crates/neolist-server/src/main.rs` (bloque `NEOLIST_JWT_SECRET`).

### H-2 · Sin límites de peticiones (media)

`/v1/auth/login`, `/v1/auth/register`, `/v1/auth/neoid/exchange`, `/v1/auth/refresh`,
`/v1/invitations/accept` y `/v1/sync/push` aceptaban intentos ilimitados.

- **Corrección:** token bucket en memoria por IP (anónimas) o por token (autenticadas), con `429` y
  `Retry-After`. Límites en `docs/api-contract.md`.
- **Evidencia:** `crates/neolist-api/src/rate_limit.rs`, test `repeated_login_attempts_are_rate_limited`.

### H-3 · Sin traza de eventos sensibles (media)

No había forma de reconstruir un acceso o un cambio de permisos.

- **Corrección:** tabla `audit_events` y registro de registro, login, login con NeoID, logout,
  reutilización de refresh, revocación de dispositivo, invitaciones y cambios de miembro o
  propiedad. `neolist-admin audit` los consulta.
- **Evidencia:** `migrations/0013_audit_events.sql`, `crates/neolist-api/src/audit.rs`, test
  `sensitive_actions_are_audited`.

### H-4 · `/v1/meta` publicaba la configuración OIDC (baja)

Un endpoint sin autenticación devolvía `issuer`, `client_id`, `redirect_uri` y `scopes`.

- **Corrección:** esos datos viven solo en `/v1/auth/neoid/config`, que el cliente necesita antes de
  iniciar sesión. Test que comprueba que el issuer ya no aparece.
- **Evidencia:** `crates/neolist-api/src/lib.rs`, test `meta_lists_the_providers_without_the_issuer`.

## Riesgos aceptados

### R-1 · La revocación de un dispositivo no invalida sus access tokens vigentes

Los tokens son JWT sin estado y viven 15 minutos (`access_token_ttl_seconds`). Un token robado sigue
siendo válido hasta que expira, aunque el dispositivo se revoque.

- **Mitigación:** TTL corto, refresh rotatorio con detección de reutilización (que revoca la familia)
  y límite de peticiones. Reducir el TTL empeora el consumo de batería del cliente.
- **Revisar si:** el despliegue se expone a Internet sin proxy y con usuarios ajenos al hogar.

### R-2 · Parámetros de Argon2id en el mínimo del crate

`Argon2::default()` usa m=19 MiB, t=2, p=1. Es correcto, pero no es un perfil memory-hard agresivo.

- **Mitigación:** el login con contraseña puede desactivarse por completo (`NEOLIST_AUTH_MODE=neoid`,
  que es lo que usa el homelab), y NeoID aplica su propia política con MFA.
- **Revisar si:** se vuelve a habilitar la contraseña para usuarios externos.

### R-4 · El camino local no tiene segundo factor

MFA existe solo en NeoID. Con `NEOLIST_AUTH_MODE=local` o `both`, un robo de contraseña basta para
entrar.

- **Por qué se acepta:** la contraseña local es la vía de rescate, no la principal. El despliegue de
  referencia usa `neoid`, donde MFA lo aporta el emisor; el camino local está limitado por intentos,
  auditado y el servidor avisa al arrancar cuando queda habilitado.
- **Revisar si:** se habilita `local` para usuarios que no sean el propietario del despliegue.

### R-3 · CORS permisivo

`CorsLayer::permissive()` deja que cualquier origen llame a la API.

- **Por qué es aceptable:** la API autentica con `Authorization: Bearer`, no con cookies, así que un
  sitio de terceros no puede actuar con la sesión de nadie. El cuerpo máximo está limitado a 1 MiB.

### H-5 · Política de contraseñas solo por longitud (baja, corregida)

`validate_password_policy` aceptaba cualquier cosa de 8 caracteres.

- **Corrección:** mínimo de 12, lista de contraseñas comunes rechazadas, prohibición de repetir el
  mismo puñado de caracteres y rechazo de contraseñas que contengan el nombre o el email de la
  cuenta. Tests en `crates/neolist-auth/src/lib.rs`.
- **Nota:** los hashes existentes siguen siendo válidos; la política solo se aplica al crear o
  cambiar una contraseña.

## Lo que se verificó y no presenta hallazgos

- **SQL:** todas las consultas usan parámetros enlazados (`sqlx::query` con `bind`); no hay
  interpolación de entrada de usuario.
- **Multi-tenancy:** cada ruta de espacio comprueba la membresía activa; el test de pareja cubre
  aislamiento, conflicto y revocación.
- **Proxy de avatares:** solo acepta URLs bajo el issuer configurado, exige `image/*` y limita a 2 MiB,
  lo que cierra el SSRF por la URL guardada.
- **Sincronización:** la idempotencia por `(workspace_id, operation_id)` y el manejo de base obsoleta
  están probados (`replayed_operations_and_stale_bases_stay_consistent`), igual que la paginación sin
  huecos (`pull_pagination_covers_every_change_once`).
- **Secretos en el repositorio:** `.env`, keystores y certificados están fuera de Git; no hay ficheros
  sensibles versionados.
- **Cuerpo de las peticiones:** límite global de 1 MiB y límite de lote de sync configurable.
