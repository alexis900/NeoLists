package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RecurrencesTest {
    private val zone = ZoneId.of("UTC")

    private fun millis(dateTime: String): Long =
        LocalDateTime.parse(dateTime).atZone(zone).toInstant().toEpochMilli()

    private fun dateTime(millis: Long): LocalDateTime =
        java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime()

    @Test
    fun `daily recurrence advances overdue tasks to the next future day`() {
        val next = Recurrences.nextAfter(
            dueAtMillis = millis("2026-01-01T09:00:00"),
            recurrence = TaskRecurrence.DAILY,
            nowMillis = millis("2026-01-03T10:00:00"),
            zone = zone
        )
        assertEquals(LocalDateTime.parse("2026-01-04T09:00:00"), dateTime(next))
    }

    @Test
    fun `daily recurrence advances a future task by one day`() {
        val next = Recurrences.nextAfter(
            dueAtMillis = millis("2026-01-10T09:00:00"),
            recurrence = TaskRecurrence.DAILY,
            nowMillis = millis("2026-01-01T10:00:00"),
            zone = zone
        )
        assertEquals(LocalDateTime.parse("2026-01-11T09:00:00"), dateTime(next))
    }

    @Test
    fun `weekday recurrence skips the weekend`() {
        val next = Recurrences.nextAfter(
            dueAtMillis = millis("2026-01-02T09:00:00"),
            recurrence = TaskRecurrence.WEEKDAYS,
            nowMillis = millis("2026-01-02T10:00:00"),
            zone = zone
        )
        assertEquals(LocalDateTime.parse("2026-01-05T09:00:00"), dateTime(next))
    }

    @Test
    fun `monthly recurrence clamps the day to the end of the month`() {
        val next = Recurrences.nextAfter(
            dueAtMillis = millis("2026-01-31T09:00:00"),
            recurrence = TaskRecurrence.MONTHLY,
            nowMillis = millis("2026-01-01T10:00:00"),
            zone = zone
        )
        assertEquals(LocalDateTime.parse("2026-02-28T09:00:00"), dateTime(next))
    }

    @Test
    fun `yearly recurrence clamps leap day`() {
        val next = Recurrences.nextAfter(
            dueAtMillis = millis("2024-02-29T09:00:00"),
            recurrence = TaskRecurrence.YEARLY,
            nowMillis = millis("2024-01-01T10:00:00"),
            zone = zone
        )
        assertEquals(LocalDateTime.parse("2025-02-28T09:00:00"), dateTime(next))
    }
}
