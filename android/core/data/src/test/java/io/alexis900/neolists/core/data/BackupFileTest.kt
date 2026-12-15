package io.alexis900.neolists.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupFileTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `parses an exported backup and keeps its snake case fields`() {
        val raw = """
            {
              "schema": 1,
              "generated_at": "2026-12-14T10:00:00Z",
              "workspaces": [{"id": "ws-1", "kind": "shared", "name": "Home"}],
              "labels": [{"id": "l-1", "workspace_id": "ws-1", "name": "Urgente", "color_key": "rose"}],
              "tasks": [{
                "id": "t-1", "workspace_id": "ws-1", "title": "Comprar pan", "notes": "",
                "status": "open", "priority": "high", "due_at": "2026-12-15T09:00:00Z",
                "label_ids": ["l-1"], "parent_task_id": null
              }],
              "lists": [{"id": "list-1", "workspace_id": "ws-1", "title": "Compra", "kind": "shopping", "color_key": "emerald"}],
              "list_items": [{"id": "i-1", "list_id": "list-1", "workspace_id": "ws-1", "label": "Pan", "quantity": "1", "checked": false}],
              "habit_categories": [{"id": "c-1", "workspace_id": "ws-1", "name": "Salud", "color_key": "teal"}],
              "habits": [{
                "id": "h-1", "workspace_id": "ws-1", "category_id": "c-1", "name": "Caminar",
                "unit": "km", "target": 5, "goal_scope": "collective", "frequency": "weekly",
                "days_of_week": [1, 3, 5], "visibility": "private", "status": "active"
              }],
              "habit_completions": [{
                "id": "hc-1", "habit_id": "h-1", "workspace_id": "ws-1",
                "completed_on": "2026-12-14", "amount": 3, "note": "Paseo"
              }]
            }
        """.trimIndent()

        val backup = json.decodeFromString<BackupFile>(raw)

        assertThat(backup.schema).isEqualTo(1)
        assertThat(backup.labels.single().colorKey).isEqualTo("rose")
        assertThat(backup.tasks.single().labelIds).containsExactly("l-1")
        assertThat(backup.tasks.single().dueAt).isEqualTo("2026-12-15T09:00:00Z")
        assertThat(backup.listItems.single().listId).isEqualTo("list-1")
        assertThat(backup.habitCategories.single().name).isEqualTo("Salud")
        val habit = backup.habits.single()
        assertThat(habit.daysOfWeek).containsExactly(1, 3, 5).inOrder()
        assertThat(habit.visibility).isEqualTo("private")
        assertThat(habit.categoryId).isEqualTo("c-1")
        assertThat(backup.habitCompletions.single().completedOn).isEqualTo("2026-12-14")
    }

    @Test
    fun `backup validation rejects negative versions and malformed entries`() {
        val valid = json.decodeFromString<BackupFile>("{}")
        validateBackup(valid)

        assertThrows(IllegalArgumentException::class.java) {
            validateBackup(json.decodeFromString<BackupFile>("""{"schema": 0}"""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateBackup(
                json.decodeFromString<BackupFile>(
                    """
                    {"tasks": [{"id": "t-1", "workspace_id": "ws-1", "title": "x"}]}
                    """.trimIndent()
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateBackup(
                json.decodeFromString<BackupFile>(
                    """
                    {"labels": [{"id": "l-1", "workspace_id": "ws-1", "name": "   "}]}
                    """.trimIndent()
                )
            )
        }
    }

    @Test
    fun `a minimal backup fills the defaults`() {
        val backup = json.decodeFromString<BackupFile>("{}")

        assertThat(backup.schema).isEqualTo(1)
        assertThat(backup.tasks).isEmpty()
        assertThat(backup.habits).isEmpty()
    }
}
