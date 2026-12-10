# Seguridad y privacidad

## Garantías

1. **Sin fuga entre usuarios.** Toda consulta, mutación y delta de pull filtra por
   `workspace_members` con `user_id = llamante` y `status = 'active'`.
2. **Espacio personal inviolable.** Un workspace `personal` tiene un solo miembro por restricción de
   base de datos y rechaza invitaciones en dominio y persistencia.
3. **Identidad modular.** `LocalPasswordProvider` con Argon2id (mínimo OWASP: `m=19456 KiB`, `t=2`,
   `p=1`, configurable) detrás de un puerto `IdentityProvider`. NeoID es un proveedor opcional que
   enlaza `(iss, sub)` en `auth_identities` sin alterar tareas, listas ni sync.

## Sesión y tokens

| Artefacto | Formato | Vida | Cliente | Servidor |
|---|---|---|---|---|
| Access token | JWT firmado (HS256) | 15 min | Memoria + DataStore cifrado | Verificación sin estado |
| Refresh token | Opaco de 256 bits (`nlt_rt_…`) | 30 días, deslizante | DataStore cifrado con Tink + Keystore | SHA-256 en `refresh_sessions` |

**Rotación y reutilización:** cada login crea un `family_id` ligado a `(user_id, device_id)`. Cada
refresh emite un token nuevo de la misma familia y marca el anterior como rotado. Presentar un token
ya rotado revoca la familia entera y exige login de nuevo en ese dispositivo.

**NeoID:** el flujo OIDC se ejecuta en la app (PKCE, redirect loopback), pero el canje y la
validación del ID token ocurren en el backend. Los tokens de NeoID no se almacenan ni alargan la
sesión de NeoList; solo se conserva el ID token necesario para el logout en NeoID, cifrado.

## Autorización

Se aplica en `neolist-domain` antes de tocar datos; la UI solo oculta, nunca decide:

1. **Guard de workspace:** toda operación verifica una fila `active` en `workspace_members`.
2. **Roles:** `viewer` solo lee y su push se rechaza con `INSUFFICIENT_ROLE`; `member` gestiona
   contenido; `admin` además invita y expulsa; `owner` administra y borra el espacio.
3. **Integridad de padre:** un `list_item` debe pertenecer al workspace de su lista; un asignado
   debe ser miembro activo del workspace de la tarea.

## Cliente Android

1. **Almacenamiento de credenciales:** Tink (`AndroidKeysetManager`) con Android Keystore
   (`AES256_GCM`) sobre Jetpack DataStore. Prohibido `EncryptedSharedPreferences` (descontinuado).
2. **Base de datos:** Room en SQLite con el cifrado de fichero del sistema (FBE, Android 10+) y el
   sandbox de la app. En un dispositivo rooteado con pantalla desbloqueada los ficheros son
   legibles; SQLCipher queda como opción futura con clave envuelta por Keystore.
3. **Logout y cambio de cuenta:** el logout revoca el refresh en servidor, cancela trabajos de
   WorkManager, borra tokens cifrados y limpia Room. Una sesión caducada **no** borra Room: al
   reautenticarse el mismo `user_id` conserva las ediciones offline. Cambiar de `user_id` avisa y
   limpia los datos del anterior.
4. **Transporte:** HTTPS obligatorio en release (`usesCleartextTraffic="false"`); HTTP solo en debug
   para LAN. La build de release confía en CAs instaladas por el usuario para aceptar la CA interna
   del homelab; es un trade-off aceptado hasta tener anclajes por host o pinning.

## Amenazas y mitigaciones

| Amenaza | Mitigación |
|---|---|
| Fuerza bruta de login o códigos de invitación | Argon2id, rate limiting (pendiente en M4), tokens de invitación de 128 bits hasheados con SHA-256 y caducidad |
| Teléfono perdido | `DELETE /v1/devices/{id}` revoca refresh de inmediato |
| Pareja maliciosa leyendo lo personal | Imposible por diseño: espacio personal de un miembro con guardas en BD y dominio |
| Inyección SQL | Consultas parametrizadas de SQLx |
| Payload de sync abusivo | Límite de 1 MiB, máximo 100 operaciones, longitudes con `CHECK` en dominio y PostgreSQL |
| Robo de refresh | Rotación por familia y revocación ante reutilización |
| Token de acceso caducado en pleno sync | Refresco único bajo `Mutex`; si falla, pausa sin perder datos |

## Pendiente (M4)

- Rate limiting por IP y cuenta en login, invitaciones y push.
- Auditoría de eventos sensibles.
- CORS: el router aplica hoy `CorsLayer::permissive()`; al no usar cookies el riesgo es menor, pero
  debe restringirse a orígenes conocidos.
- Revisión de seguridad y pruebas de caos de sincronización.
