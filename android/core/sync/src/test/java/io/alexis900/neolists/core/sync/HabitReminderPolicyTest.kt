package io.alexis900.neolists.core.sync

import com.google.common.truth.Truth.assertThat
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.LocalSyncState
import org.junit.Test
import java.time.LocalDate

class HabitReminderPolicyTest {
    private fun habit(
        target: Int? = 5,
        status: HabitStatus = HabitStatus.ACTIVE,
        frequency: HabitFrequency = HabitFrequency.DAILY
    ) = Habit(
        id = "habit-1",
        workspaceId = "ws-1",
        ownerUserId = "user-1",
        categoryId = null,
        name = "Caminar",
        description = "",
        iconKey = "habit",
        colorKey = "emerald",
        kind = HabitKind.BUILD,
        unit = "km",
        target = target,
        goalScope = GoalScope.INDIVIDUAL,
        frequency = frequency,
        daysOfWeek = emptyList(),
        timesPerPeriod = null,
        intervalDays = null,
        startsOn = LocalDate.of(2026, 12, 1),
        endsOn = null,
        status = status,
        version = 1,
        serverSeq = 1,
        updatedAtMillis = 0,
        localSyncState = LocalSyncState.SYNCED
    )

    @Test
    fun `a pending habit still notifies`() {
        assertThat(HabitReminderPolicy.shouldNotify(habit(), amountToday = 0)).isTrue()
        assertThat(HabitReminderPolicy.shouldNotify(habit(), amountToday = 4)).isTrue()
    }

    @Test
    fun `a habit already done today stays silent`() {
        assertThat(HabitReminderPolicy.shouldNotify(habit(), amountToday = 5)).isFalse()
    }

    @Test
    fun `a paused or archived habit stays silent`() {
        assertThat(HabitReminderPolicy.shouldNotify(habit(status = HabitStatus.PAUSED), 0)).isFalse()
        assertThat(HabitReminderPolicy.shouldNotify(habit(status = HabitStatus.ARCHIVED), 0)).isFalse()
    }

    @Test
    fun `weekly habits are done with a single record for the day`() {
        val weekly = habit(target = 3, frequency = HabitFrequency.WEEKLY)
        assertThat(HabitReminderPolicy.shouldNotify(weekly, amountToday = 1)).isFalse()
    }
}
