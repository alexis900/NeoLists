package io.alexis900.neolists.core.model

import java.time.ZonedDateTime

/**
 * A local reminder for one habit. It is not synced: each device keeps its own
 * alarms, and the habit itself travels through the normal outbox.
 */
data class HabitReminder(
    val habitId: String,
    val hour: Int,
    val minute: Int,
    /** ISO weekdays (1 = Monday); empty means every day. */
    val days: Set<Int>,
    val enabled: Boolean,
    val updatedAtMillis: Long
) {
    val everyDay: Boolean get() = days.isEmpty()
}

object HabitReminderSchedule {
    fun isValid(hour: Int, minute: Int, days: Set<Int>): Boolean =
        hour in 0..23 && minute in 0..59 && days.all { it in 1..7 }

    /**
     * First occurrence at [hour]:[minute] strictly after [from], on one of the
     * chosen weekdays (any weekday when [days] is empty).
     */
    fun nextTrigger(
        hour: Int,
        minute: Int,
        days: Set<Int>,
        from: ZonedDateTime
    ): ZonedDateTime {
        var date = from.toLocalDate()
        var candidate = date.atTime(hour, minute).atZone(from.zone)
        if (!candidate.isAfter(from)) {
            date = date.plusDays(1)
            candidate = date.atTime(hour, minute).atZone(from.zone)
        }
        if (days.isEmpty()) return candidate
        var guard = 0
        while (date.dayOfWeek.value !in days && guard < 14) {
            date = date.plusDays(1)
            guard++
        }
        return date.atTime(hour, minute).atZone(from.zone)
    }
}
