package io.alexis900.neolists.feature.habits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.HabitTrackerRepository
import io.alexis900.neolists.core.domain.SettingsRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitDraft
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitReminder
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.DayBoundary
import io.alexis900.neolists.core.model.HabitSchedule
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

/** Which window the cards are showing. */
enum class HabitPeriod(val days: Long) {
    DAY(1),
    WEEK(7),
    MONTH(30)
}

/** Today's check-in list or every habit with its period numbers. */
enum class HabitScreenMode {
    TODAY,
    ALL
}

data class HabitStats(
    val compliance: Int?,
    val previousCompliance: Int?,
    val deltaPoints: Int?,
    val heat: List<io.alexis900.neolists.core.model.HabitHeatCell>
)

/** Progress of one member in the window. */
data class MemberProgress(
    val userId: String,
    val displayName: String,
    val amount: Int,
    val days: Int
)

data class HabitRow(
    val habit: Habit,
    val categoryName: String?,
    val myToday: Int,
    val myTotal: Int,
    val allTotal: Int,
    val goal: Int?,
    val streak: Int,
    val relapses: Int,
    val dueToday: Boolean,
    val doneToday: Boolean
)

data class HabitDetailState(
    val habit: Habit,
    val categoryName: String?,
    val goal: Int?,
    val myTotal: Int,
    val allTotal: Int,
    val streak: Int,
    val relapses: Int,
    val members: List<MemberProgress>,
    val records: List<HabitCompletion>,
    val memberNames: Map<String, String>,
    val canManage: Boolean,
    val reminder: HabitReminder?,
    val stats: HabitStats,
    val today: LocalDate
)

data class HabitsUiState(
    val habits: List<HabitRow> = emptyList(),
    val categories: List<HabitCategory> = emptyList(),
    val workspaces: List<Workspace> = emptyList(),
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val period: HabitPeriod = HabitPeriod.DAY,
    val mode: HabitScreenMode = HabitScreenMode.TODAY,
    val todayDone: Int = 0,
    val todayTotal: Int = 0,
    val myUserId: String? = null,
    val selected: HabitDetailState? = null,
    val showArchived: Boolean = false,
    val today: LocalDate = LocalDate.now(),
    val loading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HabitsViewModel @Inject constructor(
    private val habitRepository: HabitTrackerRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val syncRepository: SyncRepository,
    private val settingsRepository: SettingsRepository,
    authRepository: AuthRepository
) : ViewModel() {
    private val period = MutableStateFlow(HabitPeriod.DAY)
    private val showArchived = MutableStateFlow(false)
    private val mode = MutableStateFlow(HabitScreenMode.TODAY)
    private val dayStartHour = MutableStateFlow(0)
    private val viewSettings = combine(
        period,
        showArchived,
        mode,
        dayStartHour
    ) { period, archived, mode, dayStart -> ViewSettings(period, archived, mode, dayStart) }

    init {
        viewModelScope.launch {
            settingsRepository.dayStartHourFlow.collect { hour -> dayStartHour.value = hour }
        }
    }
    private val selectedHabitId = MutableStateFlow<String?>(null)
    /** The selection plus the reminder of the open habit, if any. */
    private val selection = selectedHabitId.flatMapLatest { id ->
        if (id == null) {
            flowOf(null to null)
        } else {
            habitRepository.observeReminder(id).map { reminder -> id to reminder }
        }
    }
    /** Physical day used only to size the pull window. */
    private val historyEnd: LocalDate = LocalDate.now()

    /** Enough history for the streak without loading everything ever recorded. */
    private val historyStart = historyEnd.minusDays(365)

    private fun logicalToday(): LocalDate =
        DayBoundary.today(LocalDateTime.now(), dayStartHour.value)

    val uiState: StateFlow<HabitsUiState> = combine(
        combine(
            habitRepository.observeAllHabits(),
            habitRepository.observeAllCategories(),
            habitRepository.observeCompletionsBetween(historyStart, historyEnd)
        ) { habits, categories, completions -> Triple(habits, categories, completions) },
        combine(
            workspaceRepository.observeWorkspaces(),
            workspaceRepository.observeAllMembers(),
            syncRepository.syncSummaryFlow
        ) { workspaces, members, sync -> Triple(workspaces, members, sync) },
        viewSettings,
        selection,
        authRepository.sessionFlow
    ) { habitsData, spaceData, settings, selected, session ->
        val (selectedPeriod, archivedVisible, selectedMode) = settings
        val today = DayBoundary.today(LocalDateTime.now(), settings.dayStartHour)
        val (habits, categories, completions) = habitsData
        val (workspaces, members, syncSummary) = spaceData
        val myId = session?.userId
        val (selectedId, selectedReminder) = selected
        val rows = habits
            .map { habit ->
                rowOf(habit, categories, completions, myId, selectedPeriod, today)
            }
            .sortedWith(compareBy({ it.categoryName ?: "" }, { it.habit.name.lowercase() }))
        HabitsUiState(
            habits = rows,
            categories = categories,
            workspaces = workspaces,
            syncSummary = syncSummary,
            period = selectedPeriod,
            mode = selectedMode,
            today = today,
            todayDone = rows.count { it.dueToday && it.doneToday },
            todayTotal = rows.count { it.dueToday },
            showArchived = archivedVisible,
            myUserId = myId,
            selected = selectedId?.let { id ->
                rows.firstOrNull { it.habit.id == id }?.let { row ->
                    detailOf(
                        row,
                        completions,
                        members,
                        workspaces,
                        myId,
                        selectedReminder,
                        selectedPeriod,
                        today
                    )
                }
            },
            loading = false
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HabitsUiState())

    fun selectPeriod(value: HabitPeriod) {
        period.value = value
    }

    fun toggleArchived() {
        showArchived.value = !showArchived.value
    }

    fun selectMode(value: HabitScreenMode) {
        mode.value = value
    }

    /** Records what is missing today, so one tap completes the day. */
    fun checkIn(row: HabitRow) {
        val amount = when {
            row.habit.kind == HabitKind.QUIT -> 1
            row.habit.frequency == io.alexis900.neolists.core.model.HabitFrequency.DAILY ->
                (HabitSchedule.dailyTarget(row.habit) - row.myToday).coerceAtLeast(1)
            else -> 1
        }
        record(row.habit, amount, logicalToday())
    }

    fun openHabit(habitId: String) {
        selectedHabitId.value = habitId
    }

    fun closeHabit() {
        selectedHabitId.value = null
    }

    fun create(draft: HabitDraft, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            habitRepository.createHabit(draft).onSuccess { onDone() }
        }
    }

    fun updateHabit(habitId: String, draft: HabitDraft, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            habitRepository.updateHabit(habitId, draft).onSuccess { onDone() }
        }
    }

    fun setStatus(habit: Habit, status: HabitStatus, onDone: () -> Unit = {}) {
        updateHabit(habit.id, habit.toDraft().copy(status = status), onDone)
    }

    fun updateCompletion(completionId: String, amount: Int, note: String?) {
        viewModelScope.launch {
            habitRepository.updateCompletion(completionId, amount, note)
        }
    }

    fun renameCategory(categoryId: String, name: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            habitRepository.updateCategory(categoryId, name).onSuccess { onDone() }
        }
    }

    /** Deletes a category and clears it from the habits this device can manage. */
    fun deleteCategory(categoryId: String) {
        viewModelScope.launch {
            val used = uiState.value.habits
                .map { it.habit }
                .filter { it.categoryId == categoryId }
            used.forEach { habit ->
                habitRepository.updateHabit(habit.id, habit.toDraft().copy(categoryId = null))
            }
            habitRepository.deleteCategory(categoryId)
        }
    }

    fun createCategory(workspaceId: String, name: String, onCreated: (String) -> Unit = {}) {
        viewModelScope.launch {
            habitRepository.createCategory(workspaceId, name).onSuccess(onCreated)
        }
    }

    fun record(habit: Habit, amount: Int, completedOn: LocalDate, note: String? = null) {
        viewModelScope.launch {
            habitRepository.recordCompletion(habit.id, amount, completedOn, note)
        }
    }

    fun saveReminder(habitId: String, hour: Int, minute: Int, days: Set<Int>, enabled: Boolean) {
        viewModelScope.launch {
            habitRepository.setReminder(habitId, hour, minute, days, enabled)
        }
    }

    fun deleteCompletion(completionId: String) {
        viewModelScope.launch { habitRepository.deleteCompletion(completionId) }
    }

    fun deleteHabit(habitId: String) {
        viewModelScope.launch {
            habitRepository.deleteHabit(habitId)
            selectedHabitId.value = null
        }
    }

    fun syncNow() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }

    private fun rowOf(
        habit: Habit,
        categories: List<HabitCategory>,
        completions: List<HabitCompletion>,
        myId: String?,
        period: HabitPeriod,
        today: LocalDate
    ): HabitRow {
        val from = today.minusDays(period.days - 1)
        val mine = completions.filter { it.habitId == habit.id && it.userId == myId }
        val all = completions.filter { it.habitId == habit.id }
        val mineInWindow = mine.filter { it.completedOn in from..today }
        val allInWindow = all.filter { it.completedOn in from..today }
        val goal = HabitSchedule.periodGoal(habit, from, today)
        val myToday = mine.filter { it.completedOn == today }.sumOf { it.amount }
        return HabitRow(
            habit = habit,
            categoryName = categories.firstOrNull { it.id == habit.categoryId }?.name,
            myToday = myToday,
            myTotal = mineInWindow.sumOf { it.amount },
            allTotal = allInWindow.sumOf { it.amount },
            goal = goal,
            streak = HabitSchedule.streak(
                habit,
                mine.groupBy { it.completedOn }.mapValues { (_, day) -> day.sumOf { it.amount } },
                today
            ),
            relapses = if (habit.kind == HabitKind.QUIT) mineInWindow.size else 0,
            dueToday = HabitSchedule.isDueOn(habit, today),
            doneToday = HabitSchedule.isDoneToday(habit, myToday)
        )
    }

    private fun statsOf(
        habit: Habit,
        completions: List<HabitCompletion>,
        myId: String?,
        period: HabitPeriod,
        today: LocalDate
    ): HabitStats {
        val mine = completions.filter { it.habitId == habit.id && it.userId == myId }
        val from = today.minusDays(period.days - 1)
        val previousTo = from.minusDays(1)
        val previousFrom = previousTo.minusDays(period.days - 1)
        val current = mine.filter { it.completedOn in from..today }.sumOf { it.amount }
        val previous = mine.filter { it.completedOn in previousFrom..previousTo }.sumOf { it.amount }
        val currentGoal = HabitSchedule.periodGoal(habit, from, today)
        val previousGoal = HabitSchedule.periodGoal(habit, previousFrom, previousTo)
        val compliance = percent(current, currentGoal)
        val previousCompliance = percent(previous, previousGoal)
        val byDay = mine.groupBy { it.completedOn }.mapValues { (_, day) -> day.sumOf { it.amount } }
        val heat = HabitSchedule.heatmap(habit, byDay, today)
        return HabitStats(
            compliance = compliance,
            previousCompliance = previousCompliance,
            deltaPoints = if (compliance != null && previousCompliance != null) {
                compliance - previousCompliance
            } else {
                null
            },
            heat = heat
        )
    }

    private fun percent(amount: Int, goal: Int?): Int? {
        if (goal == null || goal <= 0) return null
        return ((amount * 100) / goal).coerceAtMost(100)
    }

    private fun detailOf(
        row: HabitRow,
        completions: List<HabitCompletion>,
        members: List<WorkspaceMember>,
        workspaces: List<Workspace>,
        myId: String?,
        reminder: HabitReminder?,
        period: HabitPeriod,
        today: LocalDate
    ): HabitDetailState {
        val habit = row.habit
        val workspaceMembers = members.filter { it.workspaceId == habit.workspaceId }
        val names = workspaceMembers.associate { it.userId to it.displayName }
        val byMember = completions
            .filter { it.habitId == habit.id && it.completedOn >= today.minusDays(30) }
            .groupBy { it.userId }
            .map { (userId, entries) ->
                MemberProgress(
                    userId = userId,
                    displayName = names[userId] ?: "—",
                    amount = entries.sumOf { it.amount },
                    days = entries.map { it.completedOn }.distinct().size
                )
            }
            .sortedByDescending { it.amount }
        val role = workspaces.firstOrNull { it.id == habit.workspaceId }?.myRole?.name?.lowercase()
        return HabitDetailState(
            habit = habit,
            categoryName = row.categoryName,
            goal = row.goal,
            myTotal = row.myTotal,
            allTotal = row.allTotal,
            streak = row.streak,
            relapses = row.relapses,
            members = byMember,
            records = completions
                .filter { it.habitId == habit.id }
                .sortedWith(compareByDescending<HabitCompletion> { it.completedOn }
                    .thenByDescending { it.createdAtMillis })
                .take(50),
            memberNames = names,
            canManage = habit.ownerUserId == myId || role == "owner" || role == "admin",
            reminder = reminder,
            stats = statsOf(habit, completions, myId, period, today),
            today = today
        )
    }
}

/** Rebuilds the editable fields of an existing habit. */
private fun Habit.toDraft(): HabitDraft = HabitDraft(
    workspaceId = workspaceId ?: "",
    name = name,
    description = description,
    iconKey = iconKey,
    colorKey = colorKey,
    kind = kind,
    unit = unit,
    target = target,
    goalScope = goalScope,
    frequency = frequency,
    daysOfWeek = daysOfWeek,
    timesPerPeriod = timesPerPeriod,
    intervalDays = intervalDays,
    startsOn = startsOn,
    endsOn = endsOn,
    categoryId = categoryId,
    status = status,
    visibility = visibility
)

private data class ViewSettings(
    val period: HabitPeriod,
    val showArchived: Boolean,
    val mode: HabitScreenMode,
    val dayStartHour: Int
)
