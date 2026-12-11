# Modelo de datos

## Principios

1. **Aislamiento por workspace.** Cada usuario tiene exactamente un workspace `personal`
   (creado al registrarse) y 0..N `shared` de 2..N miembros. Toda tarea y lista tiene
   `workspace_id` no nulo.
2. **Invariante personal:** un workspace `personal` nunca tiene más de un miembro activo ni acepta
   invitaciones; por tanto, sus recursos no son accesibles por otra identidad.
3. **Propiedad, visibilidad y asignación son conceptos distintos:**
   - Propiedad: `created_by_user_id` / `owner_user_id`.
   - Visibilidad: `private` en personal; `workspace` en compartido (todos los miembros activos ven
     todo; no hay elementos privados dentro de un espacio compartido).
   - Asignación: `assigned_to_user_id` opcional en tareas, ortogonal a la visibilidad.
4. **Identificadores y tiempo.** Claves UUIDv7 en cliente; marcas de tiempo UTC
   (`TIMESTAMPTZ` en PostgreSQL, epoch/Instant en dominio).
5. **Borrado lógico y metadatos de sync.** Las entidades sincronizadas usan `deleted_at`; cada una
   mutable lleva `version` (detección optimista), `server_seq` (cursor de pull) y
   `updated_by_user_id`/`updated_by_device_id` (atribución).

## Tenancy

El límite de tenancy y de autorización es `workspace`; las organizaciones de NeoID no participan. El
vínculo con NeoID es por usuario en `auth_identities` (`provider = 'oidc_neoid'`,
`provider_subject = '<issuer>|<sub>'`), nunca por organización. Ver
[ADR-0007](adr/0007-tenancy-workspaces-vs-neoid-organizations.md).

## Entidades

### `users`

Cuenta de NeoList.

`id`, `email` (único, minúsculas; obligatorio para auth local), `display_name` (1..80),
`avatar_color`, `status` (`active | disabled`), `created_at`, `updated_at`.

### `auth_identities`

Desacopla la cuenta del método de autenticación.

`id`, `user_id`, `provider` (`local_password | oidc_neoid`), `provider_subject`
(email en local; `iss|sub` en OIDC), `password_hash` (PHC Argon2id, solo local), `created_at`,
`updated_at`. Único `(provider, provider_subject)`.

### `devices`

Instalación Android o cliente, para cursores y revocación.

`id` (UUIDv7 generado por la app y guardado cifrado), `user_id`, `name`, `platform`
(`android | web | cli`), `app_version`, `last_seen_at`, `revoked_at`, `created_at`.

### `refresh_sessions`

Refresh rotatorio ligado a dispositivo, con detección de reutilización.

`id`, `user_id`, `device_id`, `family_id`, `token_hash` (SHA-256; nunca el token en claro),
`expires_at`, `rotated_at`, `revoked_at`, `created_at`.

### `workspaces`

`id`, `kind` (`personal | shared`), `name` (1..80), `icon_key`, `owner_user_id`, `version`,
`server_seq`, `created_at`, `updated_at`, `deleted_at`. Índice único parcial: un solo workspace
personal activo por usuario.

### `workspace_members`

`id`, `workspace_id`, `user_id`, `role` (`owner | admin | member | viewer`), `status`
(`active | removed | left`), `joined_at`, `version`, `server_seq`, `updated_at`, `deleted_at`.
Único `(workspace_id, user_id)` entre los activos.

| Rol | Puede |
|---|---|
| `owner` | Todo, incluido borrar el espacio y transferir la propiedad |
| `admin` | Invitar y expulsar `member`/`viewer`; gestionar tareas y listas |
| `member` | Crear, editar, completar y borrar tareas y listas |
| `viewer` | Solo lectura |

### `invitations`

`id`, `workspace_id` (solo `shared`), `invited_by_user_id`, `invited_email` (opcional; nulo =
enlace o código), `role` (`admin | member | viewer`; nunca `owner`), `token_hash`,
`status` (`pending | accepted | revoked | expired`), `accepted_by_user_id`, `expires_at`,
`created_at`, `updated_at`.

### `tasks`

`id`, `workspace_id`, `created_by_user_id`, `assigned_to_user_id` (miembro activo),
`parent_task_id`, `recurrence` (`daily | weekdays | weekly | monthly | yearly`, requiere `due_at`),
`updated_by_user_id`, `title` (1..300), `notes` (≤10 000), `status` (`open | completed`),
`priority` (`none | low | medium | high`), `due_at`, `completed_at`, `completed_by_user_id`,
`position`, `version`, `server_seq`, `created_at`, `updated_at`, `deleted_at`.

- **Subtareas:** una tarea con `parent_task_id` es subtarea. Solo un nivel: una subtarea no puede
  tener subtareas y una tarea con subtareas no puede convertirse en subtarea. Borrar el padre
  propaga el borrado lógico a las subtareas.
- **Recurrencia:** al completar una tarea recurrente, `due_at` avanza a la siguiente ocurrencia y
  `status` sigue `open`; el cliente reprograma el recordatorio.

### `labels` y `task_labels`

`labels`: `id`, `workspace_id`, `name` (1..40, único por workspace sin distinguir mayúsculas),
`color_key`, `version`, `server_seq`, timestamps y `deleted_at`.

`task_labels`: `(task_id, label_id)` con `workspace_id` denormalizado; ambos extremos deben
pertenecer al mismo workspace.

### `lists`

`id`, `workspace_id`, `created_by_user_id`, `updated_by_user_id`, `title` (1..120),
`kind` (`checklist | shopping`), `color_key`, `archived_at`, `version`, `server_seq`, timestamps y
`deleted_at`.

### `list_items`

`id`, `list_id`, `workspace_id` (denormalizado para autorizar y hacer pull sin unir con `lists`),
`created_by_user_id`, `updated_by_user_id`, `label` (1..240), `quantity_text` (≤40),
`category` (≤60), `is_checked`, `checked_at`, `checked_by_user_id`, `position`, `version`,
`server_seq`, timestamps y `deleted_at`.

### Operaciones de sync

**Outbox en Android (`sync_operations`):** `operation_id` (UUIDv7, clave de idempotencia),
`workspace_id`, `entity_type` (`task | list | list_item | workspace | label`), `entity_id`,
`op_type` (`create | update | delete`), `base_version`, `payload_json`, `status`
(`pending | in_flight | conflict | failed_permanent`), `retry_count`, `last_error`, `created_at`.

**Ledger en servidor (`sync_operation_ledger`):** `(workspace_id, operation_id)` como clave,
`user_id`, `device_id`, `entity_type`, `entity_id`, `op_type`, `result_status`
(`applied | conflict_resolved | rejected`), `resulting_version`, `resulting_server_seq`,
`response_json` (resultado cacheado), `processed_at`.

## Matriz de autorización

| Acción | Personal | Shared `owner` | `admin` | `member` | `viewer` | No miembro |
|---|---|---|---|---|---|---|
| Leer tareas y listas | Sí | Sí | Sí | Sí | Sí | 403/oculto |
| Crear, editar o borrar | Sí | Sí | Sí | Sí | No | 403 |
| Marcar ítems | Sí | Sí | Sí | Sí | No | 403 |
| Invitar | Prohibido | Sí | Sí | No | No | 403 |
| Expulsar o cambiar roles | Prohibido | Sí | Solo a no owners | No | No | 403 |
| Borrar el espacio | Prohibido | Sí | No | No | No | 403 |

## Room frente a PostgreSQL

Room replica las tablas sincronizadas (`workspaces`, `workspace_members`, `tasks`, `lists`,
`list_items`, `labels`, `habits`, `habit_categories`, `habit_completions`) y añade tablas locales
(`sync_operations`, `sync_state`, `sync_conflicts`). Sobre las sincronizadas añade:

- `local_sync_state`: `SYNCED | PENDING_CREATE | PENDING_UPDATE | PENDING_DELETE | CONFLICT`.
- `has_pending_local_ops`: consulta o índice contra `sync_operations` para que un pull nunca
  sobrescriba ediciones sin subir.

## Invariantes

1. Un workspace `personal` no admite invitaciones ni segundos miembros.
2. Toda operación de sync verifica membresía activa y rol de escritura.
3. Un ítem no puede apuntar a una lista de otro workspace.
4. Un asignado debe ser miembro activo del workspace de la tarea.
5. `version` y `server_seq` solo los incrementa el servidor.
6. Los tombstones se conservan 90 días; un cursor más antiguo fuerza resync completo.
7. Borrar un padre propaga el tombstone a sus subtareas, no al revés.

### `sync_compaction`

Una sola fila. `compacted_server_seq` es el suelo de compactación: cuando el
cursor de un cliente queda por debajo, `pull` responde `full_resync_required` y
el cliente reconstruye su copia desde cero. Se mantiene al purgar tombstones
más antiguos que `tombstone_retention_days` (90 por defecto).

### `audit_events`

Traza de acciones sensibles, solo inserción: actor, acción, objetivo, detalle
JSON e IP. Registra registro, login local y con NeoID, logout, reutilización de
refresh, revocación de dispositivo, invitaciones y cambios de miembro o
propiedad. Se consulta con `neolist-admin audit`.

### `habits`

Hábito como entidad propia. `workspace_id` lo ata al espacio (el personal si es privado) y
`owner_user_id` identifica a su dueño; solo el dueño o un `admin` lo editan. `goal_scope` decide si
el objetivo es de cada miembro (`individual`) o compartido (`collective`); `frequency`,
`days_of_week`, `times_per_period`, `interval_days`, `starts_on` y `ends_on` describen la cadencia.
`kind` distingue acumular (`build`) de evitar (`quit`). Ver
[ADR-0009](adr/0009-habit-tracker-model.md).

### `habit_categories`

Etiquetas de hábito por workspace. Pertenecen a quien las crea (`owner_user_id`): otro miembro no
puede renombrarlas ni borrarlas, y ningún hábito puede apuntar a una categoría de otro espacio.

### `habit_completions`

Registros de progreso, solo de inserción y **aditivos**: dos registros del mismo día suman (5 + 10
páginas = 15). `user_id` es el autor y solo él puede corregir o borrar su registro, así que nadie
edita el progreso de otro miembro. `completed_on` es la fecha local del dispositivo, `timezone` la
zona con la que se registró, y `amount` la cantidad (o 1 en una recaída de un hábito `quit`).
Corregir deja histórico vía `server_seq`; no hay fila única por día. Ver
[ADR-0009](adr/0009-habit-tracker-model.md).

### `habit_entries` (modelo antiguo)

Progreso de un hábito modelado como tarea, solo de inserción. `task_id` apunta a una tarea con
`is_habit`; hay una única entrada viva por tarea y día y registrar de nuevo es un `update`. Se
mantiene mientras la app use el modelo antiguo y se retira en la fase F5 de
[ADR-0009](adr/0009-habit-tracker-model.md); el modelo nuevo es `habits` + `habit_completions`.
