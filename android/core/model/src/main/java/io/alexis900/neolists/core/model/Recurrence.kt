package io.alexis900.neolists.core.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Recurrence rules supported by the backend and the app. */
enum class TaskRecurrence(val wire: String) {
    DAILY("daily"),
    WEEKDAYS("weekdays"),
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    YEARLY("yearly");

    companion object {
        fun fromWire(value: String?): TaskRecurrence? =
            entries.firstOrNull { it.wire == value }
    }
}

object Recurrences {
    /**
     * Next occurrence strictly after [nowMillis], anchored on the current due date.
     * Overdue tasks advance until the candidate is in the future; future tasks advance
     * exactly one period so the scheduled occurrence is not skipped.
     */
    fun nextAfter(
        dueAtMillis: Long,
        recurrence: TaskRecurrence,
        nowMillis: Long,
        zone: ZoneId
    ): Long {
        val due = Instant.ofEpochMilli(dueAtMillis).atZone(zone)
        val time = due.toLocalTime()
        var date = due.toLocalDate()
        var guard = 0
        while (guard++ < 10_000) {
            date = when (recurrence) {
                TaskRecurrence.DAILY -> date.plusDays(1)
                TaskRecurrence.WEEKDAYS -> nextWeekday(date)
                TaskRecurrence.WEEKLY -> date.plusWeeks(1)
                TaskRecurrence.MONTHLY -> date.plusMonths(1)
                TaskRecurrence.YEARLY -> date.plusYears(1)
            }
            val candidate = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (candidate > nowMillis) return candidate
        }
        return date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }

    private fun nextWeekday(date: LocalDate): LocalDate {
        var next = date.plusDays(1)
        while (next.dayOfWeek == DayOfWeek.SATURDAY || next.dayOfWeek == DayOfWeek.SUNDAY) {
            next = next.plusDays(1)
        }
        return next
    }
}
