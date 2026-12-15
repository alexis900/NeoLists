package io.alexis900.neolists.core.model

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The logical day can start later than midnight, so a night owl still sees
 * yesterday's tasks and habits until their chosen hour.
 */
object DayBoundary {
    fun today(now: LocalDateTime, dayStartHour: Int): LocalDate {
        val hour = dayStartHour.coerceIn(0, 23)
        return if (now.hour < hour) now.toLocalDate().minusDays(1) else now.toLocalDate()
    }
}
