# NeoLists

**NeoList** is a collaborative, offline-first personal and shared organization platform built for the Neo ecosystem, designed primarily for couples managing their daily lives together while preserving individual autonomy and privacy.

> **Current Phase:** Phase 0 — Foundational Architecture & Plan (Pending Review)  
> See [PLAN.md](PLAN.md) for milestones, architecture summary, technical risks, and open decisions before Milestone 1 implementation begins.

## Foundational Decisions

| Area | Decision |
|---|---|
| Task organization | Both individual and shared |
| List organization | Both individual and shared |
| Offline functionality | Hybrid: offline-first with synchronization |
| Backend | Independent Rust backend (no mandatory NeoID dependency) |
| Primary platform | Android (Kotlin + Jetpack Compose + Material 3) |
| Ecosystem | Neo (visual tokens adapted to Material 3; modular auth ready for optional future NeoID) |

## Repository Structure

```text
NeoLists/
├── PLAN.md                      # Master plan, milestones, risks, open decisions
├── README.md                    # Project entry point
├── docs/                        # Architecture & design specifications
│   ├── architecture.md          # Modular system architecture & trade-offs
│   ├── tech-stack.md            # Stack selection & alternatives evaluated
│   ├── data-model.md            # Domain entities, ownership, visibility, sync metadata
│   ├── database-schema.sql      # PostgreSQL reference DDL
│   ├── api-contract.md          # REST & delta-sync API specification
│   ├── sync-design.md           # Offline-first outbox, pull cursor & conflict resolution
│   ├── security-model.md        # Modular auth, workspace isolation & Android security
│   ├── ux-design.md             # Material 3 + Neo visual identity & UX flows
│   └── roadmap.md               # Phased delivery roadmap (M0–M4)
├── backend/                     # Independent Rust (Axum + SQLx + PostgreSQL) backend skeleton
│   ├── Cargo.toml
│   ├── crates/                  # Modular monolith crates
│   ├── migrations/              # Forward-only SQL migrations
│   └── compose.yaml             # Local PostgreSQL & server dev environment
└── android/                     # Modular Kotlin + Compose Material 3 Android app skeleton
    ├── settings.gradle.kts
    ├── gradle/libs.versions.toml
    ├── app/
    ├── core/                    # model, domain, data, database, network, sync, auth, designsystem
    └── feature/                 # auth, workspaces, tasks, lists
```

## Documentation Index

- **Master Plan:** [PLAN.md](PLAN.md)
- **Architecture:** [docs/architecture.md](docs/architecture.md)
- **Technology Stack:** [docs/tech-stack.md](docs/tech-stack.md)
- **Data Model:** [docs/data-model.md](docs/data-model.md) & [docs/database-schema.sql](docs/database-schema.sql)
- **API Contract:** [docs/api-contract.md](docs/api-contract.md)
- **Synchronization Engine:** [docs/sync-design.md](docs/sync-design.md)
- **Security & Privacy:** [docs/security-model.md](docs/security-model.md)
- **UX & Material 3 Design:** [docs/ux-design.md](docs/ux-design.md)
- **Roadmap:** [docs/roadmap.md](docs/roadmap.md)
