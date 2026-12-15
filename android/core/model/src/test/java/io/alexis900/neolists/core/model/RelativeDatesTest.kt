package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class RelativeDatesTest {
    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun `yesterday today and tomorrow have names`() {
        assertEquals(RelativeDay.YESTERDAY, RelativeDates.day(today.minusDays(1), today))
        assertEquals(RelativeDay.TODAY, RelativeDates.day(today, today))
        assertEquals(RelativeDay.TOMORROW, RelativeDates.day(today.plusDays(1), today))
    }

    @Test
    fun `other days stay dates`() {
        assertNull(RelativeDates.day(today.minusDays(2), today))
        assertNull(RelativeDates.day(today.plusDays(2), today))
    }
}
