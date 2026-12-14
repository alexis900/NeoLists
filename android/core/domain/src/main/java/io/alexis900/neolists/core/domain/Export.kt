package io.alexis900.neolists.core.domain

import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Everything the app knows locally, ready to be written out. */
data class ExportSnapshot(
    val generatedAtMillis: Long,
    val workspaces: List<Workspace>,
    val members: List<WorkspaceMember>,
    val tasks: List<Task>,
    val lists: List<TaskList>,
    val listItems: List<ListItem>,
    val labels: List<Label>,
    val habits: List<Habit> = emptyList(),
    val habitCategories: List<HabitCategory> = emptyList(),
    val habitCompletions: List<HabitCompletion> = emptyList()
)

enum class ExportFormat { JSON, MARKDOWN }

/** A rendered export, ready to be shared. */
data class ExportDocument(
    val fileName: String,
    val mimeType: String,
    val content: String
)

data class BackupRestore(
    val imported: Int,
    val skipped: Int,
    val missingWorkspaces: Int
)

interface ExportRepository {
    suspend fun export(format: ExportFormat): ExportDocument

    /** Merges a JSON backup into the local copy; existing rows are kept. */
    suspend fun restore(json: String): Result<BackupRestore>
}

/**
 * Renders a [ExportSnapshot] as JSON (for backups and tooling) or Markdown (for
 * reading and printing). Pure functions so they can be tested without Android.
 */
object ExportFormatter {
    const val SCHEMA_VERSION = 1

    private val timestamp: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun toJson(snapshot: ExportSnapshot): String {
        val root = linkedMapOf<String, Any?>(
            "schema" to SCHEMA_VERSION,
            "generated_at" to timestamp.format(Instant.ofEpochMilli(snapshot.generatedAtMillis)),
            "workspaces" to snapshot.workspaces.map { workspace ->
                linkedMapOf(
                    "id" to workspace.id,
                    "kind" to workspace.kind.name.lowercase(),
                    "name" to workspace.name,
                    "icon_key" to workspace.iconKey,
                    "owner_user_id" to workspace.ownerUserId,
                    "my_role" to workspace.myRole.name.lowercase(),
                    "updated_at" to timestamp.format(Instant.ofEpochMilli(workspace.updatedAtMillis))
                )
            },
            "members" to snapshot.members.map { member ->
                linkedMapOf(
                    "id" to member.id,
                    "workspace_id" to member.workspaceId,
                    "user_id" to member.userId,
                    "display_name" to member.displayName,
                    "role" to member.role.name.lowercase(),
                    "has_avatar" to member.hasAvatar
                )
            },
            "labels" to snapshot.labels.map { label ->
                linkedMapOf(
                    "id" to label.id,
                    "workspace_id" to label.workspaceId,
                    "name" to label.name,
                    "color_key" to label.colorKey
                )
            },
            "tasks" to snapshot.tasks.map { task ->
                linkedMapOf(
                    "id" to task.id,
                    "workspace_id" to task.workspaceId,
                    "parent_task_id" to task.parentTaskId,
                    "title" to task.title,
                    "notes" to task.notes,
                    "status" to task.status.name.lowercase(),
                    "priority" to task.priority.name.lowercase(),
                    "due_at" to task.dueAtMillis?.let { timestamp.format(Instant.ofEpochMilli(it)) },
                    "completed_at" to task.completedAtMillis?.let {
                        timestamp.format(Instant.ofEpochMilli(it))
                    },
                    "assigned_to_user_id" to task.assignedToUserId,
                    "label_ids" to task.labelIds,
                    "recurrence" to task.recurrence?.name?.lowercase(),
                    "updated_at" to timestamp.format(Instant.ofEpochMilli(task.updatedAtMillis))
                )
            },
            "lists" to snapshot.lists.map { list ->
                linkedMapOf(
                    "id" to list.id,
                    "workspace_id" to list.workspaceId,
                    "title" to list.title,
                    "kind" to list.kind.name.lowercase(),
                    "color_key" to list.colorKey,
                    "open_items" to list.openItemCount,
                    "total_items" to list.totalItemCount
                )
            },
            "habit_categories" to snapshot.habitCategories.map { category ->
                linkedMapOf(
                    "id" to category.id,
                    "workspace_id" to category.workspaceId,
                    "owner_user_id" to category.ownerUserId,
                    "name" to category.name,
                    "color_key" to category.colorKey
                )
            },
            "habits" to snapshot.habits.map { habit ->
                linkedMapOf(
                    "id" to habit.id,
                    "workspace_id" to habit.workspaceId,
                    "owner_user_id" to habit.ownerUserId,
                    "category_id" to habit.categoryId,
                    "name" to habit.name,
                    "description" to habit.description,
                    "icon_key" to habit.iconKey,
                    "color_key" to habit.colorKey,
                    "kind" to habit.kind.name.lowercase(),
                    "unit" to habit.unit,
                    "target" to habit.target,
                    "goal_scope" to habit.goalScope.name.lowercase(),
                    "frequency" to habit.frequency.name.lowercase(),
                    "days_of_week" to habit.daysOfWeek,
                    "times_per_period" to habit.timesPerPeriod,
                    "interval_days" to habit.intervalDays,
                    "starts_on" to habit.startsOn.toString(),
                    "ends_on" to habit.endsOn?.toString(),
                    "status" to habit.status.name.lowercase(),
                    "visibility" to habit.visibility.name.lowercase(),
                    "updated_at" to timestamp.format(Instant.ofEpochMilli(habit.updatedAtMillis))
                )
            },
            "habit_completions" to snapshot.habitCompletions.map { completion ->
                linkedMapOf(
                    "id" to completion.id,
                    "habit_id" to completion.habitId,
                    "workspace_id" to completion.workspaceId,
                    "user_id" to completion.userId,
                    "completed_on" to completion.completedOn.toString(),
                    "timezone" to completion.timezone,
                    "amount" to completion.amount,
                    "note" to completion.note,
                    "updated_at" to timestamp.format(
                        Instant.ofEpochMilli(completion.updatedAtMillis)
                    )
                )
            },
            "list_items" to snapshot.listItems.map { item ->
                linkedMapOf(
                    "id" to item.id,
                    "list_id" to item.listId,
                    "workspace_id" to item.workspaceId,
                    "label" to item.label,
                    "quantity" to item.quantityText,
                    "category" to item.category,
                    "checked" to item.isChecked,
                    "checked_at" to item.checkedAtMillis?.let {
                        timestamp.format(Instant.ofEpochMilli(it))
                    }
                )
            }
        )
        return writeJson(root)
    }

    fun toMarkdown(snapshot: ExportSnapshot): String {
        val out = StringBuilder()
        out.appendLine("# NeoList")
        out.appendLine()
        out.appendLine("Exportado: ${timestamp.format(Instant.ofEpochMilli(snapshot.generatedAtMillis))}")
        out.appendLine()
        out.appendLine(
            "${snapshot.workspaces.size} espacios · ${snapshot.tasks.size} tareas · " +
                "${snapshot.lists.size} listas · ${snapshot.listItems.size} ítems · " +
                "${snapshot.habits.size} hábitos · ${snapshot.habitCompletions.size} registros"
        )
        out.appendLine()

        val tasksByWorkspace = snapshot.tasks.groupBy { it.workspaceId }
        val habitsByWorkspace = snapshot.habits.groupBy { it.workspaceId }
        val categoriesById = snapshot.habitCategories.associateBy { it.id }
        val completionsByHabit = snapshot.habitCompletions.groupBy { it.habitId }
        val listsByWorkspace = snapshot.lists.groupBy { it.workspaceId }
        val labelsByWorkspace = snapshot.labels.groupBy { it.workspaceId }
        val membersByWorkspace = snapshot.members.groupBy { it.workspaceId }

        for (workspace in snapshot.workspaces) {
            val tasks = tasksByWorkspace[workspace.id].orEmpty()
            val lists = listsByWorkspace[workspace.id].orEmpty()
            val labels = labelsByWorkspace[workspace.id].orEmpty()
            val members = membersByWorkspace[workspace.id].orEmpty()

            out.appendLine("## ${workspace.name} (${workspace.kind.name.lowercase()})")
            out.appendLine()

            if (members.isNotEmpty()) {
                out.appendLine("Miembros: " + members.joinToString(", ") { it.displayName })
                out.appendLine()
            }
            if (labels.isNotEmpty()) {
                out.appendLine("Etiquetas: " + labels.joinToString(", ") { it.name })
                out.appendLine()
            }

            val open = tasks.filter { it.status != io.alexis900.neolists.core.model.TaskStatus.COMPLETED }
            val done = tasks.filter { it.status == io.alexis900.neolists.core.model.TaskStatus.COMPLETED }
            if (tasks.isNotEmpty()) {
                out.appendLine("### Tareas abiertas (${open.size})")
                out.appendLine()
                open.forEach { out.appendLine(taskLine(it)) }
                out.appendLine()
                if (done.isNotEmpty()) {
                    out.appendLine("### Completadas (${done.size})")
                    out.appendLine()
                    done.forEach { out.appendLine(taskLine(it)) }
                    out.appendLine()
                }
            }

            val habits = habitsByWorkspace[workspace.id].orEmpty()
            if (habits.isNotEmpty()) {
                out.appendLine("### Hábitos (${habits.size})")
                out.appendLine()
                habits.forEach { habit ->
                    val category = habit.categoryId
                        ?.let { categoriesById[it]?.name }
                        ?.let { " · $it" }
                        .orEmpty()
                    val goal = habit.target?.let {
                        " · objetivo $it " + (habit.unit ?: "")
                    }.orEmpty()
                    out.appendLine(
                        "- ${habit.name} (" +
                            "${habit.kind.name.lowercase()}, " +
                            "${habit.goalScope.name.lowercase()}, " +
                            "${habit.frequency.name.lowercase()}$category$goal, " +
                            "${habit.status.name.lowercase()})"
                    )
                    completionsByHabit[habit.id]
                        .orEmpty()
                        .sortedByDescending { it.completedOn }
                        .forEach { completion ->
                            val note = completion.note?.let { " · $it" }.orEmpty()
                            out.appendLine(
                                "  - ${completion.completedOn} · ${completion.amount}$note"
                            )
                        }
                }
                out.appendLine()
            }

            for (list in lists) {
                out.appendLine("### Lista: ${list.title} (${list.kind.name.lowercase()})")
                out.appendLine()
                snapshot.listItems
                    .filter { it.listId == list.id }
                    .forEach { item ->
                        val mark = if (item.isChecked) "x" else " "
                        val quantity = item.quantityText?.let { " · $it" }.orEmpty()
                        out.appendLine("- [$mark] ${item.label}$quantity")
                    }
                out.appendLine()
            }
        }
        return out.toString().trimEnd() + "\n"
    }

    private fun taskLine(task: Task): String {
        val due = task.dueAtMillis?.let {
            " · vence " + timestamp.format(Instant.ofEpochMilli(it)).substring(0, 10)
        }.orEmpty()
        val priority = if (task.priority.name == "NONE") "" else " · ${task.priority.name.lowercase()}"
        return "- ${task.title}$due$priority"
    }

    private fun writeJson(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Number, is Boolean -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (key, item) ->
            quote(key as String) + ":" + writeJson(item)
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { writeJson(it) }
        else -> quote(value.toString())
    }

    private fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (character in value) {
            when (character) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else ->
                    if (character < ' ') {
                        out.append("\\u%04x".format(character.code))
                    } else {
                        out.append(character)
                    }
            }
        }
        out.append('"')
        return out.toString()
    }
}
