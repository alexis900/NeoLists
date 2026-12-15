package io.alexis900.neolists.core.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Time window for local statistics. */
enum class StatsPeriod(val days: Long) {
    WEEK(7),
    MONTH(30),
    QUARTER(90)
}

data class WorkspaceCompletion(val workspaceId: String, val count: Int)

data class PriorityCompletion(val priority: TaskPriority, val count: Int)

data class DailyCompletion(val date: LocalDate, val count: Int)

data class TaskPeriodStats(
    val completed: Int = 0,
    val previousCompleted: Int = 0,
    val averageCompletionHours: Double? = null,
    val byWorkspace: List<WorkspaceCompletion> = emptyList(),
    val byPriority: List<PriorityCompletion> = emptyList(),
    val daily: List<DailyCompletion> = emptyList()
) {
    val delta: Int get() = completed - previousCompleted
}

data class HabitStatRow(
    val habitId: String,
    val name: String,
    val completedAmount: Int,
    val goal: Int?,
    val adherencePercent: Int?,
    val currentStreak: Int,
    val bestStreak: Int,
    val bestWeekday: DayOfWeek?
)

data class HabitPeriodStats(
    val adherencePercent: Int? = null,
    val previousAdherencePercent: Int? = null,
    val bestWeekday: DayOfWeek? = null,
    val habits: List<HabitStatRow> = emptyList()
) {
    val adherenceDelta: Int?
        get() = if (adherencePercent != null && previousAdherencePercent != null) {
            adherencePercent - previousAdherencePercent
        } else {
            null
        }
}

/** Pure local aggregations for the statistics screen. */
object Analytics {
    fun logicalDate(millis: Long, zone: ZoneId, dayStartHour: Int): LocalDate =
        DayBoundary.today(
            Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime(),
            dayStartHour
        )

    fun taskPeriodStats(
        tasks: List<Task>,
        period: StatsPeriod,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
        dayStartHour: Int = 0
    ): TaskPeriodStats {
        val from = today.minusDays(period.days - 1)
        val previousTo = from.minusDays(1)
        val previousFrom = previousTo.minusDays(period.days - 1)
        val completed = tasks.filter {
            it.deletedAtMillis == null &&
                it.status == TaskStatus.COMPLETED &&
                it.completedAtMillis != null
        }
        val current = completed.filter {
            val day = logicalDate(it.completedAtMillis!!, zone, dayStartHour)
            !day.isBefore(from) && !day.isAfter(today)
        }
        val previous = completed.filter {
            val day = logicalDate(it.completedAtMillis!!, zone, dayStartHour)
            !day.isBefore(previousFrom) && !day.isAfter(previousTo)
        }
        val durations = current.mapNotNull { task ->
            val completedAt = task.completedAtMillis ?: return@mapNotNull null
            if (task.createdAtMillis <= 0L || completedAt < task.createdAtMillis) {
                null
            } else {
                (completedAt - task.createdAtMillis) / 3_600_000.0
            }
        }
        val byWorkspace = current
            .groupingBy { it.workspaceId }
            .eachCount()
            .map { (workspaceId, count) -> WorkspaceCompletion(workspaceId, count) }
            .sortedWith(compareByDescending<WorkspaceCompletion> { it.count }.thenBy { it.workspaceId })
        val byPriority = TaskPriority.entries.reversed().map { priority ->
            PriorityCompletion(priority, current.count { it.priority == priority })
        }
        val daily = (0 until period.days.toInt()).map { offset ->
            val date = from.plusDays(offset.toLong())
            DailyCompletion(
                date = date,
                count = current.count {
                    logicalDate(it.completedAtMillis!!, zone, dayStartHour) == date
                }
            )
        }
        return TaskPeriodStats(
            completed = current.size,
            previousCompleted = previous.size,
            averageCompletionHours = durations.takeIf { it.isNotEmpty() }?.average(),
            byWorkspace = byWorkspace,
            byPriority = byPriority,
            daily = daily
        )
    }

    fun habitPeriodStats(
        habits: List<Habit>,
        completions: List<HabitCompletion>,
        userId: String?,
        period: StatsPeriod,
        today: LocalDate
    ): HabitPeriodStats {
        val from = today.minusDays(period.days - 1)
        val previousTo = from.minusDays(1)
        val previousFrom = previousTo.minusDays(period.days - 1)
        val habitIds = habits.map { it.id }.toSet()
        val mine = completions.filter { it.userId == userId && it.habitId in habitIds }

        fun aggregateAdherence(start: LocalDate, end: LocalDate): Int? {
            var totalGoal = 0
            var done = 0
            habits.forEach { habit ->
                val goal = HabitSchedule.periodGoal(habit, start, end) ?: return@forEach
                if (goal <= 0) return@forEach
                val amount = mine
                    .filter { it.habitId == habit.id && it.completedOn in start..end }
                    .sumOf { it.amount }
                totalGoal += goal
                done += amount.coerceAtMost(goal)
            }
            return if (totalGoal > 0) ((done * 100) / totalGoal).coerceIn(0, 100) else null
        }

        val currentAdherence = aggregateAdherence(from, today)
        val previousAdherence = aggregateAdherence(previousFrom, previousTo)
        val weekdayTotals = mutableMapOf<DayOfWeek, Int>()
        val rows = habits.map { habit ->
            val progressByDay = mine
                .filter { it.habitId == habit.id }
                .groupBy { it.completedOn }
                .mapValues { (_, entries) -> entries.sumOf { it.amount } }
            val amount = progressByDay
                .filterKeys { !it.isBefore(from) && !it.isAfter(today) }
                .values
                .sum()
            val goal = HabitSchedule.periodGoal(habit, from, today)
            val adherence = if (goal != null && goal > 0) {
                ((amount * 100) / goal).coerceIn(0, 100)
            } else {
                null
            }
            val bestWeekday = bestWeekday(habit, progressByDay, from, today)
            if (bestWeekday != null) {
                weekdayTotals.merge(bestWeekday, 1, Int::plus)
            }
            HabitStatRow(
                habitId = habit.id,
                name = habit.name,
                completedAmount = amount,
                goal = goal,
                adherencePercent = adherence,
                currentStreak = HabitSchedule.streak(habit, progressByDay, today),
                bestStreak = maxStreak(habit, progressByDay, today),
                bestWeekday = bestWeekday
            )
        }.sortedBy { it.name.lowercase() }
        val overallBestWeekday = DayOfWeek.entries
            .mapNotNull { day -> weekdayTotals[day]?.let { day to it } }
            .maxByOrNull { it.second }
            ?.first
        return HabitPeriodStats(
            adherencePercent = currentAdherence,
            previousAdherencePercent = previousAdherence,
            bestWeekday = overallBestWeekday,
            habits = rows
        )
    }

    /** Longest run of due days with enough progress, capped to the last two years. */
    fun maxStreak(
        habit: Habit,
        progressByDay: Map<LocalDate, Int>,
        today: LocalDate
    ): Int {
        val target = if (habit.frequency == HabitFrequency.DAILY) habit.target ?: 1 else 1
        var cursor = maxOf(habit.startsOn, today.minusDays(730))
        var run = 0
        var best = 0
        while (!cursor.isAfter(today)) {
            if (HabitSchedule.isDueOn(habit, cursor)) {
                val amount = progressByDay[cursor] ?: 0
                when {
                    cursor == today && amount < target -> Unit
                    amount >= target -> {
                        run++
                        if (run > best) best = run
                    }
                    else -> run = 0
                }
            }
            cursor = cursor.plusDays(1)
        }
        return best
    }

    fun bestWeekday(
        habit: Habit,
        progressByDay: Map<LocalDate, Int>,
        from: LocalDate,
        today: LocalDate
    ): DayOfWeek? {
        val target = if (habit.frequency == HabitFrequency.DAILY) habit.target ?: 1 else 1
        val counts = DayOfWeek.entries.associateWith { 0 }.toMutableMap()
        var cursor = maxOf(from, habit.startsOn)
        val end = habit.endsOn?.let { minOf(today, it) } ?: today
        while (!cursor.isAfter(end)) {
            if (HabitSchedule.isDueOn(habit, cursor) && (progressByDay[cursor] ?: 0) >= target) {
                counts[cursor.dayOfWeek] = (counts[cursor.dayOfWeek] ?: 0) + 1
            }
            cursor = cursor.plusDays(1)
        }
        var best: DayOfWeek? = null
        var bestCount = 0
        DayOfWeek.entries.forEach { day ->
            val count = counts[day] ?: 0
            if (count > bestCount) {
                bestCount = count
                best = day
            }
        }
        return best
    }
}
