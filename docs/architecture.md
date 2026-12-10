# Arquitectura

## Objetivos de diseño

1. **Offline por defecto.** Crear, editar o marcar una tarea se resuelve contra SQLite local sin
   esperar a la red.
2. **Frontera personal/compartido estricta.** Lo personal vive en un workspace de un solo miembro;
   lo compartido, en workspaces con 2..N miembros. La autorización se aplica en servidor en cada
   petición y en cada operación de sync.
3. **Sin límite de dos miembros.** El modelo no codifica `max_members = 2`: pareja, familiar o
   compañero de piso usan el mismo mecanismo.
4. **Identidad modular.** Contraseña local con Argon2id y, opcionalmente, NeoID por OIDC tras un
   puerto `IdentityProvider`, sin tocar tareas, listas ni sync.
5. **Sincronización inspeccionable.** Outbox transaccional para push y delta pull con secuencia
   monotónica, claves de idempotencia y reglas de conflicto explícitas. Sin CRDT propietario.

## Componentes

### Cliente Android

```text
app (Application, navegación, Hilt, WorkManager)
 ├── feature:auth        (login, registro, URL del servidor)
 ├── feature:workspaces  (selector, espacios, invitaciones, miembros)
 ├── feature:tasks       (tareas personales/compartidas, captura rápida, detalle)
 └── feature:lists       (listas, compra, alta rápida de ítems)
       │
       ▼ depende de
core:designsystem        (tema Material 3 Neo, tipografía, componentes)
core:domain              (modelos puros, casos de uso, validación, conflictos)
       ▲ implementado por
core:data                (repositorios offline-first, streams locales, outbox)
 ├── core:database       (DAOs Room, entidades, migraciones, outbox)
 ├── core:sync           (SyncEngine, push/pull, SyncWorker)
 ├── core:network        (Retrofit/OkHttp, auth interceptor, DTOs)
 └── core:auth           (SessionManager, Tink + Keystore + DataStore)
core:model               (primitivas Kotlin, UUIDv7, timestamps, SyncStatus)
```

Regla de dependencias:

- `feature:*` solo depende de `core:domain`, `core:model` y `core:designsystem`; nunca importa
  entidades Room ni DTOs Retrofit.
- `core:domain` es Kotlin puro sin Android: reglas y conflictos testeables en JVM.
- `core:data` coordina `core:database` (fuente de verdad para los `Flow` de UI) y dispara
  `core:sync` de forma asíncrona.

### Backend

Monolito modular con las convenciones del ecosistema (`crates/` + `migrations/`), no microservicios:

```text
crates/
 ├── neolist-domain       # Entidades, invariantes, roles, política de conflicto
 ├── neolist-auth         # IdentityProvider, LocalPasswordProvider, JWT, refresh
 ├── neolist-persistence  # Repositorios SQLx y consultas de sync
 ├── neolist-sync         # Ledger de idempotencia, delta pull, server_seq
 ├── neolist-api          # Routers axum, extractores, validación, DTOs
 └── neolist-server       # Binario: configuración, pool, migraciones, apagado
```

## Trade-offs

### Monolito modular frente a microservicios

Un solo binario compila auth, espacios y sync. Los microservicios añadirían serialización de red,
transacciones distribuidas entre auth y sync, y un entorno local más complejo sin beneficio para
una app doméstica autohospedada. A cambio, auth y sync se despliegan juntos; los límites de crate
impiden que `neolist-sync` se salte las comprobaciones de `neolist-domain`.

### Workspace personal frente a `workspace_id` nullable

Todo usuario tiene un workspace `personal` (`kind = 'personal'`, un miembro, sin invitaciones) y
0..N `shared`. Toda tarea y lista tiene `workspace_id` no nulo.

- **Ventaja:** consultas, permisos, índices y cursores de sync uniformes; lo personal es
  estructuralmente inalcanzable desde un espacio compartido.
- **Coste:** el registro crea usuario, workspace personal y membresía `owner` en una transacción; y
  mover algo entre personal y compartido exige una operación de dominio explícita.

### Outbox + delta frente a CRDT

El outbox y la secuencia del servidor mantienen un esquema relacional sencillo y un log de
operaciones depurable con payloads pequeños. El coste: dos ediciones offline del mismo campo de la
misma tarea no se fusionan carácter a carácter; una gana o se avisa del conflicto. Es aceptable para
títulos y notas cortas.

### REST push/pull frente a WebSocket

`POST /v1/sync/push` y `GET /v1/sync/pull` son la única fuente de verdad; el SSE de M2 solo avisa
para que el cliente haga pull. Funciona con redes intermitentes, Doze y WorkManager. Sin el aviso,
un cambio tarda hasta el siguiente primer plano, pull manual o ciclo periódico (mínimo 15 min).

### Rust + Kotlin frente a Kotlin Multiplatform

Rust encaja con los servicios Neo, consume poca memoria en el homelab y da SQL verificado en
compilación. El coste es no compartir DTOs ni validación: se compensa con un contrato pequeño y
explícito en [api-contract.md](api-contract.md) y tests de contrato en ambos lados.

## Flujos

### Creación o marcado offline

1. La UI escribe en `feature:tasks` o `feature:lists`.
2. `core:data` ejecuta una transacción Room: actualiza la fila con
   `local_sync_state = PENDING_CREATE | PENDING_UPDATE` e inserta la operación en `sync_operations`
   con `operation_id` UUIDv7 y payload JSON.
3. El `Flow` de Room emite de inmediato (<16 ms de respuesta local).
4. `SyncScheduler` encola un `OneTimeWorkRequest` con restricción `NetworkType.CONNECTED`.

### Ciclo de sincronización (push y después pull)

1. **Push:** el cliente lee las operaciones pendientes por orden local y las envía en lote a
   `POST /v1/sync/push`. El servidor valida membresía y rol por operación, consulta el ledger
   `(workspace_id, operation_id)`, aplica en una transacción, sella `server_seq` y devuelve el
   resultado por operación (`applied`, `conflict_resolved`, `rejected`). El cliente marca o borra
   las operaciones aplicadas en una transacción Room.
2. **Pull:** `GET /v1/sync/pull?cursor=<último server_seq>&limit=200` devuelve los cambios de todos
   los workspaces donde el usuario es miembro activo, incluidos tombstones, ordenados por
   `server_seq`. El cliente nunca sobrescribe campos con operaciones locales pendientes y solo
   actualiza el cursor cuando la transacción Room confirma.

## Límites

- Sin microservicios, sin bus de eventos, sin WebSocket bidireccional.
- Sin acceso a datos de otro usuario, ni siquiera para administración: no hay rol de superusuario.
- Sin dependencia obligatoria de NeoID para arrancar o sincronizar.
