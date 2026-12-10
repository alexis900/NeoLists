# NeoList Android

Cliente Android de NeoList: Compose + Hilt + Room + DataStore, con login local o NeoID OIDC en un
Custom Tab.

## Requisitos

- JDK 17.
- Android SDK con `compileSdk 37` y `targetSdk 37` (`minSdk 26`).
- Gradle 9.3.1 + AGP 9.1.1 + Kotlin 2.2.10 con Kotlin integrado (no hay wrapper en el repositorio).
- `local.properties` con `sdk.dir`.

## Compilar

```bash
JAVA_HOME=/ruta/jdk17 /ruta/gradle-9.3.1/bin/gradle :app:assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk` y se instala con `adb install -r`.

## Release firmado

La firma se lee del entorno, nunca del repositorio:

```bash
export NEOLIST_KEYSTORE=/home/usuario/.android/neolist-release.keystore
export NEOLIST_KEYSTORE_PASSWORD=...
export NEOLIST_KEY_ALIAS=neolist
export NEOLIST_KEY_PASSWORD=...

JAVA_HOME=/ruta/jdk17 /ruta/gradle-9.3.1/bin/gradle :app:assembleRelease
```

Sin esas variables se genera un release sin firmar. El APK firmado queda en
`app/build/outputs/apk/release/app-release.apk`.

## Permisos

En Android 17 la app solicita `ACCESS_LOCAL_NETWORK` al abrirse, porque el servidor está en la LAN.
Si se deniega, no puede sincronizar. En Android 13+ pide `POST_NOTIFICATIONS` la primera vez que se
guarda una tarea con fecha; si se deniega, la tarea se guarda y solo se pierden los avisos.

## Ajustes

La pestaña **Ajustes** agrupa perfil, preferencias, seguridad y datos de la app.

- **Tema:** sistema, claro u oscuro. Se sincroniza con el backend y se aplica en todos los
  dispositivos del usuario.
- **Perfil:** cuenta, imagen de NeoID, servidor y estado de NeoID.
- **Aplicación:** versión, commit, versión del servidor, sincronización y logout.

El servidor por defecto es `https://neolist.home.arpa`, que requiere el DNS local (`ns1`,
10.0.1.250) y la CA interna **MyHomeCA** instalada en el almacén de CAs de usuario del móvil. Sin
DNS, el fallback es `https://10.0.1.10/neolist`, servido por el Caddy global con la misma CA.

## Tareas y recordatorios

Cada tarea admite una fecha límite opcional (se guarda a las 09:00 local del día elegido) y la UI
muestra "Vence hoy", "Vence mañana", la fecha o "Vencida". Cada tarea con fecha programa un
recordatorio local con WorkManager en `core:sync/TaskReminders.kt`:

- El worker relee la tarea antes de notificar: si se completó, se borró o cambió de fecha, no avisa.
- Al completar o borrar se cancela el trabajo y la notificación.

## Bloqueo de la app

**Ajustes → Seguridad** permite activar el bloqueo con huella o cara, elegir el tiempo de bloqueo
tras volver del segundo plano (inmediato, 30 s, 1 min o 5 min), bloquear ahora y desactivarlo.

Controles:

- Re-bloqueo tras el timeout configurado.
- La sesión se guarda cifrada con AES-256-GCM y su clave se envuelve con una clave RSA-OAEP de
  Android Keystore que exige autenticación biométrica fuerte por uso. El descifrado solo ocurre
  dentro de `BiometricPrompt.CryptoObject`: sin huella o cara no se recupera la sesión aunque se
  copie el fichero de preferencias.
- La clave se invalida si cambian las inscripciones biométricas; en ese caso la app descarta la
  sesión y pide login.
- No se almacena ninguna huella ni dato biométrico.

## Login con NeoID

NeoList abre el `authorization_endpoint` en un Custom Tab. NeoID gestiona contraseña, TOTP o passkey;
al terminar redirige al loopback `http://127.0.0.1:53682/callback` y el backend intercambia el código
con PKCE. Al cerrar sesión, el backend intenta revocar también la sesión de NeoID con el `id_token`
de ese dispositivo; si NeoID no responde, la sesión local se cierra igualmente.

Configuración del backend:

```text
NEOLIST_NEODID_ISSUER=https://neoid.home.arpa
NEOLIST_NEODID_CLIENT_ID=neolist
NEOLIST_NEODID_REDIRECT_URI=http://127.0.0.1:53682/callback
NEOLIST_NEODID_SCOPES=openid profile email
```

## Tests

```bash
JAVA_HOME=/ruta/jdk17 /ruta/gradle-9.3.1/bin/gradle testDebugUnitTest
```

Solo existen tests unitarios en `core:model`, `core:domain` y `core:sync`; no hay tests
instrumentados.
