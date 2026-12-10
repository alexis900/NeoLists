# Roadmap

Estado real, contrastado con el código y el CI. Los hitos cerrados se conservan como referencia; lo
pendiente vive en GitHub Issues.

## M0 — Fundaciones · completado

- Arquitectura, stack, DDL de PostgreSQL, contrato de API, protocolo de sync, modelo de seguridad,
  especificación de UX y plan.
- Esqueleto multi-módulo de Android y workspace Rust del backend.
- **Puerta cumplida:** documentos revisados y decisiones de `PLAN.md` resueltas.

## M1 — MVP offline-first · completado

- Backend: configuración TOML + entorno, `/healthz` y `/readyz`, migraciones embebidas.
- Auth local: Argon2id, JWT de acceso, refresh opaco con rotación y detección de reutilización.
- Espacios: personal automático, compartidos, invitaciones con token hasheado, roles y expulsión.
- Sync: `POST /v1/sync/push` con ledger de idempotencia y `GET /v1/sync/pull` con cursor
  `server_seq`; revocación de espacios y `full_resync_required`.
- Android: Room + outbox transaccional, `SyncEngine`, WorkManager, pantallas de auth, espacios,
  tareas y listas.
- **Puerta cumplida:** dos usuarios comparten un espacio y sincronizan sin pérdida de datos con
  ediciones concurrentes.

## M2 — Colaboración y tiempo real · completado

- SSE `GET /v1/sync/events` como aviso de "pull ahora"; REST sigue siendo la fuente de verdad.
- Recurrencia de tareas, subtareas de un nivel, etiquetas por espacio y preferencias.
- Avatares de miembro proxificados desde NeoID.
- Restauración de tareas borradas y transferencia de propiedad del espacio.
- **Puerta cumplida:** cambios visibles en el otro dispositivo al volver a primer plano o por SSE.

## M3 — NeoID opcional · completado

- `OidcIdentityProvider` en el backend mediante broker: Authorization Code + PKCE en la app,
  intercambio y validación del ID token en servidor, enlace por `(issuer, sub)`.
- Vinculación por email verificado, logout RP-initiated y avatares.
- Gateway de correo de NeoID para invitaciones, best effort.
- **Puerta cumplida:** un usuario entra con contraseña local y otro con NeoID en el mismo espacio,
  sin cambios en tareas, listas ni sync.

## M4 — Endurecimiento y producción · completado

- Rate limiting por IP y por cuenta en login, registro, exchange, refresh, invitaciones y push: token
  bucket en memoria con `429` y `Retry-After`.
- Auditoría de eventos sensibles en `audit_events` (registro, login local y con NeoID, logout,
  reutilización de refresh, revocación de dispositivo, invitaciones, miembros y propiedad),
  consultable con `neolist-admin audit`.
- Compactación de tombstones con retención configurable (90 días por defecto) y
  `full_resync_required` cuando el cursor queda por debajo del suelo; la app vacía su copia local
  (respetando la cola de pendientes) y reanuda desde cero.
- Revisión de seguridad en `docs/audits/m4-security-review.md`, sin hallazgos altos abiertos.
- Guía de despliegue y TLS con CA interna en `docs/operations.md`, incluido el runbook de rescate.
- Pruebas de caos de sincronización: repetición de la misma operación, base obsoleta desde otro
  dispositivo y paginación sin huecos ni duplicados.
- Diagnóstico de conflictos en Ajustes → Acerca de: última sincronización, cambios pendientes y
  conflictos resueltos por el servidor, descartables uno a uno.
- **Puerta cumplida:** auditoría sin hallazgos críticos ni altos; límites activos y comprobados en el
  despliegue; restauración verificada con `scripts/restore-verify.sh` (4 usuarios, 8 espacios, 94
  tareas restauradas el 2026-12-10).

## Después de M4

- Cifrado de la base local con SQLCipher (decisión abierta en `PLAN.md`).
- Notificaciones push opcionales, solo si se acepta la dependencia externa.
- Exportación y copia de seguridad en JSON/Markdown.
- Widget de pantalla de inicio y captura rápida.

## Fuera de alcance

Escritorio, iOS, web, edición colaborativa carácter a carácter, adjuntos, pagos y federación de
identidades más allá de NeoID.
