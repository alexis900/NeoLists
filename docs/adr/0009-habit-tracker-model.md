# ADR-0009: Habit Tracker con entidades propias y registros acumulativos

- **Estado:** Aceptado
- **Fecha:** 2026-12-11
- **Decisores:** Responsable técnico de NeoList
- **Sustituye en parte a:** [ADR-0008](0008-habits-as-tasks.md) (hábitos como tareas)

## Contexto

La primera versión modelaba un hábito como una tarea con `is_habit` y guardaba el progreso en
`habit_entries`, con un registro por día. La especificación del Habit Tracker pide algo más amplio:
entidades propias (`Habit`, `HabitSchedule`, `HabitCompletion`, `HabitCategory`, `HabitReminder`),
hábitos personales y compartidos por hogar, objetivos individuales y colectivos, frecuencias
configurables, categorías, recordatorios y estadísticas de cumplimiento. Además, los registros deben
poder ser **parciales y acumulativos** (5 + 10 páginas = 15), no un valor único diario.

## Decisión

1. **Entidades propias.** Los hábitos dejan de ser tareas: `habits`, `habit_completions`,
   `habit_categories` y `habit_reminders`. Las tareas mantienen su semántica (`open/completed`,
   recurrencia, recordatorios) y no se mezclan con cantidades ni frecuencias.
2. **Registros acumulativos.** Cada `habit_completion` es un evento inmutable con autor, fecha
   efectiva (día local) y zona horaria. El progreso de un periodo es la suma de los eventos vivos.
   Corregir es borrar y volver a anotar, lo que deja historial sin una tabla de revisiones.
3. **Propiedad.** Un hábito es **personal** (`workspace_id IS NULL`, solo su dueño) o **compartido**
   (`workspace_id` de un espacio, visible y usable por sus miembros). El «hogar» de la especificación
   es el `workspace` de NeoList; la autorización sigue siendo la de `workspace_members`.
4. **Objetivos.** `goal_scope` decide si el objetivo es individual (cada miembro lleva su progreso) o
   colectivo (se suman las aportaciones de todos, cada una con su autor).
5. **Nada de duplicar identidad.** NeoID sigue siendo el único proveedor; el backend decide permisos.

## Consecuencias

- Migración de datos: los hábitos creados como tareas se copian a `habits` y sus entradas a
  `habit_completions`. Las tablas antiguas se mantienen hasta que la app deje de usarlas y se
  eliminan en una migración posterior.
- El progreso y las estadísticas se calculan a partir de los eventos; no se guardan agregados.
- Cada miembro tiene su propio recordatorio por hábito (`habit_reminders` con `(habit_id, user_id)`),
  sincronizado entre sus dispositivos; cada dispositivo programa su alarma local.
- Un hábito puede ser `shared` (lo ve el espacio) o `private` (solo su dueño, aunque viva en un
  espacio compartido). Los registros y recordatorios de un hábito privado solo los ve su dueño.
- La racha deja de ser el indicador principal: mandan el porcentaje de cumplimiento y la evolución.
- Los hábitos personales no aparecen a otros miembros porque no pertenecen a ningún espacio.

## Fases

1. **F0** — esquema y modelo de dominio (esta decisión).
2. **F1** — backend: sync de `habit`, `habit_completion` y `habit_category`, permisos y agregados.
   Hecho: push/pull de las tres entidades con control por autor y `GET /v1/habits/progress`.
3. **F2** — datos en la app: Room, DTOs, repositorios y outbox. Hecho: Room v9, repositorio con
   outbox y pull de las tres entidades.
4. **F3** — UI: Hoy, Mis hábitos, detalle y estadísticas. Hecho: la pestaña Hábitos usa el modelo
   nuevo, con alta (objetivo individual o compartido, frecuencia, días y categoría), detalle con
   progreso por miembro, estadísticas del periodo y borrado de registros propios.
5. **F4** — recordatorios por hábito. Hecho: hora, días concretos o todos, alarma exacta con
   WorkManager y notificación. El ajuste vive en `habit_reminders` y se sincroniza **por miembro**:
   cada uno tiene su horario en todos sus dispositivos, y cada dispositivo programa su alarma local.
6. **Privacidad**: los hábitos llevan `visibility` (`shared` por defecto o `private`, visible solo
   para su dueño) además de poder vivir en el espacio personal.
7. **F5** — pruebas de la especificación y retirada del modelo antiguo. Hecho: migración 0017
   elimina `habit_entries` y las columnas de hábito de `tasks`, y la app deja de conocerlas.
