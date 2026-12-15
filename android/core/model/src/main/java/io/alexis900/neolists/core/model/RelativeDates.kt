package io.alexis900.neolists.core.model

import java.time.LocalDate

/** Days that can be said in words instead of a date. */
enum class RelativeDay {
    YESTERDAY,
    TODAY,
    TOMORROW
}

object RelativeDates {
    fun day(date: LocalDate, today: LocalDate): RelativeDay? = when (date) {
        today -> RelativeDay.TODAY
        today.plusDays(1) -> RelativeDay.TOMORROW
        today.minusDays(1) -> RelativeDay.YESTERDAY
        else -> null
    }
}
