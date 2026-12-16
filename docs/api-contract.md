# Contrato de API (`v1`)

- **Base:** `/v1`
- **Formato:** `application/json; charset=utf-8`
- **Fechas:** RFC 3339 / ISO-8601 en UTC (`2026-12-06T00:00:00Z`)
- **Identificadores:** UUIDv7 en texto
- **Autenticación:** `Authorization: Bearer <access_token>`

## Errores

```json
{
  "error": {
    "code": "WORKSPACE_ACCESS_REVOKED",
    "message": "You are no longer an active member of this workspace.",
    "details": { "workspace_id": "0193..." },
    "request_id": "req_0193..."
  }
}
```

Códigos HTTP: `400` validación, `401` token inválido o caducado, `403` prohibido o revocado,
`404` inexistente (se usa 404 también para no revelar recursos de otros), `409` conflicto de estado,
`429` límite de peticiones.

## Autenticación y sesión

### `POST /v1/auth/register`

Crea usuario, identidad local, workspace personal, dispositivo y refresh inicial.

```json
{
  "email": "alex@example.com",
  "password": "correct-horse-battery-staple",
  "display_name": "Alex",
  "device": { "id": "0193...", "name": "Pixel 8", "platform": "android", "app_version": "0.22.0" }
}
```

`201`:

```json
{
  "user": { "id": "0193...", "email": "alex@example.com", "display_name": "Alex", "avatar_color": "emerald" },
  "tokens": { "access_token": "eyJ...", "expires_in": 900, "refresh_token": "nlt_rt_..." }
}
```

El registro puede estar cerrado por `registration_mode = "invite_only"`: además de rechazar
`register`, `POST /v1/auth/neoid/exchange` solo permite identidades ya enlazadas o emails activos
existentes (no autoaprovisiona cuentas nuevas). Con `auth_mode = "neoid"` el registro y el login
local desaparecen (`403 LOCAL_AUTH_DISABLED`). Con `auth_mode = "local"` se rechaza
`POST /v1/auth/neoid/exchange` con `403 NEODID_DISABLED`.

### `POST /v1/auth/login`

Mismo cuerpo y respuesta que `register`, sin crear workspace. Extensible a proveedores externos.

### `POST /v1/auth/refresh`

Rota el refresh opaco y detecta reutilización por familia.

```json
{ "refresh_token": "nlt_rt_...", "device_id": "0193..." }
```

### `POST /v1/auth/logout`

Revoca el dispositivo indicado y todas sus sesiones de refresco; los access tokens de ese
dispositivo dejan de servir inmediatamente (`401 SESSION_REVOKED`). `204`.

### `GET /v1/devices` · `DELETE /v1/devices/{device_id}`

Lista dispositivos y revoca uno perdido de inmediato.

### `GET /v1/auth/me`

Devuelve el perfil y los proveedores enlazados (`local_password`, `oidc_neoid`). No expone el
`provider_subject`: la correlación con NeoID es por `(issuer, sub)` y, si un consumidor la necesita
en línea, irá en un endpoint de servicio aparte (ADR-0007).

### `GET /v1/auth/avatar`

Devuelve la imagen de perfil del usuario, proxificada desde NeoID. `404 AVATAR_NOT_FOUND` si no hay
imagen y `404 NEODID_DISABLED` si NeoID no está configurado.

La respuesta lleva `Cache-Control: private, max-age=300` y un `ETag` derivado de la URL de NeoID; con
`If-None-Match` el servidor responde `304`. Los bytes se guardan en memoria cinco minutos para no
volver a descargarlos en cada pantalla.

NeoID mantiene un token estable por identidad y sobrescribe los bytes al cambiar la foto, así que
`avatar_url` deja de caducar. Si aun así la URL guardada responde `404`, el servidor pone
`avatar_url = NULL` y devuelve `AVATAR_NOT_FOUND` en vez de `AVATAR_UNAVAILABLE`; la foto vuelve en el
siguiente login con NeoID, que reescribe `avatar_url`.

La caché del proxy dura cinco minutos y la app la iguala en memoria: una foto nueva se ve sin volver a
iniciar sesión, como mucho tras ese margen.

### `GET /v1/auth/neoid/config`

Configuración pública necesaria para iniciar el flujo OIDC en la app (issuer, client id, redirect y
scopes). Solo existe si NeoID está configurado.

### `POST /v1/auth/neoid/exchange`

Recibe `{code, code_verifier, nonce, device}` de la app, canjea en NeoID, valida el ID token
(RS256, issuer, audience, nonce), aprovisiona o enlaza la identidad y emite tokens propios.

## Límites de peticiones

Las rutas que cuestan una comprobación de credenciales, un intercambio con NeoID o un lote de
escrituras usan un token bucket en memoria: por IP en las anónimas y por token en las autenticadas.
Al agotar el cupo responden `429` con `Retry-After` en segundos:

```json
{ "error": { "code": "RATE_LIMITED", "message": "too many requests; retry later" } }
```

| Ruta | Límite |
|---|---|
| `POST /v1/auth/login`, `/v1/auth/register`, `/v1/auth/neoid/exchange` | 10/min |
| `POST /v1/auth/refresh` | 30/min |
| `POST /v1/invitations/accept` | 10/min |
| `POST /v1/sync/push`, `GET /v1/sync/pull` | 300/min |
| `GET /v1/sync/events` | 30/min |
| `GET /v1/auth/avatar` y avatares de miembros | 120/min |
| `POST /v1/workspaces/{id}/invitations` | 30/min |
| `POST /admin/api/login` | 10/min |
| `GET /readyz` | 120/min |

Las rutas anónimas se agrupan siempre por IP verificada (no por un `Authorization` arbitrario). Solo
se confía en `X-Forwarded-For` cuando el peer pertenece a `NEOLIST_TRUSTED_PROXIES`; si no, se usa la
IP del socket y se normaliza la cabecera para auditoría. El resto de lecturas no tiene límite propio.

## Workspaces, miembros e invitaciones

| Método y ruta | Permiso | Notas |
|---|---|---|
| `GET /v1/workspaces` | Autenticado | Espacios activos y rol del llamante |
| `POST /v1/workspaces` | Autenticado | Crea un `shared`; rechaza un segundo personal |
| `PATCH /v1/workspaces/{id}` | `owner` o `admin` | Nombre e icono; incrementa `server_seq` |
| `DELETE /v1/workspaces/{id}` | `owner` de `shared` | Soft delete, revoca membresías e invitaciones |
| `POST /v1/workspaces/{id}/transfer` | `owner` | Transfiere la propiedad a un miembro activo |
| `POST /v1/workspaces/{id}/purge` | Miembro | `{ "entity": "tasks"\|"habits"\|"lists" }`; soft delete solo de lo creado por el llamante (`deleted` en la respuesta) |
| `GET /v1/workspaces/{id}/members` | Miembro | Incluye `has_avatar` |
| `GET /v1/workspaces/{id}/members/{user_id}/avatar` | Miembro | Proxy de la imagen de NeoID con `ETag` y caché; `404 AVATAR_NOT_FOUND` o `NEODID_DISABLED` |
| `GET /v1/workspaces/{id}/invitations` | `owner` o `admin` | Solo pendientes; el código nunca se vuelve a mostrar |
| `POST /v1/workspaces/{id}/invitations` | `owner` o `admin` | Devuelve el código una vez; email best effort |
| `DELETE /v1/workspaces/{id}/invitations/{invitation_id}` | `owner` o `admin` | `204` |
| `POST /v1/invitations/accept` | Autenticado | `{invite_code}` |
| `DELETE /v1/workspaces/{id}/members/{user_id}` | `owner`/`admin` o uno mismo | Expulsar o salir; el último owner no puede salir |

Al crear una invitación con email y gateway de correo configurado, NeoList pide a NeoID que la
entregue. El fallo del gateway nunca invalida la invitación.

## Sincronización

La app muta en local y sincroniza solo por lotes push/pull. No hay endpoints REST de CRUD de tareas
ni de listas: el único camino de datos es la sincronización.

### `POST /v1/sync/push`

Máximo 100 operaciones.

```json
{
  "device_id": "0193...",
  "operations": [
    {
      "operation_id": "0193b1...",
      "workspace_id": "0193a0...",
      "entity_type": "task",
      "entity_id": "0193b2...",
      "op_type": "create",
      "base_version": null,
      "client_timestamp": "2026-12-06T00:15:00Z",
      "payload": {
        "title": "Recoger el pedido de la farmacia",
        "notes": "",
        "status": "open",
        "priority": "medium",
        "due_at": "2026-12-06T18:00:00Z",
        "assigned_to_user_id": "0193u2...",
        "position": 1000.0,
        "label_ids": ["0193c0..."],
        "parent_task_id": null,
        "recurrence": null,
        "deadline_at": "2026-12-08T18:00:00Z",
        "reminder_at": "2026-12-06T17:30:00Z",
        "location_name": "Farmacia del centro",
        "attachment_url": "https://example.test/receta.pdf"
      }
    },
    {
      "operation_id": "0193b3...",
      "workspace_id": "0193a0...",
      "entity_type": "list_item",
      "entity_id": "0193c9...",
      "op_type": "update",
      "base_version": 4,
      "client_timestamp": "2026-12-06T00:16:10Z",
      "payload": { "is_checked": true }
    }
  ]
}
```

Las tareas aceptan además `op_type: "restore"`, que limpia `deleted_at`. Las subtareas se restauran
por separado.

Respuesta `200`:

```json
{
  "results": [
    { "operation_id": "0193b1...", "status": "applied", "entity_version": 1, "server_seq": 412, "conflict": null },
    { "operation_id": "0193b3...", "status": "applied", "entity_version": 5, "server_seq": 413, "conflict": null }
  ],
  "latest_server_seq": 413
}
```

Estados por operación:

- `applied`: aplicada o replay idempotente de un `operation_id` ya procesado.
- `conflict_resolved`: `base_version` obsoleto; el servidor aplicó su política y devuelve la entidad
  autoritativa en `conflict.server_entity`.
- `rejected`: error de autorización (`WORKSPACE_ACCESS_REVOKED`, `INSUFFICIENT_ROLE`), padre
  inválido (`LIST_NOT_FOUND`) o validación (`VALIDATION_ERROR`). No se reintenta a ciegas.

Los campos anulables (`due_at`, `assigned_to_user_id`, `deadline_at`, `reminder_at`,
`location_name`, `attachment_url`, `archived_at`, `quantity_text`, `category`) se limpian con `null`
explícito; omitirlos deja el valor actual. `location_name` admite hasta 200 caracteres imprimibles y
`attachment_url` debe ser una URL `http(s)` de hasta 2048 caracteres sin espacios.

### `GET /v1/sync/events` (SSE)

`text/event-stream` de larga duración. Emite `event: sync` con el workspace cuando un push cambia un
espacio del llamante. Solo se mantiene en primer plano; si falla, el cliente vuelve a polling.

### `GET /v1/sync/pull?cursor=400&limit=200`

Devuelve deltas de todos los workspaces con membresía activa (`server_seq > cursor`).

```json
{
  "cursor": 400,
  "next_cursor": 413,
  "has_more": false,
  "full_resync_required": false,
  "revoked_workspace_ids": [],
  "changes": {
    "workspaces": [],
    "workspace_members": [],
    "tasks": [],
    "lists": [],
    "list_items": [],
    "labels": [],
    "habits": [],
    "habit_categories": [],
    "habit_completions": [],
    "habit_reminders": []
  }
}
```

- **Etiquetas:** las tareas llevan `label_ids`; las etiquetas son entidades de workspace con nombre
  único sin distinguir mayúsculas.
- **Subtareas:** `parent_task_id` en el mismo workspace, un solo nivel; borrar el padre genera
  tombstones con nuevo `server_seq`.
- **Recurrencia:** `daily`, `weekdays`, `weekly`, `monthly`, `yearly`; requiere `due_at`.
- **Campos extra:** `deadline_at` (fecha límite distinta de `due_at`), `reminder_at` (instante del
  recordatorio; el cliente usa `due_at` si falta) y `location_name`/`attachment_url`.
- **Hábitos:** entidades propias, ver [Hábitos](#hábitos).
- **Cursor antiguo:** si el cursor queda por debajo del suelo de compactación (retención de
  tombstones de 90 días), devuelve `full_resync_required: true` y `next_cursor` con ese suelo. El
  cliente vacía su copia local (respetando la cola de operaciones pendientes) y repite la petición con
  `cursor=0&reset=true`; `reset` salta el control una vez y devuelve el delta completo de lo que sigue
  vivo.

## Hábitos

Los hábitos son entidades propias, no tareas. Se sincronizan por el mismo push/pull que el resto.

### `habit`

- `create`, `update`, `delete` (tombstone). Solo el dueño o un `admin` del workspace puede
  modificarlo; `delete` respeta la misma regla.
- Payload: `name` (1–120), `description`, `icon_key`, `color_key`, `kind` (`build`/`quit`), `unit`
  (1–24), `target` (1–100000), `goal_scope` (`individual`/`collective`), `frequency`
  (`daily`/`weekly`/`monthly`/`custom`), `days_of_week` (1–7), `times_per_period`, `interval_days`,
  `starts_on`, `ends_on`, `status` (`active`/`paused`/`archived`), `category_id`.
- `category_id` debe existir en el mismo workspace; si no, `CATEGORY_NOT_FOUND`.

### `habit_category`

- `create`, `update`, `delete`. Cada categoría pertenece a quien la crea: otro miembro recibe
  `FORBIDDEN` al intentar renombrarla o borrarla.
- Payload: `name` (1–40), `color_key`.

### `habit_completion`

- `create`, `update`, `delete`. El registro es del autor (`user_id` = quien lo crea) y solo el autor
  puede corregirlo o borrarlo; el resto recibe `FORBIDDEN`. Son aditivos: dos registros del mismo día
  suman, y una corrección deja el histórico de `server_seq`.
- Payload: `habit_id`, `completed_on` (fecha local del cliente, entre ayer y hace 31 días),
  `timezone` (IANA, máx. 64), `amount` (1–100000), `note` (máx. 280).
- El hábito debe existir y no estar borrado en ese workspace (`HABIT_NOT_FOUND`).

### `habit_reminder`

- `create`, `update`, `delete`. Un recordatorio por hábito y **miembro** (`habit_id` + el usuario del
  token): cada miembro tiene su horario, sincronizado entre sus dispositivos, y cada dispositivo
  programa su alarma local. `delete` deja tombstone; el de un miembro no afecta a otro.
- Payload: `hour` (0–23), `minute` (0–59), `days` (1–7, vacío = todos los días), `enabled`.
- El hábito debe existir en el workspace y no estar borrado (`HABIT_NOT_FOUND`).

### `GET /v1/habits/progress?workspace_id=&from=&to=`

Agregados calculados al vuelo desde los registros vivos (`deleted_at IS NULL`, `amount > 0`) del
periodo, para cualquier miembro activo del workspace (`403` si no lo es). `from`/`to` son fechas y el
periodo no puede pasar de un año.

```json
{
  "from": "2026-12-01",
  "to": "2026-12-11",
  "habits": [
    {
      "habit_id": "0193d0...",
      "name": "Caminar",
      "kind": "build",
      "unit": "km",
      "target": 5,
      "goal_scope": "individual",
      "total_amount": 5,
      "goal_amount": 10,
      "ratio": 0.5,
      "members": [
        { "user_id": "0193u1...", "display_name": "Alex", "amount": 3, "days": 1, "ratio": 0.6 },
        { "user_id": "0193u2...", "display_name": "Sam", "amount": 2, "days": 1, "ratio": 0.4 }
      ]
    }
  ]
}
```

- `goal_scope: individual`: cada miembro tiene su propio objetivo; `goal_amount` es el objetivo por
  el número de miembros.
- `goal_scope: collective`: el objetivo es compartido; `goal_amount` es `target`.
- `ratio` se recorta a `1.0` y es `null` si el hábito no tiene objetivo. Todos los miembros activos
  aparecen, con ceros si no registraron nada.

## Preferencias

- `GET /v1/preferences`: `{"theme":"system","default_due_hour":9,"week_start":"monday","default_task_view":"all","accent_color":"coral"}`.
- `PUT /v1/preferences`: `theme` obligatorio (`system | light | dark`), resto opcional;
  `default_due_hour` 0..23, `week_start` (`monday | sunday`), `default_task_view`
  (`today | all | calendar`), `accent_color` (`system | coral | emerald | blue | indigo | violet | amber | rose | teal`),
  `relative_dates` (booleano, `true` por defecto), `day_start_hour` (0–23, `0` por defecto),
  `nav_tab_order` (permutación de `tasks,habits,lists,spaces`), `hidden_nav_tabs` (subconjunto
  separado por comas), `nav_task_badge` (booleano, `true` por defecto), `fab_position`
  (`left | center | right`, `right` por defecto) y `quick_add_actions` (pares `acción:0|1`
  separados por comas, con todas las acciones una sola vez y en orden). Acciones:
  `space`, `assignee`, `priority`, `date`, `reminder`, `labels`, `deadline`, `location`,
  `attachment`.

## Administración web

Servidas por el mismo binario bajo `/admin`. Requieren `NEOLIST_ADMIN_TOKEN` (env o `[admin] token`);
sin él responden `404`. Tras `POST /admin/api/login` con `{"token":"..."}` se emite una cookie de
sesión `neolist_admin` (`HttpOnly`, `Secure`, `SameSite=Strict`, 12 h), que el resto de rutas exige.
Las mutaciones rechazan peticiones con `Origin`/`Sec-Fetch-Site` de otro origen con
`403 CROSS_ORIGIN_REQUEST`. El login comparte el límite de intentos de `/v1/auth/login`.

| Ruta | Efecto |
|---|---|
| `GET /admin` | Panel web (redirige a `/admin/` para funcionar bajo subpath) |
| `POST /admin/api/login` · `POST /admin/api/logout` | Abrir o cerrar sesión de administración |
| `GET /admin/api/stats` | Contadores de la instancia (usuarios, espacios, tareas, hábitos, dispositivos, BD) |
| `GET /admin/api/users?q=` · `POST /admin/api/users/{id}/status` | Listado y activar/desactivar cuentas; desactivar revoca dispositivos y sesiones |
| `GET /admin/api/workspaces` | Espacios activos con propietario y contadores |
| `GET /admin/api/invitations` · `POST /admin/api/invitations/{id}/revoke` | Invitaciones pendientes y revocación |
| `GET /admin/api/audit` | Últimos 150 eventos de auditoría |
| `POST /admin/api/purge` | `{ "user_id", "workspace_id", "entity": "tasks"\|"habits"\|"lists" }`; soft delete solo de lo creado por ese usuario, auditado como `admin.profile_purged` |

## Salud y metadatos

| Ruta | Contenido |
|---|---|
| `GET /healthz` | Liveness `200` |
| `GET /readyz` | Readiness con ping a PostgreSQL (`200`/`503`) |
| `GET /v1/meta` | `service`, `version`, proveedores de auth habilitados por `auth_mode` y tamaño máximo de push |
| `GET /v1/help?lang=es\|en` | Documento de ayuda en Markdown (`text/markdown; charset=utf-8`); por defecto inglés si no se indica `lang` ni `Accept-Language`; lee `es.md`/`en.md` de `NEOLIST_HELP_DIR` con copia embebida de respaldo |
| `GET /metrics` | Texto Prometheus (peticiones, push, avatares, tareas, sync); requiere `Authorization: Bearer <NEOLIST_METRICS_TOKEN>` y responde `404` si no está configurado |

> `GET /v1/meta` es público y no incluye la configuración OIDC: `issuer`, `client_id`, `redirect_uri`
> y `scopes` solo viven en `GET /v1/auth/neoid/config`, que la app necesita antes de iniciar sesión.
> `GET /v1/help` también es público y puede actualizarse editando los Markdown del servidor sin
> publicar una nueva versión de la app; la app cachea la última copia descargada por idioma.
