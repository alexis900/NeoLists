# Changelog

## 0.2.13

### Added

- Vistas **Hoy / Próximas / Todas** en Tareas, con búsqueda por texto y filtro
  por prioridad.
- Acción **Posponer 1 h** en la notificación del recordatorio; pospone el aviso
  sin cambiar la fecha de la tarea.

## 0.2.12

### Fixed

- Los recordatorios usan alarmas exactas (`AlarmManager`) en lugar de WorkManager,
  así que suenan a su hora aunque la app esté cerrada o el móvil entre en Doze.
  Se reprograman al reiniciar el teléfono o actualizar la app.

## 0.2.11

### Added

- Acción **Completar** en la notificación del recordatorio: marca la tarea como
  hecha y detiene la repetición sin abrir la app.

## 0.2.10

### Added

- La fecha límite admite hora: además del día se elige la hora del recordatorio
  (por defecto 09:00). La tarea muestra la hora y el aviso se programa a esa
  hora exacta.
- La tarjeta de cada tarea muestra su prioridad (baja, media o alta).

## 0.2.9

### Added

- El intervalo de repetición de los recordatorios es configurable en
  **Ajustes → Recordatorios**: no repetir, 30 minutos, 1, 2, 4 u 8 horas
  (por defecto, 2 horas).

## 0.2.8

### Added

- Recordatorios recurrentes: si una tarea con fecha límite sigue abierta, la
  notificación se repite cada 2 horas hasta completarla o borrarla. Si la fecha
  ya había pasado al programarla, el primer aviso llega al minuto.

## 0.2.7

### Added

- Fecha límite opcional en las tareas (selector de fecha; se muestra como
  "Vence hoy", "Vence mañana", vencida, etc.).
- Recordatorio local por tarea con WorkManager a las 09:00 del día elegido.
  El worker relee la tarea, así que una tarea completada, borrada o con otra
  fecha no genera avisos obsoletos. La app pide `POST_NOTIFICATIONS` la primera
  vez que se guarda una tarea con fecha.

### Changed

- Nuevo icono adaptativo: fondo con gradiente azul marino, checklist con dos
  personas y capa monocroma para los iconos temáticos de Android 13+.
- Tocar una tarea abre su detalle para editar título, notas, prioridad y
  fecha. La casilla sigue siendo lo único que la marca como completada.
- Eliminar una tarea pide confirmación desde el detalle o con el swipe lateral;
  la fila ya no tiene papelera.

## 0.2.6

### Changed

- El servidor por defecto pasa a `https://neolist.home.arpa`, que usa el DNS
  local y el certificado de la CA interna. Requiere instalar **MyHomeCA** en
  el almacén de CAs de usuario del dispositivo; `https://10.0.1.10/neolist`
  sigue disponible como fallback sin DNS.

### Fixed

- `normalizeServerUrl` ya no acepta `http://` como dirección válida: las barras
  finales se recortan después de detectar el esquema.
- `core:model` declara la dependencia `junit` que ya usaban sus tests.

## 0.2.5

### Fixed

- El interceptor de red conserva la ruta base del servidor, de modo que
  `https://10.0.1.10/neolist` funciona detrás del Caddy global.

## 0.2.4

### Changed

- El build release confía también en las CA instaladas por el usuario para
  aceptar la CA interna del homelab; el servidor por defecto pasa a
  `https://10.0.1.10/neolist`, servido por el Caddy global junto a NeoID.

## 0.2.3

### Added

- `GET /v1/auth/avatar`: el backend descarga la imagen de NeoID y la sirve al
  cliente autenticado, de modo que el móvil no necesita resolver el issuer ni
  confiar en su CA interna.

### Fixed

- La imagen de perfil de NeoID carga en builds **debug**: además del proxy, la
  configuración de red de debug confía en las CA instaladas por el usuario.

## 0.2.2

### Added

- La imagen de perfil de NeoID se muestra en **Ajustes → Perfil**. El backend
  guarda el claim `picture` del `id_token` al iniciar sesión y lo expone como
  `avatar_url`; si no hay imagen, se usan las iniciales.
- Migración `0004_user_avatar_url.sql` y `avatar_url` en el perfil de usuario.

## 0.2.1

### Security

- La sesión guardada queda ligada a la biometría del dispositivo: se cifra con
  AES-256-GCM y la clave AES se envuelve con una clave RSA-OAEP de Android
  Keystore que exige autenticación biométrica (`AUTH_BIOMETRIC_STRONG`) por uso.
  Sin `BiometricPrompt.CryptoObject` no se puede descifrar, aunque se copie el
  fichero de preferencias.
- El diálogo de desbloqueo usa `CryptoObject` y valida la huella o la cara; ya
  no se admite PIN/patrón porque la clave de Keystore no lo autoriza.
- La clave se invalida si cambian las inscripciones biométricas; la app borra la
  sesión y pide iniciar sesión de nuevo.
- La sesión anterior (solo Tink) se migra al nuevo formato al arrancar si el
  bloqueo biométrico está activo.

### Changed

- **Bloquear ahora** y el re-bloqueo por timeout vacían la sesión en memoria:
  la app vuelve a la pantalla de desbloqueo y no reabre los datos sin huella.
- El tiempo de espera solo cuenta desde una sesión desbloqueada, para que la
  propia pantalla de bloqueo no reinicie el temporizador.

### Fixed

- **Cerrar sesión** desde la pantalla de desbloqueo revoca la sesión del
  servidor y de NeoID aunque la sesión local siga cifrada, usando el device id y
  la URL guardados.
- Al cerrar sesión se elimina también la clave biométrica de Keystore.

## 0.2.0

### Added

- Pestaña **Ajustes** con perfil, preferencias, seguridad y datos de la app.
- Tema sistema/claro/oscuro sincronizado con el backend (`/v1/preferences`).
- Bloqueo de la app con huella, cara o PIN/patrón del dispositivo.
- Bloqueo tras volver del segundo plano, con timeout configurable
  (inmediato, 30 s, 1 min o 5 min).
- Botón **Bloquear ahora**.
- `FLAG_SECURE` para ocultar la app en capturas y en la vista de recientes.
- Fallback a PIN/patrón en Android 11+.
- Firma de release mediante variables de entorno.
- Login OIDC con NeoID y passkeys gestionadas por NeoID.
- Cerrar sesión en NeoList revoca también la sesión de NeoID usando el
  `id_token` guardado por el backend por dispositivo (best effort).
- La configuración biométrica (huella/PIN y timeout) es local al dispositivo;
  el tema es la preferencia que se sincroniza.
