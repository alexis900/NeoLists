package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HabitScheduleTest {
    private fun habit(
        frequency: HabitFrequency = HabitFrequency.DAILY,
        target: Int? = 5,
        daysOfWeek: List<Int> = emptyList(),
        timesPerPeriod: Int? = null,
        intervalDays: Int? = null,
        startsOn: LocalDate = LocalDate.of(2026, 12, 1),
        endsOn: LocalDate? = null
    ) = Habit(
        id = "habit",
        workspaceId = "ws",
        ownerUserId = "user",
        categoryId = null,
        name = "Caminar",
        description = "",
        iconKey = "habit",
        colorKey = "emerald",
        kind = HabitKind.BUILD,
        unit = "km",
        target = target,
        goalScope = GoalScope.INDIVIDUAL,
        frequency = frequency,
        daysOfWeek = daysOfWeek,
        timesPerPeriod = timesPerPeriod,
        intervalDays = intervalDays,
        startsOn = startsOn,
        endsOn = endsOn,
        status = HabitStatus.ACTIVE,
        version = 1,
        serverSeq = 1,
        updatedAtMillis = 0,
        localSyncState = LocalSyncState.SYNCED
    )

    @Test
    fun `a daily habit is due every day inside its range`() {
        val habit = habit(endsOn = LocalDate.of(2026, 12, 5))

        assertTrue(HabitSchedule.isDueOn(habit, LocalDate.of(2026, 12, 3)))
        assertFalse(HabitSchedule.isDueOn(habit, LocalDate.of(2026, 11, 30)))
        assertFalse(HabitSchedule.isDueOn(habit, LocalDate.of(2026, 12, 6)))
        assertEquals(5, HabitSchedule.dueDays(habit, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5)))
    }

    @Test
    fun `a weekly habit only counts its chosen weekdays`() {
        // 2026-12-01 is a Tuesday.
        val habit = habit(frequency = HabitFrequency.WEEKLY, daysOfWeek = listOf(2, 4))
        val from = LocalDate.of(2026, 12, 1)
        val to = LocalDate.of(2026, 12, 7)

        assertTrue(HabitSchedule.isDueOn(habit, from))
        assertFalse(HabitSchedule.isDueOn(habit, LocalDate.of(2026, 12, 2)))
        assertEquals(2, HabitSchedule.dueDays(habit, from, to))
    }

    @Test
    fun `the period goal multiplies the target by the due days or periods`() {
        val daily = habit(target = 5)
        assertEquals(
            10,
            HabitSchedule.periodGoal(daily, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2))
        )

        val weekly = habit(frequency = HabitFrequency.WEEKLY, target = 3, daysOfWeek = listOf(2, 4))
        assertEquals(
            3,
            HabitSchedule.periodGoal(weekly, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7))
        )

        val custom = habit(
            frequency = HabitFrequency.CUSTOM,
            target = 2,
            intervalDays = 2
        )
        // Every other day from Dec 1st: 1, 3, 5…
        assertEquals(
            6,
            HabitSchedule.periodGoal(custom, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5))
        )

        assertNull(HabitSchedule.periodGoal(habit(target = null), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))
    }

    @Test
    fun `streak stops on the first due day without progress`() {
        val habit = habit(target = 1)
        val today = LocalDate.of(2026, 12, 5)
        val progress = mapOf(
            LocalDate.of(2026, 12, 5) to 1,
            LocalDate.of(2026, 12, 4) to 2,
            LocalDate.of(2026, 12, 3) to 0,
            LocalDate.of(2026, 12, 2) to 1
        )

        assertEquals(2, HabitSchedule.streak(habit, progress, today))
    }

    @Test
    fun `an unfinished today does not break the streak`() {
        val habit = habit(target = 5)
        val today = LocalDate.of(2026, 12, 5)
        val progress = mapOf(
            LocalDate.of(2026, 12, 5) to 2,
            LocalDate.of(2026, 12, 4) to 5,
            LocalDate.of(2026, 12, 3) to 5
        )

        assertEquals(2, HabitSchedule.streak(habit, progress, today))
    }

    @Test
    fun `a day is done when it reaches the daily target`() {
        val daily = habit(target = 5)
        assertFalse(HabitSchedule.isDoneToday(daily, 4))
        assertTrue(HabitSchedule.isDoneToday(daily, 5))
        assertEquals(5, HabitSchedule.dailyTarget(daily))

        val noTarget = habit(target = null)
        assertEquals(1, HabitSchedule.dailyTarget(noTarget))
        assertTrue(HabitSchedule.isDoneToday(noTarget, 1))

        val weekly = habit(frequency = HabitFrequency.WEEKLY, target = 3)
        assertEquals(1, HabitSchedule.dailyTarget(weekly))
        assertTrue(HabitSchedule.isDoneToday(weekly, 1))
    }
}
