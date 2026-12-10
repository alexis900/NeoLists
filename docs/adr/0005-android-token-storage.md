# ADR-0005: Tokens con Tink y Keystore; SQLite sin cifrado de aplicación

- **Estado:** Aceptado
- **Fecha:** 2026-12-06
- **Decisores:** Responsable técnico de NeoList

## Contexto

La app guarda tokens de sesión y el `device_id`. `EncryptedSharedPreferences` está descontinuado y
SQLCipher añade ~1,5 MB por ABI. Android 10+ aplica cifrado de fichero (FBE) y sandbox de app.

## Decisión

- Tokens y `device_id` en Jetpack DataStore, cifrados con Google Tink (`AndroidKeysetManager`) y una
  clave de Android Keystore (`AES256_GCM`).
- La base Room queda en SQLite estándar, apoyada en FBE y en el sandbox.
- Cuando el usuario activa el bloqueo biométrico, la clave de sesión se envuelve con RSA-OAEP que
  exige autenticación fuerte por uso y solo se descifra dentro de `BiometricPrompt.CryptoObject`.

## Consecuencias

- Sin dependencia de `security-crypto`.
- En un dispositivo rooteado con pantalla desbloqueada, los ficheros SQLite son legibles; se acepta.
- SQLCipher queda como opción futura si se exige un cofre con PIN propio.
- Cambiar las inscripciones biométricas invalida la clave y fuerza login.
