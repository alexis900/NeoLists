# Seguridad y privacidad

Actualizado tras la auditoría de seguridad de 2026-12-15 (`docs/audits/security-review-2026-12-15.md`).

## Garantías

1. **Sin fuga entre usuarios.** Toda consulta, mutación y delta de pull filtra por
   `workspace_members` con `user_id = llamante` y `status = 'active'`. Los hábitos privados y sus
   categorías no se exponen a otros miembros.
2. **Espacio personal inviolable.** Un workspace `personal` tiene un solo miembro por restricción de
   base de datos y rechaza invitaciones en dominio y persistencia.
3. **Identidad modular.** `LocalPasswordProvider` con Argon2id (mínimo OWASP: `m=19456 KiB`, `t=2`,
   `p=1`) detrás de un puerto `IdentityProvider`. NeoID es un proveedor opcional que enlaza
   `(iss, sub)` en `auth_identities` sin alterar tareas, listas ni sync. Con
   `registration_mode = invite_only`, NeoID solo permite identidades ya enlazadas o cuentas activas.
4. **Autoridad del servidor.** La UI solo oculta; cada ruta valida membresía, rol y propiedad en el
   servidor. Los tokens JWT se validan contra `users.status` y `devices.revoked_at` en cada petición:
   desactivar una cuenta, revocar un dispositivo o hacer logout invalida su access token de inmediato.
5. **Entrada hostil.** Todo payload se valida en el borde (tipos, longitudes, rangos, UUIDs);
   SQL siempre parametrizado con `sqlx`; límite de cuerpo de 1 MiB y de lote de sync configurable.
   Un error SQL de validación se convierte en operación `rejected`, nunca en un 500 a mitad de lote.
6. **Superficie web restringida.** Sin CORS permisivo (los clientes móviles no lo necesitan); el
   panel `/admin` es same-origin, con CSP estricta, `nosniff`, `X-Frame-Options`, `Referrer-Policy`,
   `Permissions-Policy`, COOP/CORP, HSTS y caché `no-store`. Las mutaciones de admin rechazan
   `Origin`/`Sec-Fetch-Site` ajenos.

## Sesión y tokens

| Artefacto | Formato | Vida | Cliente | Servidor |
|---|---|---|---|---|
| Access token | JWT firmado (HS256) | 15 min | Memoria + DataStore cifrado | Verificación de firma + cuenta/dispositivo activos en BD |
| Refresh token | Opaco de 256 bits (`nlt_rt_…`) | 30 días, deslizante | DataStore cifrado con Tink + Keystore | SHA-256 en `refresh_sessions` |

**Rotación y reutilización:** cada login crea un `family_id` ligado a `(user_id, device_id)`. Cada
refresh emite un token nuevo de la misma familia y marca el anterior como rotado. Presentar un token
ya rotado revoca la familia entera y exige login de nuevo en ese dispositivo. El login local ejecuta
una verificación Argon2id ficticia cuando el email no existe para no filtrar su existencia por tiempo.

**Logout:** revoca el dispositivo (`devices.revoked_at`) y sus sesiones de refresco; el access token
deja de servir inmediatamente. Un límite de dispositivo ya perteneciente a otra cuenta se rechaza.

**NeoID:** el flujo OIDC se ejecuta en la app (PKCE S256, redirect loopback validado, `state` y
`nonce` aleatorios), pero el canje y la validación del ID token (RS256 contra JWKS, issuer,
audience y nonce) ocurren en el backend. El servidor solo descarga avatares del origen exacto del
issuer, con tipos `image/png|jpeg|webp|gif`, magic bytes comprobados y máximo 2 MiB. El `id_token`
necesario para el logout upstream se guarda en `neoid_logout_tokens` (texto claro dentro de
PostgreSQL; protege la BD, no la aplicación). Ver riesgos residuales.

## Administración web y panel

- `/admin` se sirve en el mismo binario, deshabilitado (`404`) sin `NEOLIST_ADMIN_TOKEN` (32+
  caracteres, también `[admin] token` o `_FILE`).
- El login intercambia el token por una sesión aleatoria en memoria de 12 h en una cookie
  `HttpOnly; Secure; SameSite=Strict`; el token se compara en tiempo constante y el login tiene
  límite de intentos por IP.
- `GET /admin/api/stats|users|workspaces|invitations|audit` y las mutaciones (activar/desactivar
  cuenta, revocar invitación, purga por perfil) exigen la cookie. Desactivar una cuenta revoca sus
  dispositivos y sesiones.
- La purga por perfil (admin o `POST /v1/workspaces/{id}/purge`) solo afecta a lo creado/propiedad
  del usuario elegido: hábitos, sus propios registros y sus propios recordatorios; nunca borra datos
  de otros miembros.
- La búsqueda de usuarios escapa `%`/`_` en `LIKE`.

## Límites, proxies y auditoría

- Token bucket en memoria con cota dura de claves (4096) para que un atacante no agote memoria ni
  CPU. Rutas anónimas (login, registro, refresh, invite accept, admin login) se cuentan por IP
  verificada; las autenticadas por token. Límites documentados en `docs/api-contract.md`.
- Solo se confía en `X-Forwarded-For` si el peer del socket está en `NEOLIST_TRUSTED_PROXIES`
  (red de Caddy). En cualquier otro caso se usa la IP del socket y se normaliza la cabecera antes de
  la auditoría. Se normalizan IPv4 mapeadas en IPv6.
- `audit_events` registra altas, login, logout, revocación de dispositivos, reutilización de refresh,
  invitaciones, cambios de miembro/propiedad, acciones del panel y purgas. Solo inserción.
- `/metrics` exige `Authorization: Bearer <NEOLIST_METRICS_TOKEN>` y responde `404` si no se
  configura. `X-Forwarded-For` no confiable no afecta a la auditoría.

## Base de datos y despliegue

- Rol de aplicación `neolist_app` (`LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE`) dueño de la base y
  del esquema, creado por `backend/init/01-app-role.sh`; el bootstrap `neolist` no lo usa la app.
  Contraseñas por `POSTGRES_PASSWORD`/`NEOLIST_APP_PASSWORD`, no hardcodeadas.
- El contenedor de la app corre como UID 10001 sin capacidades y con `no-new-privileges`; el proceso
  de build usa `cargo build --release --locked`.
- El puerto del compose se publica en `NEOLIST_BIND_IP` (por defecto `127.0.0.1`); en el homelab se
  expone la IP de LAN solo para Caddy y el acceso recomendado es HTTPS. `.dockerignore` excluye
  `.env`, `target/` y backups.
- CI y release usan permisos mínimos (`contents: read`), checkouts sin credenciales persistentes,
  acciones fijadas por SHA y borrado del keystore temporal al terminar.

## Cliente Android

1. **Almacenamiento de credenciales:** Tink (`AndroidKeysetManager`) con Android Keystore
   (`AES256_GCM`) sobre Jetpack DataStore. Modo biométrico opcional con RSA-OAEP + AES-GCM ligado a
   `BiometricPrompt.CryptoObject`. `allowBackup="false"` y reglas `backup_rules`/`data_extraction_rules`
   que excluyen todos los datos de backup en nube y transferencia dispositivo-a-dispositivo.
2. **Base de datos:** Room en SQLite con el cifrado de fichero del sistema (FBE, Android 10+) y el
   sandbox de la app; SQLCipher queda como opción futura.
3. **Logout y cambio de cuenta/servidor:** logout cancela trabajos de WorkManager, adquiere el lock
   de sync para limpiar Room, borra tokens, cachés, exportaciones y notificaciones. Si cambia la URL
   del servidor o se invalida la llave biométrica se limpia todo y se pide login de nuevo; nunca se
   envían tokens de un servidor a otro. Las llamadas públicas (`/v1/meta`, login, NeoID) no llevan
   `Authorization` ni heredan la URL de una sesión antigua. Una sesión expirada borra sus tokens.
4. **Privacidad en pantalla:** `FLAG_SECURE` en la actividad; widget y notificaciones no muestran
   contenido de la sesión bloqueada/cerrada y usan versión pública genérica en la pantalla de
   bloqueo. El widget exige permiso de sistema `BIND_APPWIDGET` para sus broadcasts.
5. **Transporte:** HTTPS obligatorio en release (`usesCleartextTraffic="false"`, `network_security_config`
   sin cleartext); HTTP solo en debug para LAN. Por defecto solo se confía en el almacén del sistema;
   la opción **Aceptar CAs instaladas por el usuario** (configuración del servidor / login) activa un
   `TrustManager` que incluye la CA interna del homelab y reinicia las conexiones TLS al cambiarla.
   Sin pinning dinámico porque el servidor es configurable.
6. **Restauración de backups:** lectura limitada a 5 MiB, validación de esquema, UUIDs, longitudes,
   enums y fechas antes de escribir; filas huérfanas se omiten. Exportaciones se escriben en
   `cache/exports` y se limpian al exportar de nuevo, al cerrar sesión o cambiar de cuenta.

## Riesgos residuales aceptados

| Riesgo | Mitigación / revisión |
|---|---|
| `chrono` marcado como no mantenido (RUSTSEC-2026-0543), sin versión segura | Sin CVE conocida; migración a `jiff`/`time` pendiente de un cambio dedicado |
| `id_token` de NeoID en claro en `neoid_logout_tokens` | Requerido para logout upstream; proteger backups/BD; valorar cifrado con clave dedicada |
| La app puede confiar en CAs de usuario si se activa el interruptor | Desactivado por defecto; necesario para la CA interna del homelab; usar solo en dispositivos propios |
| Room sin cifrado adicional | FBE de Android + sandbox; SQLCipher como opción futura |
| Logout desde pantalla de bloqueo biométrico sin sesión descifrada | Borra tokens/datos locales; el refresh de servidor caduca por TTL si no se pudo revocar |
| Sesión SSE abierta | Se corta al caducar el access token (máx. 15 min) y revalida cuenta/dispositivo/membresía en cada evento |
| Caddy no incluido en el repo | Debe mantener TLS y no exponer el puerto directo `NEOLIST_PORT` a redes no confiables |
