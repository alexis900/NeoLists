package io.alexis900.neolists.core.database

import com.google.common.truth.Truth.assertThat
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.HabitVisibility
import io.alexis900.neolists.core.model.LocalSyncState
import org.junit.Test

class HabitMappingTest {
    @Test
    fun `round-trips the habit columns into the domain model`() {
        val entity = HabitEntity(
            id = "habit-1",
            workspaceId = "ws-1",
            ownerUserId = "user-1",
            categoryId = "cat-1",
            name = "Caminar",
            description = "Al salir de casa",
            iconKey = "walk",
            colorKey = "teal",
            kind = "build",
            unit = "km",
            target = 5,
            goalScope = "collective",
            frequency = "weekly",
            daysOfWeek = encodeDaysOfWeek(listOf(5, 1, 3, 3)),
            timesPerPeriod = 3,
            intervalDays = null,
            startsOn = "2026-12-01",
            endsOn = "2026-12-31",
            status = "paused",
            visibility = "private",
            version = 4,
            serverSeq = 40,
            updatedAtMillis = 1_800_000_000_000,
            deletedAtMillis = null,
            localSyncState = LocalSyncState.SYNCED.name
        )

        val habit = entity.toDomain()

        assertThat(habit.kind).isEqualTo(HabitKind.BUILD)
        assertThat(habit.goalScope).isEqualTo(GoalScope.COLLECTIVE)
        assertThat(habit.frequency).isEqualTo(HabitFrequency.WEEKLY)
        assertThat(habit.status).isEqualTo(HabitStatus.PAUSED)
        assertThat(habit.visibility).isEqualTo(HabitVisibility.PRIVATE)
        assertThat(habit.daysOfWeek).containsExactly(1, 3, 5).inOrder()
        assertThat(habit.startsOn.toString()).isEqualTo("2026-12-01")
        assertThat(habit.endsOn.toString()).isEqualTo("2026-12-31")
        assertThat(habit.target).isEqualTo(5)
    }

    @Test
    fun `a quit habit keeps its kind and an individual scope is the default`() {
        val habit = HabitEntity(
            id = "habit-2",
            workspaceId = null,
            ownerUserId = "user-1",
            categoryId = null,
            name = "Sin azúcar",
            description = "",
            iconKey = "habit",
            colorKey = "emerald",
            kind = "quit",
            unit = null,
            target = null,
            goalScope = "individual",
            frequency = "daily",
            daysOfWeek = "",
            timesPerPeriod = null,
            intervalDays = null,
            startsOn = "2026-12-05",
            endsOn = null,
            status = "active",
            version = 1,
            serverSeq = 0,
            updatedAtMillis = 0,
            deletedAtMillis = null,
            localSyncState = LocalSyncState.PENDING_CREATE.name
        ).toDomain()

        assertThat(habit.kind).isEqualTo(HabitKind.QUIT)
        assertThat(habit.goalScope).isEqualTo(GoalScope.INDIVIDUAL)
        assertThat(habit.daysOfWeek).isEmpty()
        assertThat(habit.endsOn).isNull()
        assertThat(habit.localSyncState).isEqualTo(LocalSyncState.PENDING_CREATE)
    }

    @Test
    fun `completions keep their author, date and amount`() {
        val completion = HabitCompletionEntity(
            id = "completion-1",
            habitId = "habit-1",
            workspaceId = "ws-1",
            userId = "user-2",
            completedOn = "2026-12-06",
            timezone = "Europe/Madrid",
            amount = 3,
            note = "Paseo corto",
            createdAtMillis = 1_800_000_000_000,
            updatedAtMillis = 1_800_000_000_000,
            deletedAtMillis = null,
            serverSeq = 42,
            localSyncState = LocalSyncState.SYNCED.name
        ).toDomain()

        assertThat(completion.userId).isEqualTo("user-2")
        assertThat(completion.completedOn.toString()).isEqualTo("2026-12-06")
        assertThat(completion.amount).isEqualTo(3)
        assertThat(completion.note).isEqualTo("Paseo corto")
    }

    @Test
    fun `a reminder keeps its time, weekdays and switch`() {
        val reminder = HabitReminderEntity(
            habitId = "habit-1",
            userId = "user-1",
            hour = 21,
            minute = 30,
            days = encodeDaysOfWeek(listOf(1, 3, 5)),
            enabled = true,
            updatedAtMillis = 1_800_000_000_000,
            serverSeq = 43,
            deletedAtMillis = null,
            localSyncState = LocalSyncState.SYNCED.name
        ).toDomain()

        assertThat(reminder.hour).isEqualTo(21)
        assertThat(reminder.minute).isEqualTo(30)
        assertThat(reminder.days).containsExactly(1, 3, 5)
        assertThat(reminder.enabled).isTrue()
        assertThat(reminder.everyDay).isFalse()

        val everyDay = HabitReminderEntity(
            habitId = "habit-1",
            userId = "user-1",
            hour = 8,
            minute = 0,
            days = "",
            enabled = false,
            updatedAtMillis = 0,
            serverSeq = 0,
            deletedAtMillis = null,
            localSyncState = LocalSyncState.PENDING_UPDATE.name
        ).toDomain()
        assertThat(everyDay.everyDay).isTrue()
        assertThat(everyDay.enabled).isFalse()
    }
}
