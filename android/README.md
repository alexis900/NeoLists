# NeoList Android

Cliente Android de NeoList. Compose + Hilt + Room + DataStore, con login local o
NeoID OIDC en un Custom Tab.

## Requisitos

- JDK 17.
- Android SDK con `compileSdk 37` y `targetSdk 37`.
- Gradle 9.3.1 + AGP 9.1.1 + Kotlin 2.2.10 con Kotlin integrado (el proyecto no incluye wrapper).
- `local.properties` con `sdk.dir` apuntando al SDK.

## Compilar

```bash
JAVA_HOME=/ruta/jdk17 /ruta/gradle-8.9/bin/gradle :app:assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

## Release firmado

La configuración de firma se lee del entorno, nunca del repositorio:

```bash
export NEOLIST_KEYSTORE=/home/usuario/.android/neolist-release.keystore
export NEOLIST_KEYSTORE_PASSWORD=...
export NEOLIST_KEY_ALIAS=neolist
export NEOLIST_KEY_PASSWORD=...

JAVA_HOME=/ruta/jdk17 /ruta/gradle-8.9/bin/gradle :app:assembleRelease
```

Sin esas variables se genera un release sin firmar. El APK firmado queda en
`app/build/outputs/apk/release/app-release.apk`.

## Permisos

En Android 17 la app solicita `ACCESS_LOCAL_NETWORK` al abrirse, porque el servidor está en la LAN. Si se deniega, no puede sincronizar.

## Ajustes

La pestaña **Ajustes** agrupa perfil, preferencias, seguridad y datos de la app.

- **Tema**: sistema, claro u oscuro. Se sincroniza con el backend y se aplica en
  todos los dispositivos del usuario.
- **Perfil**: cuenta, imagen de perfil de NeoID, servidor y estado de NeoID.
- **Aplicación**: versión, commit, versión del servidor, sincronización y logout.

El servidor por defecto es `https://neolist.home.arpa`, que necesita el DNS
local (`ns1`, 10.0.1.250) y la CA interna **MyHomeCA** instalada en el
almacén de CAs de usuario del móvil. Sin DNS, el fallback es
`https://10.0.1.10/neolist`, servido por el Caddy global con la misma CA.

## Tareas y recordatorios

Las tareas admiten una **fecha límite** opcional (se guarda a las 09:00 local
del día elegido) y la UI muestra "Vence hoy", "Vence mañana", la fecha o
"Vencida". Cada tarea con fecha programa un recordatorio local con
`WorkManager` en `core:sync/TaskReminders.kt`:

- El worker relee la tarea antes de notificar: si se completó, se borró o
  cambió de fecha, no avisa.
- Al completar o borrar se cancela el trabajo y la notificación.
- En Android 13+ se pide `POST_NOTIFICATIONS` la primera vez que se guarda una
  tarea con fecha; si se deniega, la tarea se guarda igual y solo se pierden
  los avisos.

## Bloqueo de la app

La sección **Ajustes → Seguridad** permite:

- Activar el bloqueo con huella o cara.
- Elegir el tiempo de bloqueo tras volver del segundo plano:
  inmediatamente, 30 s, 1 min o 5 min.
- **Bloquear ahora** para forzar el desbloqueo biométrico.
- Desactivar el bloqueo.

Controles de seguridad:

- Re-bloqueo tras el timeout configurado.
- La sesión se guarda cifrada con AES-256-GCM y su clave se envuelve con una
  clave RSA-OAEP de Android Keystore que exige autenticación biométrica fuerte
  por uso. El descifrado solo ocurre dentro de `BiometricPrompt.CryptoObject`,
  así que sin huella o cara no se puede recuperar la sesión aunque se copie el
  fichero de preferencias.
- La clave se invalida si se añaden o quitan inscripciones biométricas; en ese
  caso la app descarta la sesión y pide iniciar sesión otra vez.
- No se almacena ninguna huella ni dato biométrico.

## Login con NeoID

NeoList abre el `authorization_endpoint` en un Custom Tab. NeoID gestiona la
contraseña, TOTP o passkey; al terminar, redirige al loopback local
`http://127.0.0.1:53682/callback` y el backend intercambia el código con PKCE.

Al cerrar sesión, el backend intenta revocar también la sesión de NeoID con el
`id_token` de ese dispositivo. Si NeoID no responde, la sesión local de NeoList
se cierra igualmente.

El backend debe configurarse con:

```text
NEOLIST_NEODID_ISSUER=https://neoid.home.arpa
NEOLIST_NEODID_CLIENT_ID=neolist
NEOLIST_NEODID_REDIRECT_URI=http://127.0.0.1:53682/callback
NEOLIST_NEODID_SCOPES=openid profile email
```

## Tests

```bash
JAVA_HOME=/ruta/jdk17 /ruta/gradle-8.9/bin/gradle testDebugUnitTest
```
