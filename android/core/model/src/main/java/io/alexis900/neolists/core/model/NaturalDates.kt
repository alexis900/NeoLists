package io.alexis900.neolists.core.model

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

data class NaturalDateResult(
    val dueAtMillis: Long,
    val recurrence: TaskRecurrence?
)

/**
 * Small Spanish natural-language parser for task dates. Pure so it can be
 * unit tested with fixed clocks and zones.
 */
object NaturalDates {
    private val weekdayNumbers = mapOf(
        "lunes" to 1,
        "martes" to 2,
        "miercoles" to 3,
        "jueves" to 4,
        "viernes" to 5,
        "sabado" to 6,
        "domingo" to 7
    )

    private val connectors = setOf(
        "a", "al", "el", "la", "las", "los", "de", "del", "para", "por", "en",
        "este", "esta", "proximo", "proxima", "proximos", "proximas"
    )

    private val fuzzyWords = listOf(
        "manana", "pasado", "lunes", "martes", "miercoles", "jueves", "viernes",
        "sabado", "domingo", "semana", "diariamente", "semanalmente", "mensualmente",
        "anualmente", "laborables", "mediodia", "medianoche"
    )

    private fun editDistance(a: String, b: String): Int {
        val previous = IntArray(b.length + 1) { it }
        val current = IntArray(b.length + 1)
        a.forEachIndexed { i, ca ->
            current[0] = i + 1
            b.forEachIndexed { j, cb ->
                val cost = if (ca == cb) 0 else 1
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + cost
                )
            }
            previous.indices.forEach { k -> previous[k] = current[k] }
        }
        return previous[b.length]
    }

    /** Fixes small typos in date keywords without touching numbers or connectors. */
    private fun canonicalize(text: String): String = text.split(' ').map { token ->
        if (token in fuzzyWords || token.length < 4) {
            token
        } else {
            val best = fuzzyWords.minByOrNull { editDistance(token, it) }
            val maxDistance = if (token.length >= 7) 2 else 1
            if (best != null && editDistance(token, best) <= maxDistance) best else token
        }
    }.joinToString(" ")

    private val numberWords = mapOf(
        "cero" to 0, "un" to 1, "uno" to 1, "una" to 1, "dos" to 2, "tres" to 3,
        "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8,
        "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13,
        "catorce" to 14, "quince" to 15, "dieciseis" to 16, "diecisiete" to 17,
        "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20,
        "veintiuno" to 21, "veintidos" to 22, "veintitres" to 23, "veinticuatro" to 24,
        "veinticinco" to 25, "veintiseis" to 26, "veintisiete" to 27,
        "veintiocho" to 28, "veintinueve" to 29, "treinta" to 30
    )

    private fun expandNumberWords(text: String): String =
        text.split(' ').joinToString(" ") { token -> numberWords[token]?.toString() ?: token }

    private fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(
            input.lowercase(Locale.ROOT).trim(),
            Normalizer.Form.NFD
        )
        return decomposed
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parse(
        input: String,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        dayStartHour: Int = 0,
        defaultHour: Int = 9
    ): NaturalDateResult? {
        var text = expandNumberWords(canonicalize(normalize(input)))
        if (text.isEmpty()) return null

        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val today = DayBoundary.today(now.toLocalDateTime(), dayStartHour)
        val baseHour = defaultHour.coerceIn(0, 23)

        var recurrence: TaskRecurrence? = null
        var recurrenceDate: LocalDate? = null
        var date: LocalDate? = null
        var time: LocalTime? = null
        var dayPeriod: String? = null
        var invalid = false

        fun consume(pattern: Regex, onMatch: (MatchResult) -> Unit = {}) {
            if (invalid) return
            val match = pattern.find(text) ?: return
            text = text.removeRange(match.range).replace(Regex("\\s+"), " ").trim()
            onMatch(match)
        }

        fun weekdayDate(dayName: String, forceNextWeek: Boolean): LocalDate {
            val target = weekdayNumbers[dayName] ?: return today
            var days = (target - today.dayOfWeek.value + 7) % 7
            if (days == 0 && forceNextWeek) days = 7
            return today.plusDays(days.toLong())
        }

        // Remove morning/afternoon/evening qualifiers before matching dates and times.
        consume(Regex("\\b(?:de|por)\\s+la\\s+(tarde|noche|manana)\\b")) { match ->
            dayPeriod = match.groupValues[1]
        }

        // Recurrence rules first so they can also provide the first date.
        consume(Regex("\\b(todos los dias|cada dia|diariamente)\\b")) {
            recurrence = TaskRecurrence.DAILY
        }
        if (recurrence == null) {
            consume(Regex("\\b(entre semana|laborables?|dias laborables|cada dia laborable)\\b")) {
                recurrence = TaskRecurrence.WEEKDAYS
            }
        }
        if (recurrence == null) {
            consume(
                Regex("\\b(cada|todos los)\\s+(lunes|martes|miercoles|jueves|viernes|sabado|domingo)\\b")
            ) { match ->
                recurrence = TaskRecurrence.WEEKLY
                recurrenceDate = weekdayDate(match.groupValues[2], forceNextWeek = false)
            }
        }
        if (recurrence == null) {
            consume(Regex("\\b(cada semana|semanalmente)\\b")) {
                recurrence = TaskRecurrence.WEEKLY
            }
        }
        if (recurrence == null) {
            consume(Regex("\\b(cada mes|mensualmente|todos los meses)\\b")) {
                recurrence = TaskRecurrence.MONTHLY
            }
        }
        if (recurrence == null) {
            consume(Regex("\\b(cada ano|anualmente|todos los anos)\\b")) {
                recurrence = TaskRecurrence.YEARLY
            }
        }

        // Dates.
        consume(Regex("\\bpasado manana\\b")) { date = today.plusDays(2) }
        if (date == null) consume(Regex("\\bmanana\\b")) { date = today.plusDays(1) }
        if (date == null) consume(Regex("\\bhoy\\b")) { date = today }
        if (date == null) {
            consume(Regex("\\b(?:dentro de|en)\\s+(\\d{1,3})\\s+dias?\\b")) { match ->
                date = today.plusDays(match.groupValues[1].toLong())
            }
        }
        if (date == null) {
            consume(Regex("\\b(?:dentro de|en)\\s+(\\d{1,3})\\s+semanas?\\b")) { match ->
                date = today.plusWeeks(match.groupValues[1].toLong())
            }
        }
        if (date == null) {
            consume(Regex("\\b(?:dentro de|en)\\s+(\\d{1,3})\\s+meses?\\b")) { match ->
                date = today.plusMonths(match.groupValues[1].toLong())
            }
        }
        if (date == null) {
            consume(Regex("\\b(?:dentro de|en)\\s+(\\d{1,3})\\s+anos?\\b")) { match ->
                date = today.plusYears(match.groupValues[1].toLong())
            }
        }
        if (date == null) {
            consume(
                Regex(
                    "\\b(?:el|este|esta|proximo|proxima)?\\s*(lunes|martes|miercoles|jueves|viernes|sabado|domingo)\\b"
                )
            ) { match ->
                val prefix = match.value.substringBefore(match.groupValues[1]).trim()
                val forceNext = prefix == "proximo" || prefix == "proxima"
                date = weekdayDate(match.groupValues[1], forceNext)
            }
        }
        if (date == null) {
            consume(Regex("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b")) { match ->
                val parsed = runCatching {
                    LocalDate.of(
                        match.groupValues[1].toInt(),
                        match.groupValues[2].toInt(),
                        match.groupValues[3].toInt()
                    )
                }.getOrNull()
                if (parsed == null) invalid = true else date = parsed
            }
        }
        if (date == null) {
            consume(Regex("\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?\\b")) { match ->
                val day = match.groupValues[1].toInt()
                val month = match.groupValues[2].toInt()
                val rawYear = match.groupValues[3]
                val year = when {
                    rawYear.isEmpty() -> today.year
                    rawYear.length == 2 -> 2000 + rawYear.toInt()
                    else -> rawYear.toInt()
                }
                var parsed = runCatching { LocalDate.of(year, month, day) }.getOrNull()
                if (parsed == null) {
                    invalid = true
                } else {
                    if (rawYear.isEmpty() && parsed.isBefore(today)) parsed = parsed.plusYears(1)
                    date = parsed
                }
            }
        }
        if (date == null) date = recurrenceDate

        // Time.
        consume(Regex("\\b(?:a\\s+las?\\s+)?(\\d{1,2}):(\\d{2})\\b")) { match ->
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            if (hour !in 0..23 || minute !in 0..59) {
                invalid = true
            } else {
                time = LocalTime.of(hour, minute)
            }
        }
        if (time == null) {
            consume(Regex("\\b(?:a\\s+las?\\s+)?(\\d{1,2})\\s*h(?:\\s*(\\d{2}))?\\b")) { match ->
                val hour = match.groupValues[1].toInt()
                val minute = match.groupValues[2].ifEmpty { "0" }.toInt()
                if (hour !in 0..23 || minute !in 0..59) {
                    invalid = true
                } else {
                    time = LocalTime.of(hour, minute)
                }
            }
        }
        if (time == null) {
            consume(Regex("\\ba\\s+las?\\s+(\\d{1,2})\\b")) { match ->
                val hour = match.groupValues[1].toInt()
                if (hour !in 0..23) invalid = true else time = LocalTime.of(hour, 0)
            }
        }
        if (time == null) {
            consume(Regex("\\bmediodia\\b")) { time = LocalTime.NOON }
        }
        if (time == null) {
            consume(Regex("\\bmedianoche\\b")) { time = LocalTime.MIDNIGHT }
        }

        if (invalid) return null
        val parsedTime = time
        if (parsedTime != null && dayPeriod != null) {
            var hour = parsedTime.hour
            when (dayPeriod) {
                "tarde", "noche" -> {
                    if (hour in 1..11) hour += 12
                    if (hour == 12 && dayPeriod == "noche") hour = 0
                }
                "manana" -> if (hour == 12) hour = 0
            }
            time = LocalTime.of(hour, parsedTime.minute)
        }
        val leftover = text.split(' ')
            .filter { it.isNotBlank() && it !in connectors }
        if (leftover.isNotEmpty()) return null
        if (date == null && time == null && recurrence == null) return null
        val targetDate = date ?: today
        val targetTime = time ?: LocalTime.of(baseHour, 0)
        return NaturalDateResult(
            dueAtMillis = targetDate.atTime(targetTime)
                .atZone(zone)
                .toInstant()
                .toEpochMilli(),
            recurrence = recurrence
        )
    }
}
