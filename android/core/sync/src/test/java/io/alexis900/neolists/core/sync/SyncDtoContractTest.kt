package io.alexis900.neolists.core.sync

import com.google.common.truth.Truth.assertThat
import io.alexis900.neolists.core.network.SyncPullResponseDto
import io.alexis900.neolists.core.network.SyncPushResponseDto
import kotlinx.serialization.json.Json
import org.junit.Test

class SyncDtoContractTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Test
    fun `parses server sync push conflict_resolved payload`() {
        val raw = """
            {
              "results": [
                {
                  "operation_id": "0193b100-0000-7000-8000-000000000001",
                  "status": "conflict_resolved",
                  "entity_version": 3,
                  "server_seq": 42,
                  "conflict": {
                    "reason": "merged_stale_base_version",
                    "server_entity": {
                      "id": "0193b200-0000-7000-8000-000000000002",
                      "workspace_id": "0193a000-0000-7000-8000-000000000003",
                      "created_by_user_id": "0193u100-0000-7000-8000-000000000004",
                      "assigned_to_user_id": null,
                      "updated_by_user_id": "0193u200-0000-7000-8000-000000000005",
                      "title": "Pay bill",
                      "notes": "Due Friday",
                      "status": "open",
                      "priority": "high",
                      "position": 100.0,
                      "version": 3,
                      "server_seq": 42,
                      "created_at": "2026-12-06T00:00:00Z",
                      "updated_at": "2026-12-06T00:10:00Z",
                      "deleted_at": null
                    }
                  }
                }
              ],
              "latest_server_seq": 42
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPushResponseDto>(raw)
        assertThat(parsed.latestServerSeq).isEqualTo(42L)
        assertThat(parsed.results).hasSize(1)
        assertThat(parsed.results[0].status).isEqualTo("conflict_resolved")
        assertThat(parsed.results[0].conflict?.reason).isEqualTo("merged_stale_base_version")
    }

    @Test
    fun `parses server sync pull response with revoked workspace`() {
        val raw = """
            {
              "cursor": 10,
              "next_cursor": 42,
              "has_more": false,
              "full_resync_required": false,
              "revoked_workspace_ids": ["0193a000-0000-7000-8000-000000000099"],
              "changes": {
                "workspaces": [],
                "workspace_members": [],
                "tasks": [],
                "lists": [],
                "list_items": []
              }
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPullResponseDto>(raw)
        assertThat(parsed.nextCursor).isEqualTo(42L)
        assertThat(parsed.revokedWorkspaceIds).containsExactly("0193a000-0000-7000-8000-000000000099")
    }

    @Test
    fun `parses labels and task label ids`() {
        val raw = """
            {
              "cursor": 10,
              "next_cursor": 42,
              "has_more": false,
              "full_resync_required": false,
              "revoked_workspace_ids": [],
              "changes": {
                "workspaces": [],
                "workspace_members": [],
                "tasks": [
                  {
                    "id": "0193b200-0000-7000-8000-000000000002",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "created_by_user_id": "0193u100-0000-7000-8000-000000000004",
                    "updated_by_user_id": "0193u200-0000-7000-8000-000000000005",
                    "title": "Pay bill",
                    "notes": "",
                    "status": "open",
                    "priority": "none",
                    "position": 100.0,
                    "version": 1,
                    "server_seq": 40,
                    "created_at": "2026-12-06T00:00:00Z",
                    "updated_at": "2026-12-06T00:10:00Z",
                    "label_ids": ["0193c000-0000-7000-8000-000000000010"],
                    "parent_task_id": "0193d000-0000-7000-8000-000000000020",
                    "recurrence": "weekly"
                  }
                ],
                "lists": [],
                "list_items": [],
                "labels": [
                  {
                    "id": "0193c000-0000-7000-8000-000000000010",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "name": "Home",
                    "color_key": "blue",
                    "version": 1,
                    "server_seq": 41,
                    "created_at": "2026-12-06T00:00:00Z",
                    "updated_at": "2026-12-06T00:10:00Z",
                    "deleted_at": null
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPullResponseDto>(raw)
        assertThat(parsed.changes.labels).hasSize(1)
        assertThat(parsed.changes.labels[0].name).isEqualTo("Home")
        assertThat(parsed.changes.labels[0].colorKey).isEqualTo("blue")
        assertThat(parsed.changes.tasks[0].labelIds)
            .containsExactly("0193c000-0000-7000-8000-000000000010")
        assertThat(parsed.changes.tasks[0].parentTaskId)
            .isEqualTo("0193d000-0000-7000-8000-000000000020")
        assertThat(parsed.changes.tasks[0].recurrence).isEqualTo("weekly")
    }

    @Test
    fun `parses first-class habits, categories and completions`() {
        val raw = """
            {
              "cursor": 10,
              "next_cursor": 42,
              "has_more": false,
              "full_resync_required": false,
              "revoked_workspace_ids": [],
              "changes": {
                "workspaces": [],
                "workspace_members": [],
                "tasks": [],
                "lists": [],
                "list_items": [],
                "labels": [],
                "habits": [
                  {
                    "id": "0193e000-0000-7000-8000-000000000030",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "owner_user_id": "0193u100-0000-7000-8000-000000000004",
                    "category_id": "0193e100-0000-7000-8000-000000000031",
                    "name": "Caminar",
                    "description": "Al salir de casa",
                    "icon_key": "walk",
                    "color_key": "teal",
                    "kind": "build",
                    "unit": "km",
                    "target": 5,
                    "goal_scope": "collective",
                    "frequency": "weekly",
                    "days_of_week": [1, 3, 5],
                    "times_per_period": 3,
                    "interval_days": null,
                    "starts_on": "2026-12-01",
                    "ends_on": null,
                    "status": "active",
                    "visibility": "private",
                    "version": 2,
                    "server_seq": 40,
                    "created_at": "2026-12-01T00:00:00Z",
                    "updated_at": "2026-12-06T00:10:00Z",
                    "deleted_at": null
                  }
                ],
                "habit_categories": [
                  {
                    "id": "0193e100-0000-7000-8000-000000000031",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "owner_user_id": "0193u100-0000-7000-8000-000000000004",
                    "name": "Salud",
                    "color_key": "teal",
                    "created_at": "2026-12-01T00:00:00Z",
                    "updated_at": "2026-12-06T00:10:00Z",
                    "deleted_at": null,
                    "server_seq": 41
                  }
                ],
                "habit_completions": [
                  {
                    "id": "0193e200-0000-7000-8000-000000000032",
                    "habit_id": "0193e000-0000-7000-8000-000000000030",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "user_id": "0193u200-0000-7000-8000-000000000005",
                    "completed_on": "2026-12-06",
                    "timezone": "Europe/Madrid",
                    "amount": 3,
                    "note": null,
                    "created_at": "2026-12-06T07:00:00Z",
                    "updated_at": "2026-12-06T07:00:00Z",
                    "deleted_at": null,
                    "server_seq": 42
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPullResponseDto>(raw)
        assertThat(parsed.changes.habits).hasSize(1)
        val habit = parsed.changes.habits[0]
        assertThat(habit.name).isEqualTo("Caminar")
        assertThat(habit.goalScope).isEqualTo("collective")
        assertThat(habit.visibility).isEqualTo("private")
        assertThat(habit.daysOfWeek).containsExactly(1, 3, 5).inOrder()
        assertThat(habit.categoryId).isEqualTo("0193e100-0000-7000-8000-000000000031")
        assertThat(parsed.changes.habitCategories).hasSize(1)
        assertThat(parsed.changes.habitCategories[0].name).isEqualTo("Salud")
        assertThat(parsed.changes.habitCompletions).hasSize(1)
        val completion = parsed.changes.habitCompletions[0]
        assertThat(completion.habitId).isEqualTo(habit.id)
        assertThat(completion.userId).isEqualTo("0193u200-0000-7000-8000-000000000005")
        assertThat(completion.completedOn).isEqualTo("2026-12-06")
        assertThat(completion.amount).isEqualTo(3)
    }

    @Test
    fun `parses habit reminders`() {
        val raw = """
            {
              "cursor": 10,
              "next_cursor": 42,
              "has_more": false,
              "full_resync_required": false,
              "revoked_workspace_ids": [],
              "changes": {
                "workspaces": [],
                "workspace_members": [],
                "tasks": [],
                "lists": [],
                "list_items": [],
                "labels": [],
                "habits": [],
                "habit_categories": [],
                "habit_completions": [],
                "habit_reminders": [
                  {
                    "habit_id": "0193e000-0000-7000-8000-000000000030",
                    "user_id": "0193u100-0000-7000-8000-000000000004",
                    "hour": 21,
                    "minute": 30,
                    "days": [1, 3, 5],
                    "enabled": true,
                    "updated_at": "2026-12-06T00:10:00Z",
                    "deleted_at": null,
                    "server_seq": 43
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPullResponseDto>(raw)
        assertThat(parsed.changes.habitReminders).hasSize(1)
        val reminder = parsed.changes.habitReminders[0]
        assertThat(reminder.habitId).isEqualTo("0193e000-0000-7000-8000-000000000030")
        assertThat(reminder.userId).isEqualTo("0193u100-0000-7000-8000-000000000004")
        assertThat(reminder.hour).isEqualTo(21)
        assertThat(reminder.minute).isEqualTo(30)
        assertThat(reminder.days).containsExactly(1, 3, 5).inOrder()
        assertThat(reminder.enabled).isTrue()
    }

    @Test
    fun `parses task deadline reminder location and attachment`() {
        val raw = """
            {
              "cursor": 10,
              "next_cursor": 42,
              "has_more": false,
              "full_resync_required": false,
              "revoked_workspace_ids": [],
              "changes": {
                "workspaces": [],
                "workspace_members": [],
                "tasks": [
                  {
                    "id": "0193b200-0000-7000-8000-000000000002",
                    "workspace_id": "0193a000-0000-7000-8000-000000000003",
                    "created_by_user_id": "0193u100-0000-7000-8000-000000000004",
                    "updated_by_user_id": "0193u200-0000-7000-8000-000000000005",
                    "title": "Llamar al fontanero",
                    "notes": "",
                    "status": "open",
                    "priority": "high",
                    "due_at": "2026-12-20T09:00:00Z",
                    "deadline_at": "2026-12-22T18:00:00Z",
                    "reminder_at": "2026-12-20T08:30:00Z",
                    "location_name": "Casa",
                    "attachment_url": "https://example.test/parte.pdf",
                    "position": 100.0,
                    "version": 1,
                    "server_seq": 40,
                    "created_at": "2026-12-06T00:00:00Z",
                    "updated_at": "2026-12-06T00:10:00Z"
                  }
                ],
                "lists": [],
                "list_items": []
              }
            }
        """.trimIndent()

        val parsed = json.decodeFromString<SyncPullResponseDto>(raw)
        val task = parsed.changes.tasks.single()
        assertThat(task.dueAt).isEqualTo("2026-12-20T09:00:00Z")
        assertThat(task.deadlineAt).isEqualTo("2026-12-22T18:00:00Z")
        assertThat(task.reminderAt).isEqualTo("2026-12-20T08:30:00Z")
        assertThat(task.locationName).isEqualTo("Casa")
        assertThat(task.attachmentUrl).isEqualTo("https://example.test/parte.pdf")
    }
}
