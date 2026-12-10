# ADR-0002: Tenancy por workspace con espacio personal obligatorio

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

La app debe permitir tareas privadas y compartidas sin riesgo de fuga. Las alternativas eran un
`workspace_id` nullable (privado = sin espacio) o un booleano `shared` en cada entidad.

## Decisión

Todo usuario recibe al registrarse un workspace `personal` de un solo miembro, sin invitaciones, y
puede crear o unirse a 0..N `shared`. Toda tarea y lista tiene `workspace_id` no nulo. El acceso se
comprueba siempre contra `workspace_members` con estado `active`.

## Consecuencias

- Consultas, índices, permisos y cursores de sync uniformes.
- Lo personal es estructuralmente inalcanzable desde un espacio compartido.
- El registro exige una transacción que crea usuario, espacio personal y membresía `owner`.
- Mover contenido entre personal y compartido requiere una operación explícita, no un flag.
- El modelo no limita los espacios compartidos a dos miembros.
