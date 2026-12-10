# ADR-0001: Backend Rust en monolito modular

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

NeoList necesita un backend autohospedable para un hogar, con autenticación, espacios,
invitaciones y sincronización. El ecosistema Neo ya usa Rust + Axum + SQLx + PostgreSQL y el
host del homelab tiene el toolchain instalado.

## Decisión

Un workspace Cargo con seis crates y un único binario `neolist-server`. Dirección de dependencias:
`api → domain/auth/persistence/sync`, `sync → domain + persistence`, `domain` sin E/S.
`neolist-server` es el único que lee configuración, crea el pool y aplica migraciones.

## Consecuencias

- Despliegue de dos contenedores (PostgreSQL y servidor) detrás del proxy existente.
- Consumo de memoria bajo (~15–30 MB) frente a una JVM.
- Los límites se verifican por compilación, no por convención.
- Auth y sync se despliegan juntos; no se pueden escalar por separado, algo irrelevante a esta
  escala.
