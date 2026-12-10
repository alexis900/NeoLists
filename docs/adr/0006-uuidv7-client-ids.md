# ADR-0006: UUIDv7 generados en el cliente

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

Sin conexión, crear una lista y varios ítems exige que las claves foráneas ya apunten a algo estable.
Con ids asignados por el servidor habría que remapear relaciones tras el primer push.

## Decisión

Todas las claves primarias son UUIDv7 generadas en el cliente (Android) antes de sincronizar. El
servidor no reasigna ids; la idempotencia se garantiza con `operation_id` y el ledger.

## Consecuencias

- Creación offline sin remapeo y con buena localidad de índice por el prefijo temporal.
- Claves de 16 bytes frente a 8 de un `BIGINT`; irrelevante a escala doméstica.
- El servidor debe validar formato y unicidad, y rechazar ids repetidos con un error explícito.
- La generación en cliente exige que cualquier cliente futuro (web) use el mismo esquema.
