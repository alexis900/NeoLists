package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NaturalDatesTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = LocalDateTime.of(2026, 12, 16, 10, 0)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun `tomorrow with time sets the due instant and no recurrence`() {
        val parsed = NaturalDates.parse("mañana 18:00", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 17, 18), parsed.dueAtMillis)
        assertNull(parsed.recurrence)
    }

    @Test
    fun `weekday and recurring weekday set date and recurrence`() {
        val monday = NaturalDates.parse("el lunes", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 21, 9), monday.dueAtMillis)
        assertNull(monday.recurrence)

        val friday = NaturalDates.parse("cada viernes a las 9:30", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 18, 9, 30), friday.dueAtMillis)
        assertEquals(TaskRecurrence.WEEKLY, friday.recurrence)

        val daily = NaturalDates.parse("todos los días 8h", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 16, 8), daily.dueAtMillis)
        assertEquals(TaskRecurrence.DAILY, daily.recurrence)
    }

    @Test
    fun `numeric dates and bare times are accepted`() {
        val date = NaturalDates.parse("25/12/2026 10:15", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 25, 10, 15), date.dueAtMillis)
        val timeOnly = NaturalDates.parse("18:00", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 16, 18), timeOnly.dueAtMillis)
        val iso = NaturalDates.parse("2026-12-20", now, zone, 0, 7)!!
        assertEquals(millis(2026, 12, 20, 7), iso.dueAtMillis)
    }

    @Test
    fun `day after tomorrow at 15 and small keyword typos are accepted`() {
        val parsed = NaturalDates.parse("pasado mañana a las 15", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 18, 15), parsed.dueAtMillis)
        assertNull(parsed.recurrence)
        val typo = NaturalDates.parse("pasado malañana a las 15", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 18, 15), typo.dueAtMillis)
    }

    @Test
    fun `relative durations with number words and afternoon hours are accepted`() {
        val threeDays = NaturalDates.parse("dentro de tres días a las 15", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 19, 15), threeDays.dueAtMillis)
        val afternoon = NaturalDates.parse("en dos días a las tres de la tarde", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 18, 15), afternoon.dueAtMillis)
        val week = NaturalDates.parse("dentro de una semana", now, zone, 0, 9)!!
        assertEquals(millis(2026, 12, 23, 9), week.dueAtMillis)
    }

    @Test
    fun `logical day start moves today and tomorrow`() {
        val lateNight = LocalDateTime.of(2026, 12, 16, 1, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val parsed = NaturalDates.parse("hoy 09:00", lateNight, zone, 3, 9)!!
        assertEquals(millis(2026, 12, 15, 9), parsed.dueAtMillis)
    }

    @Test
    fun `unknown text returns null`() {
        assertNull(NaturalDates.parse("", now, zone, 0, 9))
        assertNull(NaturalDates.parse("cualquier cosa", now, zone, 0, 9))
        assertNull(NaturalDates.parse("31/02/2026", now, zone, 0, 9))
        assertNull(NaturalDates.parse("mañana 25:99", now, zone, 0, 9))
    }

    @Test
    fun `timezone changes the stored instant`() {
        val sameText = NaturalDates.parse("mañana 18:00", now, zone, 0, 9)!!
        val utc = NaturalDates.parse("mañana 18:00", now, ZoneId.of("UTC"), 0, 9)!!
        assertTrue(sameText.dueAtMillis != utc.dueAtMillis)
    }
}
