package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class HabitReminderScheduleTest {
    private val zone = ZoneId.of("Europe/Madrid")

    private fun at(day: Int, hour: Int, minute: Int = 0): ZonedDateTime =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone)

    @Test
    fun `a later time today fires today`() {
        val next = HabitReminderSchedule.nextTrigger(21, 30, emptySet(), at(1, 8))

        assertEquals(at(1, 21, 30), next)
    }

    @Test
    fun `a time that already passed moves to tomorrow`() {
        val next = HabitReminderSchedule.nextTrigger(9, 0, emptySet(), at(1, 10))

        assertEquals(at(2, 9), next)
    }

    @Test
    fun `chosen weekdays skip the days in between`() {
        // 2026-12-01 is a Tuesday; asking only for Thursdays moves to the 3rd.
        val next = HabitReminderSchedule.nextTrigger(18, 0, setOf(4), at(2, 8))

        assertEquals(at(3, 18), next)
        assertEquals(4, next.dayOfWeek.value)
    }

    @Test
    fun `the same weekday later today still fires today`() {
        // 2026-12-02 is a Wednesday.
        val next = HabitReminderSchedule.nextTrigger(18, 0, setOf(3), at(2, 8))

        assertEquals(at(2, 18), next)
        assertEquals(3, next.dayOfWeek.value)
    }

    @Test
    fun `validation only accepts real hours, minutes and weekdays`() {
        assertTrue(HabitReminderSchedule.isValid(0, 0, emptySet()))
        assertTrue(HabitReminderSchedule.isValid(23, 59, setOf(1, 7)))
        assertFalse(HabitReminderSchedule.isValid(24, 0, emptySet()))
        assertFalse(HabitReminderSchedule.isValid(12, 60, emptySet()))
        assertFalse(HabitReminderSchedule.isValid(12, 0, setOf(0)))
        assertFalse(HabitReminderSchedule.isValid(12, 0, setOf(8)))
    }
}
