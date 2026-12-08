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
}
