package io.alexis900.neolists.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class HabitHeatCell(val date: LocalDate, val level: Int)

/**
 * Pure schedule maths for a habit. The server stores the rule; the device only
 * needs to know which days are due, how many there are in a window and, from
 * there, how much progress a period expects.
 */
object HabitSchedule {
    /** [Habit.target] is the amount expected in one period of the habit's frequency. */
    fun isDueOn(habit: Habit, date: LocalDate): Boolean {
        if (date.isBefore(habit.startsOn)) return false
        habit.endsOn?.let { if (date.isAfter(it)) return false }
        return when (habit.frequency) {
            HabitFrequency.DAILY -> true
            HabitFrequency.WEEKLY ->
                habit.daysOfWeek.isEmpty() || date.dayOfWeek.value in habit.daysOfWeek
            HabitFrequency.MONTHLY -> true
            HabitFrequency.CUSTOM ->
                habit.intervalDays?.let { interval ->
                    ChronoUnit.DAYS.between(habit.startsOn, date) % interval == 0L
                } ?: true
        }
    }

    fun dueDays(habit: Habit, from: LocalDate, to: LocalDate): Int {
        if (to.isBefore(from)) return 0
        var days = 0
        var cursor = from
        while (!cursor.isAfter(to)) {
            if (isDueOn(habit, cursor)) days++
            cursor = cursor.plusDays(1)
        }
        return days
    }

    /**
     * Amount that counts as done on a single day: the daily target, or a single
     * record for weekly and monthly habits, whose goal is per period.
     */
    fun dailyTarget(habit: Habit): Int =
        if (habit.frequency == HabitFrequency.DAILY) habit.target ?: 1 else 1

    fun isDoneToday(habit: Habit, amountToday: Int): Boolean =
        amountToday >= dailyTarget(habit)

    /** Amount the window expects, or null when the habit has no target. */
    fun periodGoal(habit: Habit, from: LocalDate, to: LocalDate): Int? {
        val target = habit.target ?: return null
        val periods = when (habit.frequency) {
            HabitFrequency.DAILY -> dueDays(habit, from, to)
            HabitFrequency.WEEKLY -> ((dueDays(habit, from, to) + 6) / 7).coerceAtLeast(1)
            HabitFrequency.MONTHLY -> monthsCovered(habit, from, to)
            HabitFrequency.CUSTOM -> occurrences(habit, from, to)
        }
        return (target * periods.coerceAtLeast(0)).takeIf { it > 0 }
    }

    /**
     * Consecutive due days with progress, counting back from [today]. A daily
     * habit needs its target; a weekly or monthly one counts any progress, since
     * the goal is per period. Today does not break the streak while unfinished.
     */
    fun streak(
        habit: Habit,
        progressByDay: Map<LocalDate, Int>,
        today: LocalDate
    ): Int {
        val target = if (habit.frequency == HabitFrequency.DAILY) habit.target ?: 1 else 1
        var days = 0
        var cursor = today
        while (days < 3660 && !cursor.isBefore(habit.startsOn)) {
            val amount = progressByDay[cursor] ?: 0
            when {
                !isDueOn(habit, cursor) -> Unit
                cursor == today && amount < target -> Unit
                amount >= target -> days++
                else -> return days
            }
            cursor = cursor.minusDays(1)
        }
        return days
    }

    /**
     * Progress grid of the last [weeks] calendar weeks, aligned so every row is
     * the same weekday (Monday first) and every column is a week. Levels: 0 no
     * record, 1 below half the daily target, 2 below it and 3 met.
     */
    fun heatmap(
        habit: Habit,
        progressByDay: Map<LocalDate, Int>,
        today: LocalDate,
        weeks: Int = 8
    ): List<HabitHeatCell> {
        val firstMonday = today.with(DayOfWeek.MONDAY).minusWeeks((weeks - 1).toLong())
        val target = dailyTarget(habit)
        return (0 until 7).flatMap { day ->
            (0 until weeks).map { week ->
                val date = firstMonday.plusWeeks(week.toLong()).plusDays(day.toLong())
                val amount = progressByDay[date] ?: 0
                val level = when {
                    date.isAfter(today) || amount <= 0 -> 0
                    habit.kind == HabitKind.QUIT -> 3
                    amount * 2 < target -> 1
                    amount < target -> 2
                    else -> 3
                }
                HabitHeatCell(date, level)
            }
        }
    }

    private fun monthsCovered(habit: Habit, from: LocalDate, to: LocalDate): Int {
        val start = maxOf(from, habit.startsOn)
        val end = habit.endsOn?.let { minOf(to, it) } ?: to
        if (end.isBefore(start)) return 0
        val months = (end.year - start.year) * 12 + end.monthValue - start.monthValue + 1
        return months * (habit.timesPerPeriod ?: 1)
    }

    private fun occurrences(habit: Habit, from: LocalDate, to: LocalDate): Int {
        val interval = habit.intervalDays ?: return dueDays(habit, from, to)
        val start = maxOf(from, habit.startsOn)
        val end = habit.endsOn?.let { minOf(to, it) } ?: to
        if (end.isBefore(start)) return 0
        val offset = (ChronoUnit.DAYS.between(habit.startsOn, start) + interval - 1) / interval
        return ((ChronoUnit.DAYS.between(habit.startsOn, end) / interval) - offset + 1)
            .coerceAtLeast(0)
            .toInt()
    }
}
