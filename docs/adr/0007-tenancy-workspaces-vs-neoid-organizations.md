# ADR-0007: El workspace es el único tenant; NeoID aporta identidad

- **Estado:** Aceptado
- **Fecha:** 2026-12-10
- **Decisores:** Responsable técnico de NeoList

## Contexto

NeoList agrupa los datos por `workspace` (personal o compartido) y usa NeoID solo como proveedor de
identidad opcional. NeoID agrupa identidades por organización. Un consumidor externo, NeoHub, no
puede deducir qué organización de NeoID corresponde a un espacio de NeoList porque hoy no existe
ninguna relación.

Las alternativas eran:

1. Añadir `organization_id` obligatorio a `workspaces`.
2. Añadir un `organization_ref` opcional solo para correlación.
3. No mapear: el workspace es el tenant y la organización no entra en el modelo.

## Decisión

Se elige la tercera. `workspace` sigue siendo el único límite de tenancy y autorización; una
organización de NeoID no concede ni restringe acceso en NeoList.

La correlación entre ambos sistemas es por **usuario**, no por tenant: NeoList guarda el vínculo en
`auth_identities` con `provider = 'oidc_neoid'` y `provider_subject = '<issuer>|<sub>'`, donde `sub`
es el identificador de la identidad en NeoID. Un consumidor que necesite unir usuarios usa esa clave.

NeoList no expone hoy `provider_subject` por API. Si NeoHub necesita resolverlo en línea, el sitio es
un endpoint de servicio a servicio con su propia credencial, no ampliar `/v1/auth/me` ni `/v1/meta`.

## Alternativas descartadas

- **`organization_id` obligatorio:** rompe el caso real de un espacio compartido entre personas de
  organizaciones distintas (una pareja con identidades separadas), obliga a migrar todos los espacios
  existentes y convierte una decisión de identidad en un requisito de datos.
- **`organization_ref` opcional:** añade un campo que nadie escribe todavía, se queda huérfano en
  cuanto cambie el emisor y sugiere una garantía de aislamiento que no existe.

## Consecuencias

- No hay migración: el modelo no cambia.
- Los permisos siguen dependiendo solo de `workspace_members` con estado `active`, como fija el
  ADR-0002.
- Un miembro puede pertenecer a otra organización de NeoID sin que eso afecte a sus tareas.
- Para NeoHub: puede correlacionar **usuarios** por `(issuer, sub)`; no debe inferir tenancy ni
  asumir que un espacio pertenece a una organización.
- Si en el futuro aparece una necesidad real de agrupar espacios por organización (paneles de
  administración, facturación), se decide con un ADR nuevo y una migración compatible; entonces el
  campo será opcional y no alterará la autorización.
