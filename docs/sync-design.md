# Motor de sincronización

## Requisitos

- Crear, editar y borrar tareas y listas sin conexión, con efecto inmediato.
- Reintentos idempotentes en redes intermitentes.
- Detección y resolución predecible de ediciones concurrentes.
- Estado visible en la UI: `Synced`, `Syncing…`, `Pending (N)`, `Offline`, `Attention needed`.
- Consistencia ante revocación: si expulsan a un miembro, su copia local se purga.

## Outbox transaccional en el cliente

Cada mutación ocurre dentro de una única `@Transaction` de Room:

1. **Mutación local** en `tasks`, `lists` o `list_items`:
   - `CREATE`: fila con UUIDv7, `version = 0`, `local_sync_state = PENDING_CREATE`.
   - `UPDATE`: solo los campos modificados, `PENDING_UPDATE` (o se mantiene `PENDING_CREATE` si aún
     no se envió).
   - `DELETE`: `deleted_at = now()`, `PENDING_DELETE`. Si la fila era `PENDING_CREATE` y nunca llegó
     al servidor, se borra la fila y se cancela su operación de alta.
2. **Alta o coalescencia en `sync_operations`:** `operation_id` UUIDv7, `base_version` de la fila y
   solo los campos cambiados en `payload_json` (patch parcial en `UPDATE`, estado completo en
   `CREATE`). La coalescencia de ediciones rápidas es opcional; en M1 se envían en orden, con
   debounce de 500 ms en la UI.

## Procesamiento en servidor

### Secuencia monotónica

PostgreSQL posee `sync_global_seq`. Cada escritura aceptada asigna
`server_seq = nextval('sync_global_seq')` e incrementa `version`. El reloj del cliente nunca ordena:
los móviles pueden desviarse minutos u horas.

### Ledger de idempotencia

Dentro de la transacción de cada operación de `POST /v1/sync/push`:

1. Buscar `(workspace_id, operation_id)` en `sync_operation_ledger`.
2. Si existe, devolver el `response_json` guardado sin reaplicar.
3. Si no existe: verificar membresía activa y rol de escritura, aplicar con la política de
   conflicto, insertar en el ledger y confirmar.

## Conflictos

Ocurren cuando dos personas modifican la misma entidad y al menos una estaba offline, de modo que
llega `base_version = 4` con el servidor en `version = 5`.

| Escenario | Política | Motivo |
|---|---|---|
| `CREATE` simultáneo de ítems distintos | Sin conflicto (UUIDv7) | Ambos aparecen |
| Campos distintos de la misma tarea | Merge por campo | El patch parcial se aplica sobre la versión actual |
| Mismo campo escalar (`status`, `priority`, `due_at`) | LWW por recepción en servidor | Determinista; marcar dos veces resuelve a la última intención |
| Mismo texto (`title`, `notes`) | LWW + aviso no destructivo | Se devuelve `conflict.previous_value`; la app guarda un `SyncConflict` para no perder texto escrito |
| `is_checked` simultáneo | LWW por recepción | Booleano idempotente |
| `UPDATE` frente a borrado lógico | Gana el borrado, salvo `restore` explícito | Evita tareas zombi; `restore` limpia `deleted_at` e incrementa versión, sin restaurar subtareas |

> En M1, si `base_version == current.version` no hubo conflicto; si es menor, se aplica el patch y
> se emite aviso cuando se sobrescribe `title` o `notes`. Un seguimiento por campo
> (`entity_field_versions`) queda para M2+ si hace falta más granularidad.

## Pull y mezcla local

Al recibir cambios de `GET /v1/sync/pull`, dentro de una transacción Room:

1. Para cada entidad remota:
   - Sin operaciones locales pendientes: upsert (o soft delete si `deleted_at != null`) con
     `SYNCED`.
   - Con operaciones pendientes: **no sobrescribir**; esperar a que el push resuelva.
2. Para cada `revoked_workspace_ids` o membresía propia no activa: borrar tareas, listas, ítems y
   operaciones pendientes de ese workspace y avisar con un banner discreto.
3. Guardar `next_cursor` en `sync_state` solo tras confirmar.
4. Si `has_more == true`, repetir inmediatamente.

## Reintentos y estado

**Disparadores:** primer plano (`ProcessLifecycleOwner`), mutación local con debounce de 500 ms,
pull manual y sync periódico de WorkManager (15–30 min con red y batería suficiente).

**Política:**

- Errores de red o `5xx`: backoff exponencial desde 10 s hasta 15 min; se incrementa `retry_count`.
- `401`: el `Authenticator` de OkHttp refresca una vez bajo `Mutex`; si falla, se pausa el sync y se
  pide login **sin borrar datos locales** (salvo cambio explícito de cuenta).
- `4xx` permanente: la operación pasa a `failed_permanent`, no bloquea las siguientes y se muestra
  en diagnóstico.

**Visibilidad:** `Flow<SyncSummary>` (`Synced`, `Syncing`, `PendingChanges(count)`,
`Offline(pendingCount)`, `AuthExpired`, `Error`) en una píldora discreta de la barra superior; solo
se enfatiza si hay cambios pendientes sin conexión o si requiere atención.

## Límites

- 100 operaciones por push, cuerpo máximo 1 MiB.
- Tombstones retenidos 90 días; después, resync completo.
- Sin resolución carácter a carácter ni CRDT.
