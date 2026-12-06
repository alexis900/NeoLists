package io.alexis900.neolists.core.model

import java.time.Instant
import java.time.ZoneId

/** Relative state of a task due date, resolved in the device's local time zone. */
enum class DueDateStatus {
    OVERDUE,
    TODAY,
    TOMORROW,
    LATER
}

object DueDates {
    /** Compares the due date (calendar day) with the current day. */
    fun status(
        dueAtMillis: Long,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): DueDateStatus {
        val dueDate = Instant.ofEpochMilli(dueAtMillis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return when {
            dueDate.isBefore(today) -> DueDateStatus.OVERDUE
            dueDate == today -> DueDateStatus.TODAY
            dueDate == today.plusDays(1) -> DueDateStatus.TOMORROW
            else -> DueDateStatus.LATER
        }
    }
}
