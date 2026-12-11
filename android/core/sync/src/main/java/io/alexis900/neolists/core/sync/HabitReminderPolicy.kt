package io.alexis900.neolists.core.sync

import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitSchedule
import io.alexis900.neolists.core.model.HabitStatus

/**
 * A reminder only nudges when the day still needs progress. The receiver passes
 * the amount already recorded today, so a habit done in the morning stays quiet
 * at night.
 */
object HabitReminderPolicy {
    fun shouldNotify(habit: Habit, amountToday: Int): Boolean =
        habit.status == HabitStatus.ACTIVE && !HabitSchedule.isDoneToday(habit, amountToday)
}
