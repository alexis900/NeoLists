# ADR-0004: Identidad local primero, NeoID opcional

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

NeoList debe funcionar en un hogar sin infraestructura de identidad. A la vez, en un despliegue Neo
tiene sentido reutilizar NeoID para login, MFA y avatares. Hacer NeoID obligatorio rompería la
autonomía del producto y añadiría un punto de fallo.

## Decisión

- La autenticación local (email + Argon2id, JWT propio y refresh rotatorio) es el camino principal y
  no depende de terceros.
- NeoID se integra como proveedor opcional tras un puerto `IdentityProvider`. La app ejecuta
  Authorization Code + PKCE en un Custom Tab con redirect loopback; el backend canjea el código,
  valida el ID token por JWKS y enlaza `(issuer, sub)` en `auth_identities`.
- Un email verificado puede enlazar con una cuenta local existente. Los tokens de NeoID no se
  almacenan ni prolongan la sesión de NeoList.
- El logout intenta revocar la sesión de NeoID; si falla, la sesión local se cierra igualmente.

## Consecuencias

- Sin NeoID configurado, la app funciona con contraseña local.
- Con NeoID, el usuario obtiene MFA y avatar sin que el backend gestione factores.
- La sesión sigue caducando por `refresh_token_ttl_days`, no por la del OP.
- El cliente de NeoID es público con PKCE; no hay secreto que rotar en el móvil.
