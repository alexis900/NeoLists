package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DueDatesTest {
    private val zone = ZoneId.of("Europe/Madrid")

    private fun millis(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `a past calendar day is overdue`() {
        assertEquals(
            DueDateStatus.OVERDUE,
            DueDates.status(millis(2026, 12, 5), millis(2026, 12, 6), zone)
        )
    }

    @Test
    fun `the same calendar day is today even if the hour already passed`() {
        assertEquals(
            DueDateStatus.TODAY,
            DueDates.status(millis(2026, 12, 6, 9), millis(2026, 12, 6, 18), zone)
        )
    }

    @Test
    fun `the next calendar day is tomorrow`() {
        assertEquals(
            DueDateStatus.TOMORROW,
            DueDates.status(millis(2026, 12, 7, 9), millis(2026, 12, 6, 23), zone)
        )
    }

    @Test
    fun `later dates stay in later`() {
        assertEquals(
            DueDateStatus.LATER,
            DueDates.status(millis(2026, 12, 20, 9), millis(2026, 12, 6), zone)
        )
    }

    @Test
    fun `month boundary rolls over correctly`() {
        assertEquals(
            DueDateStatus.TOMORROW,
            DueDates.status(millis(2027, 1, 1, 9), millis(2026, 12, 31, 20), zone)
        )
    }
}
