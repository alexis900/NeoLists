package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class AnalyticsTest {
    private val zone = ZoneId.of("Europe/Madrid")

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private fun task(
        id: String,
        workspaceId: String = "ws1",
        priority: TaskPriority = TaskPriority.NONE,
        status: TaskStatus = TaskStatus.COMPLETED,
        createdAt: Long,
        completedAt: Long? = null,
        deletedAt: Long? = null
    ) = Task(
        id = id,
        workspaceId = workspaceId,
        createdByUserId = "u1",
        assignedToUserId = null,
        updatedByUserId = "u1",
        title = id,
        notes = "",
        status = status,
        priority = priority,
        dueAtMillis = null,
        completedAtMillis = completedAt,
        position = 0.0,
        version = 1,
        updatedAtMillis = completedAt ?: createdAt,
        localSyncState = LocalSyncState.SYNCED,
        deletedAtMillis = deletedAt,
        createdAtMillis = createdAt
    )

    private fun habit() = Habit(
        id = "h1",
        workspaceId = "ws1",
        ownerUserId = "u1",
        categoryId = null,
        name = "Leer",
        description = "",
        iconKey = "habit",
        colorKey = "emerald",
        kind = HabitKind.BUILD,
        unit = null,
        target = 1,
        goalScope = GoalScope.INDIVIDUAL,
        frequency = HabitFrequency.DAILY,
        daysOfWeek = emptyList(),
        timesPerPeriod = null,
        intervalDays = null,
        startsOn = LocalDate.of(2026, 12, 1),
        endsOn = null,
        status = HabitStatus.ACTIVE,
        version = 1,
        serverSeq = 1,
        updatedAtMillis = 0,
        localSyncState = LocalSyncState.SYNCED
    )

    private fun completion(day: Int, userId: String = "u1", amount: Int = 1) = HabitCompletion(
        id = "c-$day-$userId",
        habitId = "h1",
        workspaceId = "ws1",
        userId = userId,
        completedOn = LocalDate.of(2026, 12, day),
        timezone = "Europe/Madrid",
        amount = amount,
        note = null,
        createdAtMillis = 0,
        updatedAtMillis = 0,
        localSyncState = LocalSyncState.SYNCED
    )

    @Test
    fun `task stats respect period timezone and logical day start`() {
        val tasks = listOf(
            task(
                "t1",
                workspaceId = "ws1",
                priority = TaskPriority.HIGH,
                createdAt = millis(2026, 12, 10, 10),
                completedAt = millis(2026, 12, 11, 10)
            ),
            task(
                "t2",
                workspaceId = "ws2",
                priority = TaskPriority.LOW,
                createdAt = millis(2026, 12, 12, 10),
                completedAt = millis(2026, 12, 12, 12)
            ),
            task(
                "t3",
                workspaceId = "ws1",
                priority = TaskPriority.MEDIUM,
                createdAt = millis(2026, 12, 9, 20),
                completedAt = millis(2026, 12, 9, 23)
            ),
            task(
                "t4",
                workspaceId = "ws1",
                priority = TaskPriority.NONE,
                createdAt = millis(2026, 12, 10, 0),
                completedAt = millis(2026, 12, 10, 1, 30)
            )
        )
        val today = LocalDate.of(2026, 12, 16)
        val shifted = Analytics.taskPeriodStats(tasks, StatsPeriod.WEEK, today, zone, 3)
        assertEquals(2, shifted.completed)
        assertEquals(2, shifted.previousCompleted)
        assertEquals(0, shifted.delta)
        assertEquals(13.0, shifted.averageCompletionHours!!, 0.001)
        assertEquals(
            listOf(WorkspaceCompletion("ws1", 1), WorkspaceCompletion("ws2", 1)),
            shifted.byWorkspace
        )
        assertEquals(1, shifted.byPriority.first { it.priority == TaskPriority.HIGH }.count)
        assertEquals(1, shifted.byPriority.first { it.priority == TaskPriority.LOW }.count)
        assertEquals(7, shifted.daily.size)
        assertEquals(1, shifted.daily.first { it.date == LocalDate.of(2026, 12, 11) }.count)
        assertEquals(1, shifted.daily.first { it.date == LocalDate.of(2026, 12, 12) }.count)

        val midnight = Analytics.taskPeriodStats(tasks, StatsPeriod.WEEK, today, zone, 0)
        assertEquals(3, midnight.completed)
        assertEquals(1, midnight.previousCompleted)
        assertEquals(2, midnight.delta)
        assertEquals(1, midnight.daily.first { it.date == LocalDate.of(2026, 12, 10) }.count)
    }

    @Test
    fun `habit analytics compute adherence streaks and best weekday`() {
        val completions = listOf(
            completion(4),
            completion(5),
            completion(6),
            completion(7),
            completion(10),
            completion(11),
            completion(12),
            completion(14),
            completion(15),
            completion(16, userId = "u2")
        )
        val stats = Analytics.habitPeriodStats(
            habits = listOf(habit()),
            completions = completions,
            userId = "u1",
            period = StatsPeriod.WEEK,
            today = LocalDate.of(2026, 12, 16)
        )
        assertEquals(71, stats.adherencePercent)
        assertEquals(57, stats.previousAdherencePercent)
        assertEquals(14, stats.adherenceDelta)
        assertEquals(DayOfWeek.MONDAY, stats.bestWeekday)
        val row = stats.habits.single()
        assertEquals(5, row.completedAmount)
        assertEquals(7, row.goal)
        assertEquals(71, row.adherencePercent)
        assertEquals(2, row.currentStreak)
        assertEquals(4, row.bestStreak)
        assertEquals(DayOfWeek.MONDAY, row.bestWeekday)
    }
}
