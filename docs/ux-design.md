# Diseño de experiencia y Material 3

## Identidad visual

App nativa en Jetpack Compose + Material 3 que traduce la paleta fría y de alto contraste del
ecosistema Neo (`NeoUI`) a roles de `ColorScheme`, sin compartir código con NeoUI.

### Mapeo de tokens

| Rol Material 3 | Claro | Oscuro | Token Neo de origen |
|---|---|---|---|
| `primary` | `#176B58` | `#4FB79B` | `--neo-color-accent` |
| `onPrimary` | `#FFFFFF` | `#06110D` | `--neo-color-accent-contrast` |
| `primaryContainer` | `#CFE7DF` | `#0F5143` | `--neo-primitive-green-100` / `800` |
| `onPrimaryContainer` | `#0B3B31` | `#E4F1ED` | `--neo-primitive-green-900` / `50` |
| `secondary` | `#3F514A` | `#8FA79D` | `--neo-text-secondary` |
| `secondaryContainer` | `#EDF3F0` | `#1B2823` | `--neo-surface-muted` |
| `background` | `#F6F8F7` | `#0E1512` | `--neo-surface-canvas` |
| `surface` | `#FFFFFF` | `#16201C` | `--neo-surface-raised` |
| `surfaceVariant` | `#EDF3F0` | `#1B2823` | `--neo-surface-muted` |
| `onBackground` / `onSurface` | `#111A17` | `#E6F0EB` | `--neo-text-primary` |
| `onSurfaceVariant` | `#3F514A` | `#B6CBC2` | `--neo-text-secondary` |
| `outline` | `#5A6C64` | `#7D9A8E` | `--neo-border-control` |
| `outlineVariant` | `#D8E2DD` | `#2A3A34` | `--neo-border-default` |
| `error` | `#B3261E` | `#FFB4AB` | `--neo-color-danger` |
| `errorContainer` | `#FBE7E5` | `#2B1715` | `--neo-color-danger-subtle` |

- **Color dinámico** desactivado por defecto para conservar la identidad esmeralda; conmutable en
  ajustes.
- **Formas:** radios Neo (`small 8.dp`, `medium 12.dp`, `large 16.dp`, `extraLarge 24.dp`).

### Avatares

- Un único componente (`NeoAvatar` en `core:designsystem`) cubre perfil, miembros y responsables.
- Con foto de NeoID, la imagen se recorta en círculo y aparece con un fundido corto sobre las
  iniciales, sin saltos al cargar.
- Sin foto, iniciales de una o dos palabras sobre un color sólido estable derivado del `user_id`:
  dos miembros del mismo espacio nunca comparten color por azar. El texto es blanco y mantiene
  contraste AA en claro y oscuro.
- El tamaño manda la tipografía (36 % del diámetro, entre 10 y 26 sp), así que las iniciales no se
  recortan en avatares de 28 dp ni quedan diminutas en el de 56 dp.
- En un stack, los avatares se solapan 8 dp con un anillo de 2 dp del color de la superficie y el
  resto se resume en una insignia `+N`.

## Principios de uso

1. **Captura sin fricción.** Abrir la app y añadir tarea o ítem en dos toques: FAB → hoja inferior
   con campo autoenfocado, selector de espacio (`Personal` / `Home`) y chips rápidos (`Hoy`,
   `Asignar a mi pareja`).
2. **Cambio de espacio inmediato.** Píldora de workspace en la barra superior (`All | Personal |
   Home` con avatar); icono de candado o persona para lo privado y de grupo para lo compartido.
3. **Autoría y asignación claras.** Chips con iniciales, "Added by Sam" y acción "Claim / Assign to
   me" en tareas sin asignar.
4. **Listas pensadas para la compra.** `kind = shopping` agrupa lo marcado en una sección
   colapsable; cantidad inline (`2 L`, `500g`); marcado con háptica.
5. **Sync discreto.** Nube con check si está al día, spinner al sincronizar, píldora ámbar
   `Offline · 3 pending` si hay cambios sin conexión; nunca un banner permanente.
6. **Sin hinchazón de gestión de proyectos.** Sin Gantt, kanban, story points ni árboles de permisos.

## Navegación

Barra inferior con tres destinos:

1. **Tasks** — filtros `Today`, `Upcoming`, `Completed` y filtro por espacio.
2. **Lists** — tarjetas de listas personales y compartidas (compra, maleta, tareas del fin de
   semana).
3. **Spaces** — ajustes de espacios, invitaciones por código o enlace, diagnóstico de sync,
   servidor y cuenta.

## Accesibilidad

- Contraste AA en ambos temas; el color nunca es el único indicador de estado.
- Objetivos táctiles de 48 dp, etiquetas semánticas en iconos y estado de sync anunciado.
- Texto escalable sin truncar títulos críticos; foco visible en navegación con teclado.
