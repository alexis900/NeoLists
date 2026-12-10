# ADR-0008: Los hábitos son tareas con registro de progreso

- **Estado:** Aceptado
- **Fecha:** 2026-12-11
- **Decisores:** Responsable técnico de NeoList

## Contexto

Se quiere seguir hábitos como "leer 10 páginas al día" o "no fumar". Los primeros son de
**acumular** (cada día suma hasta un objetivo); los segundos son de **evitar** (cada registro es una
recaída y lo que importa es la racha de días limpios).

La app ya tiene tareas con recurrencia, recordatorios, espacios compartidos, permisos, sync
offline-first y avatares. Un hábito, en el fondo, es una tarea recurrente con historial.

## Decisión

Un hábito es una **tarea** (`tasks.is_habit`) con:

- `habit_kind`: `build` (acumular) o `quit` (evitar).
- `habit_target` y `habit_unit`: objetivo diario y su unidad ("páginas", "vasos").
- Recurrencia, recordatorios y espacio se reutilizan tal cual.

El progreso va en `habit_entries`, una tabla **solo de inserción** con `(task_id, entry_date, amount)`:

- Varias filas por día se **suman**, así que dos dispositivos que apunten progreso a la vez no se
  pisan (no hay LWW que perder).
- En los hábitos `quit`, cualquier fila del día es una recaída y la racha se reinicia.
- Deshacer es un borrado lógico de la entrada.

Se sincroniza como una entidad nueva (`habit_entry`, create/delete) con la misma idempotencia que el
resto. La fecha la envía el cliente con su día local; el servidor acepta hasta un día por delante de
UTC para no romper husos horarios.

La interfaz es una pestaña propia en el dock, no un diálogo escondido.

## Alternativas descartadas

- **App separada:** obligaría a duplicar NeoID, JWT, sync, permisos y notificaciones.
- **Entidad `habits` propia:** duplica recurrencia, recordatorios y pertenencia a espacios, y obliga
  a mantener dos modelos de "cosa recurrente".
- **Guardar el progreso en un JSON de la tarea:** sin historial consultable ni suma entre
  dispositivos.

## Consecuencias

- Sin migración de datos: las tareas existentes quedan con `is_habit = false`.
- La racha se calcula en el cliente a partir de las entradas; el servidor no guarda agregados.
- Fuera de alcance a propósito: métricas de salud, gráficas y recomendaciones. Solo progreso, racha
  y registro.
- Si algún día se quiere una app de hábitos de verdad, está en `feature:habits` y dos tablas, sin
  arrastrar el resto.
