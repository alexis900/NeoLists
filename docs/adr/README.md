# Decisiones de arquitectura

| ADR | Título | Estado |
|---|---|---|
| [0001](0001-rust-modular-monolith.md) | Backend Rust en monolito modular | Aceptado |
| [0002](0002-workspace-tenancy.md) | Tenancy por workspace con espacio personal obligatorio | Aceptado |
| [0003](0003-outbox-delta-sync.md) | Outbox transaccional y delta pull con `server_seq` | Aceptado |
| [0004](0004-local-identity-neoid-optional.md) | Identidad local primero, NeoID opcional | Aceptado |
| [0005](0005-android-token-storage.md) | Tokens con Tink y Keystore; SQLite sin cifrado de app | Aceptado |
| [0006](0006-uuidv7-client-ids.md) | UUIDv7 generados en el cliente | Aceptado |
| [0007](0007-tenancy-workspaces-vs-neoid-organizations.md) | El workspace es el único tenant; NeoID aporta identidad | Aceptado |
| [0008](0008-habits-as-tasks.md) | Los hábitos son tareas con registro de progreso | Sustituido por 0009 |
| [0009](0009-habit-tracker-model.md) | Habit Tracker con entidades propias y registros acumulativos | Aceptado |

Formato: contexto, decisión, consecuencias. Un cambio de contrato, modelo de datos o seguridad exige
ADR nuevo; no se reescribe uno aceptado.
