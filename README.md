# NeoList

**Listas y tareas compartidas, offline-first, para el día a día de una pareja o un hogar.** App
Android nativa (Kotlin + Compose Material 3) con backend Rust propio y autohospedable.

- **Backend:** `0.13.0` · Rust + Axum + SQLx + PostgreSQL.
- **Android:** `0.20.0` (versionCode 42) · Kotlin + Compose + Room + Hilt.
- **Estado:** M0–M3 completos (MVP offline-first, colaboración en tiempo real y NeoID opcional).
  M4 (endurecimiento) pendiente; ver [docs/roadmap.md](docs/roadmap.md).
- **Repositorio:** `github.com/alexis900/NeoLists` (privado).

## Qué es y qué no es

| Es | No es |
|---|---|
| Una app de tareas y listas para una pareja u hogar | Un gestor de proyectos con Gantt, sprints o jerarquías |
| Offline-first: toda acción se guarda en local al instante | Una app que exige conexión para funcionar |
| Multiusuario con espacios compartidos y roles | Una red social ni un chat |
| Autohospedable, con identidad local propia | Un servicio que dependa de NeoID para arrancar |
| Consumidor opcional de NeoID para login y avatares | Un proveedor de identidad |

## Principios

1. **Offline primero.** Una mutación escribe la fila local y su operación de sincronización en la
   misma transacción de Room. La red nunca bloquea la interfaz.
2. **Espacio personal inviolable.** Cada usuario tiene exactamente un workspace `personal` de un
   solo miembro; lo compartido vive en workspaces `shared`. No hay elementos privados dentro de un
   espacio compartido.
3. **Identidad local primero, NeoID opcional.** Email y contraseña con Argon2id; NeoID se enlaza por
   OIDC si el despliegue lo configura, sin cambiar tareas, listas ni sincronización.
4. **Sincronización inspeccionable.** Outbox transaccional, `server_seq` monotónico y reglas de
   conflicto explícitas. Sin CRDT propietario.
5. **Dos codebases, un contrato.** Backend Rust y Android Kotlin no comparten código; el contrato
   vive en [docs/api-contract.md](docs/api-contract.md) y se verifica en ambos lados.

## Estructura

```text
NeoLists/
├── backend/                 # Workspace Cargo: crates/* + migrations/ + compose.yaml
│   ├── crates/
│   │   ├── neolist-domain        # Reglas puras, roles, política de conflicto
│   │   ├── neolist-auth          # IdentityProvider, Argon2id, JWT, refresh
│   │   ├── neolist-persistence   # Repositorios SQLx y consultas de sync
│   │   ├── neolist-sync          # Ledger de idempotencia y delta pull
│   │   ├── neolist-api           # Routers, DTOs y validación
│   │   └── neolist-server        # Binario: configuración, pool, migraciones
│   └── migrations/               # SQL forward-only (0001–0011)
├── android/                 # Gradle multi-módulo: core:* y feature:*
│   ├── core/                 # model, domain, data, database, network, sync, auth, designsystem
│   └── feature/              # auth, workspaces, tasks, lists
├── docs/                    # Arquitectura, contrato, sync, seguridad, UX y ADRs
└── PLAN.md                  # Plan, riesgos y decisiones
```

## Arranque rápido

Backend:

```bash
cd backend
cp neolist.toml.example neolist.toml
podman compose up -d postgres       # o docker compose
cargo run -p neolist-server
```

Android:

```bash
cd android
gradle :app:assembleDebug           # JDK 17 + Gradle 9.3.1
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

La URL del servidor es configurable en la app; `http://10.0.1.10:8080/` es solo un valor de
desarrollo. En release se prohíbe el tráfico en claro.

## Documentación

| Documento | Contenido |
|---|---|
| [PLAN.md](PLAN.md) | Estado, riesgos y decisiones abiertas |
| [docs/roadmap.md](docs/roadmap.md) | Hitos M0–M4 y estado real |
| [docs/architecture.md](docs/architecture.md) | Componentes, límites y trade-offs |
| [docs/tech-stack.md](docs/tech-stack.md) | Stack y alternativas descartadas |
| [docs/data-model.md](docs/data-model.md) | Entidades, permisos e invariantes |
| [docs/database-schema.sql](docs/database-schema.sql) | DDL de referencia |
| [docs/api-contract.md](docs/api-contract.md) | Contrato REST y delta sync |
| [docs/sync-design.md](docs/sync-design.md) | Outbox, cursor y conflictos |
| [docs/security-model.md](docs/security-model.md) | Sesión, autorización y cliente |
| [docs/ux-design.md](docs/ux-design.md) | Identidad visual y flujos Material 3 |
| [docs/operations.md](docs/operations.md) | Copias, CA interna y gateway de correo |
| [docs/adr/](docs/adr/) | Decisiones de arquitectura |

## Ecosistema

| Proyecto | Relación |
|---|---|
| NeoID | Login OIDC y avatares; opcional, o la única vía con `NEOLIST_AUTH_MODE=neoid` |
| NeoUI | Paleta y tokens traducidos a Material 3; no se comparte código |
| NeoStore | Publicación de releases Android |
| NeoHub | Observa `/healthz`, `/readyz` y `/v1/meta`; no interviene en el funcionamiento |

## Licencia

El repositorio no incluye todavía un fichero de licencia; la distribución del código está pendiente
de decisión.
