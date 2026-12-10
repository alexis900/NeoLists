# ADR-0003: Outbox transaccional y delta pull con `server_seq`

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

La sincronización debe funcionar con redes intermitentes, sin duplicar entidades y con conflictos
predecibles. Se evaluaron CRDT (Automerge/Yjs), snapshots completos y WebSocket como fuente de
verdad.

## Decisión

1. Cada mutación local escribe la fila y su operación en `sync_operations` dentro de una sola
   transacción Room (outbox).
2. El servidor asigna `server_seq` desde una secuencia global y aplica idempotencia por
   `(workspace_id, operation_id)` en un ledger.
3. El pull es un delta por cursor `server_seq`, con tombstones y `full_resync_required` si el cursor
   supera la retención.
4. Conflictos: merge por campo cuando los cambios son disjuntos; LWW por recepción en el mismo campo;
   aviso no destructivo en textos sobrescritos; gana el borrado salvo `restore` explícito.

## Consecuencias

- Esquema relacional sencillo, depurable y con payloads pequeños.
- Dos ediciones offline del mismo texto no se fusionan carácter a carácter; una gana y queda aviso.
- Obliga a borrado lógico y a una política de retención de 90 días.
- El reloj del cliente nunca ordena escrituras.
