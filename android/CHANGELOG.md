# Changelog

## 0.47.1

### Fixed

- **Ayuda**: el renderizador Markdown conserva el párrafo introductorio que aparece antes de la
  primera sección `##`, de modo que los cambios iniciales de la ayuda del servidor se ven en la app.

## 0.47.0

### Added

- **Ayuda servida por el servidor** en Markdown, en español e inglés (`GET /v1/help?lang=es|en`).
  La sección **Ajustes → Ayuda** descarga y renderiza el documento, guarda la última copia para
  funcionar sin conexión y permite actualizar la ayuda editando `backend/help/es.md` o
  `backend/help/en.md` sin reinstalar la app. El backend incorpora copias embebidas como respaldo.

## 0.46.1

### Fixed

- **Fechas en lenguaje natural**: se toleran pequeñas erratas en las palabras clave (por ejemplo
  «pasado malañana a las 15») sin afectar a números ni conectores.

## 0.46.0

### Added

- **Estadísticas** en Ajustes: tareas completadas por periodo (semana, mes, trimestre), espacio y
  prioridad, tendencia frente al periodo anterior, tiempo medio de finalización y gráfica de
  actividad diaria; además, adherencia y rachas de hábitos por hábito y mejor día de la semana.
  Todo se calcula localmente respetando la zona horaria y el inicio del día configurado.
- **Fechas en lenguaje natural** al añadir una tarea rápida: «mañana 18:00», «el lunes»,
  «cada viernes», «todos los días 8h», «25/12 10:00», etc., con repetición automática.
- **Ajustes → Ayuda** con guía rápida y ayuda de fechas en lenguaje natural, añadir rápido,
  estadísticas y sincronización.

## 0.45.0

### Changed

- **Rediseño de Tareas rápidas**: la hoja de nueva tarea usa el lenguaje Material You con cabecera y
  cierre, tarjeta de título y notas sin bordes, cada acción activa en su propia tarjeta con icono y
  botón «Añadir tarea» destacado. La vista previa de Ajustes → Añadir rápido refleja el nuevo diseño.

## 0.44.0

### Added

- **Reordenar subtareas** manteniendo pulsado el asa de arrastre en el detalle de la tarea; el
  nuevo orden se guarda como `position` y se sincroniza.

## 0.43.0

### Added

- **Ajustes → Añadir rápido**: vista previa de la tarjeta de nueva tarea, activación y
  reordenación de acciones (espacio, responsable, prioridad, fecha y repetición, recordatorio,
  etiquetas, fecha límite, ubicación y adjunto), con restauración de valores predeterminados.
- **Fecha límite, ubicación y adjunto** en las tareas, con sincronización completa (backend,
  modelo local, recordatorios y detalle de tarea). El adjunto se guarda como enlace http(s) y la
  ubicación como texto.
- Preferencia sincronizada `quick_add_actions` por usuario, además de la persistencia local.

## 0.42.0

### Added

- **Ubicación del botón +** (izquierda, centro o derecha) y **Restaurar valores predeterminados**
  en Ajustes → Menú de navegación. La posición se aplica a los botones flotantes de Buzón, Hábitos y
  Listas y se sincroniza por usuario (`fab_position`).

## 0.41.0

### Changed

- La configuración del **Menú de navegación** (orden, pestañas ocultas y contador de tareas) se
  guarda por usuario y se sincroniza con la cuenta (`nav_tab_order`, `hidden_nav_tabs`,
  `nav_task_badge`), igual que el tema o el inicio del día.

## 0.40.1

### Added

- Los elementos del **Menú de navegación** se pueden reordenar arrastrando el asa; el orden se
  guarda localmente y se aplica a la barra inferior (Ajustes sigue fijo al final).

## 0.40.0

### Added

- **Menú de navegación personalizable** en Ajustes: contador de tareas visible en la pestaña Buzón
  (badge), activar/ocultar pestañas Hábitos, Listas y Espacios, y acción Mostrar/Ocultar todos.
  Ajustes permanece siempre visible. Estilo Material You con tarjetas y controles tonales.

## 0.39.1

### Fixed

- Al reiniciar o actualizar la app se perdía el estado del interruptor **Aceptar CAs instaladas por
  el usuario** hasta volver a tocarlo, provocando errores de sincronización TLS con la CA interna.
  La preferencia persistida se aplica ahora en cada petición.

## 0.39.0

### Added

- **Negro OLED**: opción en Ajustes → Preferencias para usar fondo negro puro y superficies casi
  negras cuando el tema oscuro está activo; se guarda localmente en el dispositivo.

## 0.38.1

### Changed

- La pantalla de **Ajustes** vuelve a tarjetas Material You con esquinas redondeadas, iconos en
  contenedor circular tonal y chevron, manteniendo las cabeceras de sección de color de acento.

## 0.38.0

### Changed

- **Tareas como Buzón**: nueva vista inicial **Buzón** con las tareas abiertas, título propio y FAB
  grande redondeado; el resto de vistas (Hoy, Próximas, Todas, Calendario) siguen disponibles.
- **Estados vacíos** con ilustración, título y subtítulo en Tareas, Hábitos, Listas y Espacios,
  siguiendo la referencia de diseño.
- La vista inicial *Todas* pasa a mostrarse como *Buzón* en Preferencias.

## 0.37.4

### Changed

- El interruptor de **CAs instaladas por el usuario** en Ajustes → Cuenta se mueve al modal de
  *Cambiar servidor*, junto a la URL.

## 0.37.3

### Changed

- Al configurar o cambiar el servidor se comprueba primero que `GET /v1/meta` responde como
  `neolist-server` (con versión y tamaño de lote válidos) antes de aceptar la URL; si no responde
  o no es NeoList se muestra el error y no se guarda. En *Cambiar servidor* la sesión actual solo se
  cierra tras validar el nuevo host.

## 0.37.2

### Fixed

- Desactivar **Aceptar CAs instaladas por el usuario** ya no crashea: el cierre de conexiones TLS
  (`connectionPool.evictAll()`) y la limpieza de la base local (`clearAllTables`) se ejecutan en
  hilo de E/S en vez del hilo principal.

## 0.37.1

### Fixed

- El interruptor de **CAs instaladas por el usuario** también está en Ajustes → Cuenta, para poder
  activarlo con una sesión ya iniciada tras actualizar desde una versión que confiaba en ellas por
  defecto.

## 0.37.0

### Added

- Interruptor **Aceptar CAs instaladas por el usuario** en la configuración del servidor y en la
  pantalla de inicio de sesión: por defecto solo se confían los certificados del sistema; al
  activarlo se acepta también la CA interna del homelab. El cambio se aplica al instante (reinicia
  las conexiones TLS) y es local al dispositivo.

## 0.36.0

### Security

- Auditoría completa y correcciones de seguridad en backend, panel admin, base de datos,
  despliegue y app Android.
- **Sesiones:** desactivar cuenta, revocar dispositivo o hacer logout invalida el access token al
  instante; SSE revalida cuenta/dispositivo y caduca con el token; el login local no filtra emails
  por tiempo; cambiar de servidor o invalidar la llave biométrica borra datos/cachés/notificaciones
  y nunca envía tokens a otro host; una sesión expirada elimina sus tokens.
- **Panel admin:** cookie `Secure`, rechazo de peticiones cross-origin, búsqueda `LIKE` escapada,
  token mínimo de 32 caracteres, sesión en memoria y rate limit por IP (sin bypass por Bearer falso).
- **Backend:** CORS permisivo eliminado y cabeceras de seguridad (HSTS, nosniff, CSP en admin…);
  límites de tasa con cota de memoria y cupos para pull/SSE/avatares/invitaciones; `X-Forwarded-For`
  solo desde proxies configurados; `/metrics` con token obligatorio; validación estricta de
  configuración; avatares sin SVG y con límite de tamaño; `invite_only` también en NeoID; paginación
  de pull sin saltos con membresías revocadas; idempotencia de push serializada; validación completa
  de payloads de sync; purga de hábitos solo de registros propios.
- **Despliegue:** contenedor no root sin capacidades, Postgres con contraseña propia y rol sin
  superuser, `.dockerignore`, puerto enlazado a `NEOLIST_BIND_IP`, acciones de CI fijadas por SHA,
  permisos mínimos y borrado del keystore temporal.
- **Android:** `FLAG_SECURE`, notificaciones con versión pública y widget oculto sin sesión,
  `BIND_APPWIDGET`, validación de URLs/OIDC/callback loopback, lectura y validación de backups
  limitada a 5 MiB, limpieza de exportaciones y logging solo en debug.
- Dependencias: `serde`/`serde_json` actualizados por RUSTSEC-2026-0649/0650/0659.

## 0.35.0

### Added

- **Panel web de administración** en `/admin` (servido por `neolist-server`, sin contenedor
  aparte): resumen de la instancia, usuarios (activar/desactivar), espacios, invitaciones
  pendientes, auditoría y purga de los datos de un perfil en un espacio. Requiere
  `NEOLIST_ADMIN_TOKEN`; sin él el panel no existe. La app Android no cambia.

## 0.34.0

### Added

- **Administración** en Ajustes: borrar todas **mis** tareas, hábitos (con sus registros y
  recordatorios) o listas de un espacio. Solo afecta a lo creado por el usuario actual; lo de otros
  miembros no se toca. Se aplica en el servidor con borrado lógico y se sincroniza con el resto de
  dispositivos.

## 0.33.0

### Changed

- Los selectores de **inicio del día** y **hora por defecto** ya no son desplegables: abren un modal
  Material 3 con las 24 horas en punto como chips, con la actual marcada.

## 0.32.1

### Fixed

- Cambiar el inicio del día (o el acento y las fechas relativas desde otras pantallas) ya se envía
  en el PUT de preferencias; antes el servidor conservaba el valor anterior y podía revertirlo en el
  siguiente refresco.

## 0.32.0

### Added

- **Inicio del día**: en Ajustes → Preferencias se elige a qué hora empieza "Hoy" (0–23, por
  defecto medianoche). Afecta a la vista Hoy de tareas y hábitos, a los estados "vence hoy/mañana",
  a las rachas y al registro por defecto, pensado para turnos de noche. Se sincroniza con la cuenta
  (`day_start_hour`).

## 0.31.0

### Added

- **Tamaño de texto**: Pequeño, Normal o Grande en Ajustes → Preferencias; escala toda la tipografía
  de la app y se guarda en el dispositivo.
- **Fechas relativas**: las tareas y los registros de hábitos muestran "Hoy", "Ayer" y "Mañana" en
  lugar de la fecha; se puede desactivar en Preferencias y se sincroniza con la cuenta
  (`relative_dates`).

## 0.30.0

### Added

- **Sincronizar solo con Wi-Fi**: interruptor en Ajustes → Preferencias. Con la red móvil no se
  sube ni baja nada y el estado de sync pasa a "sin conexión" mientras haya cambios pendientes.
- **Restaurar copia**: en Ajustes → Acerca de se puede elegir un JSON exportado; importa tareas,
  listas, etiquetas, hábitos, categorías y registros en los espacios a los que perteneces, conserva
  lo que ya existe y encola lo nuevo para sincronizarlo.
- **Resincronizar desde cero**: vacía la copia local, sube antes lo pendiente y lo descarga todo de
  nuevo del servidor.

### Fixed

- Acerca de hace scroll: los últimos botones ya no quedan cortados en pantallas bajas.

## 0.29.2

### Fixed

- Las tarjetas de Espacios, Listas y Tareas vuelven a verse: usaban el color `surface`, que con
  el tema personalizable coincide con el fondo; ahora usan `surfaceVariant` como el resto de
  pantallas.

## 0.29.1

### Fixed

- En Acerca de, el texto de la copia de seguridad menciona ya los hábitos, categorías y registros que
  se exportan.
- El botón "Sincronizar ahora" ya no se corta por el borde inferior: el Scaffold de Ajustes restaba
  dos veces el inset de la barra de navegación.

## 0.29.0

### Added

- **Acento del sistema**: en Android 12 o superior el color de acento puede seguir los colores del
  fondo de pantalla (Material You); en versiones anteriores usa coral. Se elige con el primer
  círculo, de degradado, en Ajustes → Preferencias y se guarda como `accent_color = "system"`.

## 0.28.0

### Added

- **Tema personalizable**: además de claro/oscuro/sistema, la app deja elegir el color de acento
  (coral, esmeralda, azul, índigo, violeta, ámbar, rosa o turquesa) en Ajustes → Preferencias. El
  color se sincroniza con la cuenta y viaja a todos los dispositivos.
- Superficies neutras renovadas (blanco y gris claro en claro, grises carbón en oscuro) para que el
  acento mande en botones, pestañas y estados seleccionados.

## 0.27.0

### Added

- **Hábitos privados**: cada hábito puede ser compartido con el espacio o privado para su dueño,
  también dentro de un espacio compartido. Los privados no aparecen en el pull, el progreso ni la
  exportación de los demás, y nadie más puede editarlos, registrar avances ni ponerles recordatorio.
- **Recordatorio por miembro**: cada miembro del espacio tiene su propio horario para un hábito
  compartido, sincronizado entre sus dispositivos; el de un miembro no pisa ni borra el de otro.

## 0.26.0

### Added

- **Recordatorios sincronizados**: el horario y los días del recordatorio viajan con el hábito, así
  que el mismo ajuste aparece en todos los dispositivos y miembros del espacio. Cada dispositivo
  programa su alarma local y sigue callando si ya hay progreso ese día.

## 0.25.1

### Fixed

- El mapa de calor de estadísticas se dibuja ahora como 7 filas (lunes a domingo) por 8 columnas
  (semanas), alineado con el calendario; antes eran 8 filas de 7 días sin correspondencia con los
  días de la semana.

## 0.25.0

### Added

- **Vista Hoy**: solo los hábitos que tocan hoy, ordenados con los pendientes primero, cuántos van
  hechos y un toque para registrar lo que falta del objetivo del día.
- **Estadísticas por hábito**: cumplimiento del periodo, comparación con el periodo anterior y un
  mapa de calor de las últimas ocho semanas.
- **Recordatorio condicionado**: si hoy ya hay progreso suficiente (propio en objetivos individuales,
  de todo el espacio en los compartidos) la notificación no llega.

## 0.24.1

### Fixed

- Borrar un hábito borra también sus registros para todos los miembros del espacio; antes quedaban
  vivos en el servidor y en la exportación aunque el hábito ya no se viera.

## 0.24.0

### Added

- **Editar, pausar y archivar hábitos**: el detalle abre el mismo formulario del alta para cambiar
  nombre, objetivo, frecuencia, categoría o descripción; el nuevo estado pausado se marca en la
  lista y hay un filtro para ver los archivados y reactivarlos.
- **Registrar en días pasados**: el registro admite cualquier fecha del último mes, y un registro
  propio se puede corregir (cantidad o nota) sin borrarlo, conservando el historial.
- **Gestión de categorías**: renombrar y borrar desde el formulario; los hábitos que usaban la
  categoría se quedan sin ella y conservan sus registros.
- **Exportación de hábitos**: el JSON y el Markdown incluyen hábitos, categorías y registros, con
  el objetivo, la frecuencia y cada anotación.

## 0.23.0

### Added

- **Hábitos** con pestaña propia en el dock: de acumular (leer 10 páginas) o de evitar (no fumar),
  con objetivo y unidad y vistas de día, semana y mes. Los registros son acumulativos (anotar 5 y
  luego 10 suma 15) y se puede deshacer el propio; la racha y el progreso del periodo se calculan en
  el dispositivo. En los hábitos de evitar cada registro es una recaída.

- **Hábitos compartidos**: el objetivo puede ser propio de cada miembro o común al espacio, con
  frecuencia diaria, semanal, mensual o personalizada, días de la semana, categorías y notas en cada
  registro. La pestaña muestra el progreso propio y el de todo el espacio, y el detalle lista el
  avance por miembro y los últimos registros. El progreso se sincroniza entre dispositivos y
  miembros del espacio, y nadie edita los registros de otro.

- **Recordatorios de hábitos** en el detalle: hora, días concretos o todos los días, con permiso de
  notificaciones en Android 13+. Son locales a cada dispositivo, respetan el modo silencioso y las
  horas de silencio, y se reprograman al reiniciar el teléfono o actualizar la app.

- **Exportación** desde Ajustes → Acerca de: copia de espacios, miembros, tareas, listas, ítems y
  etiquetas en JSON o Markdown, compartida con la hoja del sistema (archivos, correo, nube).

### Changed

- La copia local de hábitos pasa a entidades propias (categorías y registros aditivos con autor) en
  la base Room v9. La migración conserva los datos existentes.


## 0.22.0

### Fixed

- La caché en memoria de avatares caduca a los cinco minutos. Con la URL estable de NeoID, una foto
  nueva aparece sin reiniciar la app ni volver a iniciar sesión.


## 0.21.0

### Added

- **Tareas completadas** en Ajustes → Acerca de: cuántas se han completado hoy, en los últimos 7 días y
  en los últimos 30. Se calcula sobre la copia local, así que funciona sin conexión.


## 0.20.0

### Added

- **Diagnóstico de sincronización** en Ajustes → Acerca de: última sincronización, cambios pendientes
  de subir y conflictos resueltos por el servidor, con su motivo y acción para descartarlos.

### Fixed

- Si el servidor pide un resync completo porque purgó tombstones antiguos, la app ahora vacía la copia
  local (respetando las operaciones pendientes) y vuelve a pedir el delta desde cero, en lugar de
  dejar entidades borradas que nunca llegaban a desaparecer.


## 0.19.0

### Added

- La pantalla de acceso respeta el modo del servidor: si `/v1/meta` no anuncia `local_password`, se
  oculta el formulario y solo queda "Continuar con NeoID"; si no hay ningún método, lo explica en
  lugar de mostrar campos que fallarían.

## 0.18.0

### Changed

- **Avatares rediseñados**: un único `NeoAvatar` en `core:designsystem` sustituye a las dos
  implementaciones anteriores. Sin foto de NeoID, cada miembro recibe iniciales con un color estable
  derivado de su id, así que dos personas nunca se confunden en una lista; la tipografía escala con
  el tamaño del avatar y respeta emojis. Con foto, la imagen aparece con un fundido sobre las
  iniciales.
- Los avatares apilados de un espacio se solapan con un anillo del color de la superficie y el
  contador de miembros restantes pasa a ser una insignia circular.

### Fixed

- Las imágenes de miembro ya no se vuelven a descargar al reciclar filas ni al regresar a la
  pantalla: hay caché en memoria de los bytes y `Cache` de OkHttp, que hasta ahora ignoraba el
  `max-age` del servidor. Las fotos se decodifican fuera del hilo principal y al tamaño en que se
  pintan.
- Los avatares del apilado anuncian el nombre del miembro a los lectores de pantalla.

## 0.17.2

### Fixed

- Los cambios locales se envían en cuanto la app está en primer plano: un
  observador del outbox dispara la sincronización inmediata si hay operaciones
  pendientes, sin esperar a WorkManager (que podía tardar más de 5 s).

## 0.17.1

### Fixed

- Publicación automática en NeoStore desde GitHub Releases y sincronización
  push mediante SSE.
- Límite de subida de APK en la API de NeoStore y separación entre envío y
  aprobación.

## 0.17.0

### Changed

- **Sincronización push** con Server-Sent Events: el servidor avisa a los
  clientes abiertos cuando otro miembro cambia un espacio, en lugar de esperar
  al sondeo de 5 s. Si el canal falla o el servidor no lo soporta, la app vuelve
  al sondeo cada 5 s. En segundo plano sigue WorkManager.

## 0.16.0

### Changed

- **Sincronización rápida en primer plano**: mientras la app está abierta
  consulta cambios al servidor cada 5 segundos, por LAN o por Internet, para
  que otra persona los vea casi al instante. En segundo plano se mantiene la
  sincronización periódica de WorkManager.

## 0.15.0

### Added

- **Archivo**: la vista de completadas pasa a llamarse Archivo y mantiene la
  paginación de 30.
- **Papelera** con las tareas eliminadas y botón **Restaurar**. La restauración
  se sincroniza con el servidor mediante la operación `restore`; las subtareas
  se restauran por separado.
- El backend acepta `op_type: "restore"` para tareas y lo propaga a los demás
  clientes.

## 0.14.0

### Changed

- **Android 17**: `compileSdk` y `targetSdk` 37, AGP 9.1.1, Gradle 9.3.1 y
  Kotlin 2.2.10 con Kotlin integrado.
- La app solicita **acceso a la red local** (`ACCESS_LOCAL_NETWORK`) al
  abrirse. Sin ese permiso no puede conectar con el servidor en la LAN.
- **Cambiar servidor** desde Ajustes → Cuenta sin cerrar la sesión; acepta
  URLs con `/v1` y lo elimina antes de guardar.

## 0.13.0

### Added

- **Widget de inicio** con las tareas de hoy (y vencidas), botón de
  **Nueva tarea** para abrir la captura rápida y acceso a la app.
- **Atajo "Nueva tarea"** al mantener pulsado el icono de NeoList; abre la app
  directamente en el formulario de creación.

## 0.12.0

### Added

- **Gestionar espacios compartidos** desde el icono de menú de cada espacio:
  renombrar, ver miembros y rol, expulsar miembros, salir del espacio, ver y
  revocar invitaciones pendientes y transferir la propiedad.
- **Invitaciones por email**: si se indica un email al invitar y NeoList tiene
  configurado el gateway de correo de NeoID, el invitado recibe el código.
  Si el envío falla, la invitación sigue siendo válida y el código se muestra
  en la app.
- El gateway usa `NEOLIST_MAIL_GATEWAY_URL` y `NEOLIST_MAIL_GATEWAY_TOKEN`
  (o `_FILE`); sin configurar, el comportamiento es el actual.
- El backend confía en la CA del homelab con `NEOLIST_CA_CERT_FILE` y añade
  scripts de copia de seguridad y simulacro de restauración.

### Changed

- Renombrar un espacio o transferir la propiedad pasa por endpoints
  autenticados y se propaga a los demás miembros en la siguiente
  sincronización. Los miembros de solo lectura ya no pueden editar el espacio
  mediante la sincronización.

## 0.11.0

### Added

- **Eliminar un espacio compartido**: el propietario puede borrarlo desde
  **Espacios** con confirmación previa. Se revoca la pertenencia de todos los
  miembros y cada cliente purga su copia local en la siguiente sincronización.
- Los espacios personales no se pueden eliminar.

## 0.10.0

### Added

- En los espacios compartidos se muestran las **fotos pequeñas de los
  miembros** bajo el nombre del espacio. Si un miembro no tiene foto, se usan
  sus iniciales.
- Endpoint autenticado para que un miembro del espacio obtenga la foto de otro
  miembro; el servidor la proxya desde NeoID.

## 0.9.2

### Added

- **Arrastrar para reordenar** tareas con el asa de la tarjeta. El orden se
  guarda como `position` y se sincroniza.
- La reordenación está activa en la vista **Todas / Abiertas** con un espacio
  concreto y sin búsqueda ni filtros.

## 0.9.1

### Fixed

- Cambiar el idioma de la app ya no provoca un cierre: el idioma se aplica con
  el mecanismo de locale por aplicación de AppCompat, sin sustituir el contexto
  de la actividad que necesita Hilt.

## 0.9.0

### Added

- Ajustes de **formato de hora** (24 h o 12 h) y **formato de fecha**
  (`31/12/2026` o `12/31/2026`), aplicados a las fechas límite.
- **Idioma de la app** (sistema, español o inglés) sin cambiar el idioma del
  teléfono.
- Los tres ajustes se sincronizan con el servidor y se recuperan al iniciar
  sesión.

## 0.8.0

### Added

- **Horas de silencio**: los recordatorios que caen dentro de la franja
  configurada se muestran sin sonido ni vibración.
- Ajustes de **sonido** y **vibración** de las notificaciones. Se aplican con
  canales de notificación separados.
- Estos ajustes se guardan también en el servidor y se recuperan al iniciar
  sesión.

## 0.7.2

### Changed

- **Ajustes** reorganizados en secciones con pantalla propia: **Cuenta**,
  **Preferencias**, **Recordatorios**, **Seguridad** y **Acerca de**. Cada fila
  muestra un resumen y se entra tocándola.

## 0.7.1

### Changed

- La hora por defecto, el inicio de semana y la vista inicial se guardan
  también en el servidor y se recuperan al iniciar sesión en otro dispositivo.

## 0.7.0

### Added

- Ajustes: **hora por defecto** para las tareas con fecha (antes fija a las
  09:00), **inicio de semana** (lunes o domingo) para el calendario y **vista
  inicial** al abrir Tareas (Hoy, Todas o Calendario).

## 0.6.0

### Added

- Vista **Calendario**: rejilla mensual con navegación anterior/siguiente y
  botón **Hoy**. Cada día muestra el número de tareas y, al seleccionarlo, la
  lista de tareas de ese día con acceso al detalle.
- Las tareas del calendario se consultan por rango de fechas del mes visible,
  con un índice nuevo (`workspaceId`, `dueAtMillis`).

## 0.5.2

### Changed

- **Completadas** ya no tiene corte de 30 días: pagina todas las tareas
  completadas de 30 en 30 con **Cargar más**.

## 0.5.1

### Changed

- La vista **Completadas** solo muestra las tareas completadas en el último mes y
  carga como máximo 50 a la vez, con **Cargar más**. Así la lista no se degrada
  con miles de tareas.
- Filtros explícitos **Abiertas / Completadas / Todas** en lugar de “Incluir
  completadas”.
- La vista de abiertas deja de cargar las tareas completadas y las subtareas se
  consultan aparte, con índices para paginación y subtareas.

## 0.5.0

### Added

- Tareas recurrentes: cada día, laborables, cada semana, cada mes o cada año.
  Al completar una tarea recurrente, su fecha avanza a la siguiente ocurrencia y
  el recordatorio se reprograma. Las tareas recurrentes necesitan fecha límite.
- Selector de repetición en el detalle y al crear tareas; la tarjeta muestra la
  regla con un icono.

## 0.4.0

### Added

- Subtareas: una tarea puede tener un nivel de subtareas. Se añaden, marcan y
  borran desde el detalle de la tarea, y la tarjeta muestra el progreso
  (`2 de 3 subtareas`).
- Al borrar una tarea padre se borran también sus subtareas.

## 0.3.1

### Changed

- Se permiten las capturas de pantalla y la miniatura en la vista de recientes;
  se retira `FLAG_SECURE` de la actividad principal.

## 0.3.0

### Added

- Etiquetas por espacio: se crean, renombran y borran con un color propio desde
  el filtro de etiquetas. Cada tarea puede llevar varias etiquetas, que se
  muestran en su tarjeta y se pueden filtrar.
- Las etiquetas se sincronizan con el servidor como una entidad más y viajan en
  el campo `label_ids` de cada tarea.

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
