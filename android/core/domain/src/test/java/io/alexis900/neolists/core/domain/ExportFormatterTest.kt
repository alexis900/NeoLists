package io.alexis900.neolists.core.domain

import com.google.common.truth.Truth.assertThat
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
import io.alexis900.neolists.core.model.WorkspaceRole
import org.junit.Test

class ExportFormatterTest {
    private val workspace = Workspace(
        id = "ws-1",
        kind = WorkspaceKind.SHARED,
        name = "Home",
        iconKey = "home",
        ownerUserId = "user-1",
        myRole = WorkspaceRole.OWNER,
        version = 3,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private val task = Task(
        id = "task-1",
        workspaceId = "ws-1",
        createdByUserId = "user-1",
        assignedToUserId = null,
        updatedByUserId = "user-1",
        title = "Comprar \"leche\"\n",
        notes = "sin lactosa",
        status = TaskStatus.OPEN,
        priority = TaskPriority.HIGH,
        dueAtMillis = 1_700_000_000_000,
        completedAtMillis = null,
        position = 1.0,
        version = 2,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.PENDING_UPDATE,
        labelIds = listOf("label-1")
    )

    private val list = TaskList(
        id = "list-1",
        workspaceId = "ws-1",
        createdByUserId = "user-1",
        updatedByUserId = "user-1",
        title = "Compra",
        kind = ListKind.SHOPPING,
        colorKey = "emerald",
        version = 1,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED,
        openItemCount = 1,
        totalItemCount = 2
    )

    private val item = ListItem(
        id = "item-1",
        listId = "list-1",
        workspaceId = "ws-1",
        createdByUserId = "user-1",
        updatedByUserId = "user-1",
        label = "Leche",
        quantityText = "2 L",
        category = "Lácteos",
        isChecked = false,
        checkedAtMillis = null,
        checkedByUserId = null,
        position = 1.0,
        version = 1,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private val label = Label(
        id = "label-1",
        workspaceId = "ws-1",
        name = "Urgente",
        colorKey = "rose",
        version = 1,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private val habitCategory = HabitCategory(
        id = "cat-1",
        workspaceId = "ws-1",
        ownerUserId = "user-1",
        name = "Salud",
        colorKey = "teal",
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private val habit = Habit(
        id = "habit-1",
        workspaceId = "ws-1",
        ownerUserId = "user-1",
        categoryId = "cat-1",
        name = "Caminar",
        description = "",
        iconKey = "habit",
        colorKey = "teal",
        kind = HabitKind.BUILD,
        unit = "km",
        target = 5,
        goalScope = GoalScope.COLLECTIVE,
        frequency = HabitFrequency.DAILY,
        daysOfWeek = emptyList(),
        timesPerPeriod = null,
        intervalDays = null,
        startsOn = java.time.LocalDate.of(2026, 12, 1),
        endsOn = null,
        status = HabitStatus.ACTIVE,
        version = 2,
        serverSeq = 40,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private val completion = HabitCompletion(
        id = "completion-1",
        habitId = "habit-1",
        workspaceId = "ws-1",
        userId = "user-1",
        completedOn = java.time.LocalDate.of(2026, 12, 6),
        timezone = "Europe/Madrid",
        amount = 3,
        note = "Paseo",
        createdAtMillis = 1_700_000_000_000,
        updatedAtMillis = 1_700_000_000_000,
        localSyncState = LocalSyncState.SYNCED
    )

    private fun snapshot() = ExportSnapshot(
        generatedAtMillis = 1_700_000_000_000,
        workspaces = listOf(workspace),
        members = emptyList(),
        tasks = listOf(task),
        lists = listOf(list),
        listItems = listOf(item),
        labels = listOf(label),
        habits = listOf(habit),
        habitCategories = listOf(habitCategory),
        habitCompletions = listOf(completion)
    )

    @Test
    fun jsonEscapesQuotesAndNewlines() {
        val json = ExportFormatter.toJson(snapshot())

        assertThat(json).contains("\"schema\":1")
        assertThat(json).contains("\"title\":\"Comprar \\\"leche\\\"\\n\"")
        assertThat(json).doesNotContain("Comprar \"leche\"\n")
    }

    @Test
    fun jsonCarriesEverySection() {
        val json = ExportFormatter.toJson(snapshot())

        listOf(
            "workspaces", "members", "tasks", "lists", "list_items", "labels",
            "habits", "habit_categories", "habit_completions"
        ).forEach {
            assertThat(json).contains("\"$it\":[")
        }
        assertThat(json).contains("\"priority\":\"high\"")
        assertThat(json).contains("\"workspace_id\":\"ws-1\"")
        assertThat(json).contains("\"quantity\":\"2 L\"")
        assertThat(json).contains("\"goal_scope\":\"collective\"")
        assertThat(json).contains("\"completed_on\":\"2026-12-06\"")
        assertThat(json).contains("\"name\":\"Salud\"")
    }

    @Test
    fun markdownGroupsTasksAndListsByWorkspace() {
        val markdown = ExportFormatter.toMarkdown(snapshot())

        assertThat(markdown).contains("# NeoList")
        assertThat(markdown).contains("## Home (shared)")
        assertThat(markdown).contains("Tareas abiertas (1)")
        assertThat(markdown).contains("- Comprar \"leche\"")
        assertThat(markdown).contains("### Lista: Compra (shopping)")
        assertThat(markdown).contains("- [ ] Leche · 2 L")
        assertThat(markdown).contains("Etiquetas: Urgente")
        assertThat(markdown).contains("### Hábitos (1)")
        assertThat(markdown).contains("- Caminar (build, collective, daily · Salud · objetivo 5 km, active)")
        assertThat(markdown).contains("  - 2026-12-06 · 3 · Paseo")
    }

    @Test
    fun emptySnapshotStillRenders() {
        val empty = snapshot().copy(
            workspaces = emptyList(),
            tasks = emptyList(),
            lists = emptyList(),
            listItems = emptyList(),
            labels = emptyList()
        )

        assertThat(ExportFormatter.toJson(empty)).contains("\"tasks\":[]")
        assertThat(ExportFormatter.toMarkdown(empty)).contains("# NeoList")
    }
}
