package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class DayBoundaryTest {
    private val at = { hour: Int -> LocalDateTime.of(2026, 12, 16, hour, 30) }

    @Test
    fun `midnight is the default boundary`() {
        assertEquals(
            java.time.LocalDate.of(2026, 12, 16),
            DayBoundary.today(at(0), dayStartHour = 0)
        )
    }

    @Test
    fun `before the chosen hour it is still yesterday`() {
        assertEquals(
            java.time.LocalDate.of(2026, 12, 15),
            DayBoundary.today(at(3), dayStartHour = 4)
        )
        assertEquals(
            java.time.LocalDate.of(2026, 12, 16),
            DayBoundary.today(at(4), dayStartHour = 4)
        )
    }

    @Test
    fun `the boundary is clamped to a valid hour`() {
        assertEquals(
            java.time.LocalDate.of(2026, 12, 16),
            DayBoundary.today(at(23), dayStartHour = 99)
        )
    }
}
