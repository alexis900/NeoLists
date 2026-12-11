# Plan del proyecto

Documento de estado, riesgos y decisiones. El detalle de hitos vive en
[docs/roadmap.md](docs/roadmap.md); las decisiones cerradas, en [docs/adr/](docs/adr/).

## Estado

| Área | Estado |
|---|---|
| Backend | `0.18.1`; auth local, espacios, invitaciones, tareas, listas, hábitos, sync y SSE |
| Android | `0.25.1`; offline-first, etiquetas, subtareas, recurrencia, avatares y hábitos |
| NeoID | Opcional; Authorization Code + PKCE con intercambio en backend |
| CI | Backend (fmt, clippy, tests, integración con PostgreSQL) y Android (build + tests) |
| Endurecimiento (M4) | Completado: rate limiting, auditoría, compactación, revisión de seguridad y diagnóstico |

## Alcance

Dentro: app Android, backend autohospedable, sincronización offline-first, espacios personales y
compartidos, invitaciones, roles, tareas con subtareas y recurrencia, listas de compra, etiquetas,
preferencias, avatares y login opcional con NeoID.

Fuera: escritorio, iOS, web, tiempo real bidireccional (solo SSE como aviso), adjuntos, pagos,
notificaciones push mediante FCM, edición colaborativa carácter a carácter.

## Decisiones cerradas

| Decisión | Resolución | ADR |
|---|---|---|
| Visibilidad dentro de un espacio compartido | Todo visible para los miembros activos; lo privado vive en el espacio personal | [0002](docs/adr/0002-workspace-tenancy.md) |
| Conflictos de texto simultáneos | LWW en servidor con aviso no destructivo | [0003](docs/adr/0003-outbox-delta-sync.md) |
| Registro de cuentas | Configurable: `open` o `invite_only` | — |
| `minSdk` | 26 (Android 8.0) | — |
| Identidad | Local primero; NeoID opcional por OIDC | [0004](docs/adr/0004-local-identity-neoid-optional.md) |
| Tenancy vs organizaciones de NeoID | Sin mapeo: `workspace` es el único tenant y NeoID solo identidad | [0007](docs/adr/0007-tenancy-workspaces-vs-neoid-organizations.md) |
| Hábitos | Entidades propias (`habits`, `habit_completions`…) con registros acumulativos | [0009](docs/adr/0009-habit-tracker-model.md) |
| Almacenamiento de tokens | Tink AEAD + Android Keystore sobre DataStore | [0005](docs/adr/0005-android-token-storage.md) |
| Ids | UUIDv7 generados en el cliente | [0006](docs/adr/0006-uuidv7-client-ids.md) |

## Decisiones abiertas

1. **Despliegue de referencia:** homelab con Compose y Caddy, o VPS con proxy propio. Afecta a la
   guía de TLS y a si las notificaciones se limitan a SSE y WorkManager.
2. **Cifrado de la base local:** mantener Room con FBE del sistema o pasar a SQLCipher con clave
   envuelta por Keystore (coste: ~1,5 MB por ABI).
3. **Revisión de conflictos:** pantalla de diagnóstico multi-dispositivo para resolver avisos de
   texto sobrescrito.
4. **Compactación de tombstones:** job con retención de 90 días y respuesta `full_resync_required`.
5. **Notificaciones:** solo locales o push opcional; decide si se introduce una dependencia externa.

## Riesgos

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Relojes de dispositivos desincronizados | Orden incorrecto de ediciones | `server_seq` del servidor; nunca el reloj del cliente |
| Reintentos en red intermitente | Duplicados | UUIDv7 en cliente y ledger `(workspace_id, operation_id)` |
| Expulsión de un miembro sin conexión | Datos obsoletos en local | Push rechazado con `WORKSPACE_ACCESS_REVOKED`; purga al recibir la revocación |
| Caída entre escritura local y outbox | Estado inconsistente | Transacción Room única |
| Deriva de contrato Rust ↔ Kotlin | Fallos silenciosos | `docs/api-contract.md` y tests de contrato en ambos lados |
| Sin auditoría | Falta de traza en incidentes | Resuelto en M4 con `audit_events` |
