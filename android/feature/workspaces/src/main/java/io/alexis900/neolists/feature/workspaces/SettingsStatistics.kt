package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.HabitTrackerRepository
import io.alexis900.neolists.core.domain.SettingsRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.Analytics
import io.alexis900.neolists.core.model.DailyCompletion
import io.alexis900.neolists.core.model.DayBoundary
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitPeriodStats
import io.alexis900.neolists.core.model.StatsPeriod
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskPeriodStats
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.Workspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class StatisticsUiState(
    val period: StatsPeriod = StatsPeriod.MONTH,
    val loading: Boolean = true,
    val tasks: TaskPeriodStats = TaskPeriodStats(),
    val habits: HabitPeriodStats = HabitPeriodStats(),
    val habitCount: Int = 0,
    val workspaces: List<Workspace> = emptyList(),
    val today: LocalDate = LocalDate.now()
)

private data class StatisticsInput(
    val tasks: List<Task>,
    val workspaces: List<Workspace>,
    val habits: List<Habit>,
    val completions: List<HabitCompletion>,
    val userId: String?,
    val dayStartHour: Int,
    val period: StatsPeriod
)

@HiltViewModel
class StatisticsViewModel @Inject constructor(
    taskRepository: TaskRepository,
    workspaceRepository: WorkspaceRepository,
    habitRepository: HabitTrackerRepository,
    authRepository: AuthRepository,
    settingsRepository: SettingsRepository
) : ViewModel() {
    private val period = MutableStateFlow(StatsPeriod.MONTH)
    private val historyStart = LocalDate.now().minusDays(370)
    private val historyEnd = LocalDate.now().plusDays(1)

    val uiState: StateFlow<StatisticsUiState> = combine(
        taskRepository.observeAllTasks(),
        workspaceRepository.observeWorkspaces(),
        habitRepository.observeAllHabits(),
        habitRepository.observeCompletionsBetween(historyStart, historyEnd),
        authRepository.sessionFlow,
        settingsRepository.dayStartHourFlow,
        period
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        StatisticsInput(
            tasks = values[0] as List<Task>,
            workspaces = values[1] as List<Workspace>,
            habits = values[2] as List<Habit>,
            completions = values[3] as List<HabitCompletion>,
            userId = (values[4] as UserSession?)?.userId,
            dayStartHour = values[5] as Int,
            period = values[6] as StatsPeriod
        )
    }.map { input ->
        withContext(Dispatchers.Default) {
            val zone = ZoneId.systemDefault()
            val today = DayBoundary.today(LocalDateTime.now(zone), input.dayStartHour)
            StatisticsUiState(
                period = input.period,
                loading = false,
                tasks = Analytics.taskPeriodStats(
                    tasks = input.tasks,
                    period = input.period,
                    today = today,
                    zone = zone,
                    dayStartHour = input.dayStartHour
                ),
                habits = Analytics.habitPeriodStats(
                    habits = input.habits,
                    completions = input.completions,
                    userId = input.userId,
                    period = input.period,
                    today = today
                ),
                habitCount = input.habits.size,
                workspaces = input.workspaces,
                today = today
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatisticsUiState())

    fun setPeriod(value: StatsPeriod) {
        period.value = value
    }
}

@Composable
internal fun StatisticsSection(
    modifier: Modifier = Modifier,
    viewModel: StatisticsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val taskStats = state.tasks
    val habitStats = state.habits
    val maxDaily = taskStats.daily.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val maxWorkspace = taskStats.byWorkspace.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val workspaceNames = state.workspaces.associate { it.id to it.name }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(
                    StatsPeriod.WEEK to R.string.settings_stats_period_week,
                    StatsPeriod.MONTH to R.string.settings_stats_period_month,
                    StatsPeriod.QUARTER to R.string.settings_stats_period_quarter
                ).forEachIndexed { index, (value, labelRes) ->
                    SegmentedButton(
                        selected = state.period == value,
                        onClick = { viewModel.setPeriod(value) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = 3)
                    ) {
                        Text(stringResource(labelRes))
                    }
                }
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_stats_tasks_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = taskStats.completed.toString(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = when {
                            taskStats.delta > 0 -> stringResource(
                                R.string.settings_stats_trend_up,
                                taskStats.delta
                            )
                            taskStats.delta < 0 -> stringResource(
                                R.string.settings_stats_trend_down,
                                taskStats.delta
                            )
                            else -> stringResource(R.string.settings_stats_trend_same)
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = taskStats.averageCompletionHours?.let { hours ->
                            if (hours < 24.0) {
                                stringResource(
                                    R.string.settings_stats_avg_hours,
                                    String.format(Locale.getDefault(), "%.1f", hours)
                                )
                            } else {
                                stringResource(
                                    R.string.settings_stats_avg_days,
                                    String.format(Locale.getDefault(), "%.1f", hours / 24.0)
                                )
                            }
                        } ?: stringResource(R.string.settings_stats_avg_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_stats_activity_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(90.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        taskStats.daily.forEach { day ->
                            DailyBar(day, maxDaily)
                        }
                    }
                    if (taskStats.daily.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val formatter = rememberDateFormatter()
                            Text(
                                text = taskStats.daily.first().date.format(formatter),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = taskStats.daily.last().date.format(formatter),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item {
            SectionTitle(stringResource(R.string.settings_stats_by_space))
        }
        if (taskStats.byWorkspace.isEmpty()) {
            item { EmptyStatsText(stringResource(R.string.settings_stats_no_tasks)) }
        } else {
            items(taskStats.byWorkspace, key = { it.workspaceId }) { row ->
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = workspaceNames[row.workspaceId]
                                    ?: stringResource(R.string.settings_stats_unknown_space),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = row.count.toString(),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        ProgressBar(row.count.toFloat() / maxWorkspace.toFloat())
                    }
                }
            }
        }
        item {
            SectionTitle(stringResource(R.string.settings_stats_by_priority))
        }
        items(
            taskStats.byPriority,
            key = { it.priority.wire }
        ) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = priorityLabel(row.priority),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = row.count.toString(),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_stats_habits_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (state.habitCount == 0) {
                        Text(
                            text = stringResource(R.string.settings_stats_no_habits),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = habitStats.adherencePercent?.let { percent ->
                                stringResource(R.string.settings_stats_adherence_value, percent)
                            } ?: stringResource(R.string.settings_stats_adherence_none),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        habitStats.adherenceDelta?.let { delta ->
                            Text(
                                text = when {
                                    delta > 0 -> stringResource(
                                        R.string.settings_stats_habit_trend_up,
                                        delta
                                    )
                                    delta < 0 -> stringResource(
                                        R.string.settings_stats_habit_trend_down,
                                        delta
                                    )
                                    else -> stringResource(R.string.settings_stats_trend_same)
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        val overallBestDay = habitStats.bestWeekday?.let { day ->
                            weekdayLabel(day)
                        } ?: stringResource(R.string.settings_stats_not_enough_data)
                        Text(
                            text = stringResource(
                                R.string.settings_stats_best_weekday,
                                overallBestDay
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (habitStats.habits.isNotEmpty()) {
            items(habitStats.habits, key = { it.habitId }) { row ->
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = row.name,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = row.adherencePercent?.let { "$it%" }
                                    ?: "—",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = stringResource(
                                R.string.settings_stats_habit_streaks,
                                row.currentStreak,
                                row.bestStreak
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val habitBestDay = row.bestWeekday?.let { day ->
                            weekdayLabel(day)
                        } ?: stringResource(R.string.settings_stats_not_enough_data)
                        Text(
                            text = stringResource(
                                R.string.settings_stats_habit_best_day,
                                habitBestDay
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.DailyBar(day: DailyCompletion, max: Int) {
    val fraction = (day.count.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .weight(1f)
            .height((84f * fraction).coerceAtLeast(2f).dp)
            .background(
                color = if (day.count > 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                },
                shape = RoundedCornerShape(2.dp)
            )
    )
}

@Composable
private fun ProgressBar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(8.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
    )
}

@Composable
private fun EmptyStatsText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun rememberDateFormatter(): DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

@Composable
private fun priorityLabel(priority: TaskPriority): String = when (priority) {
    TaskPriority.HIGH -> stringResource(R.string.settings_stats_priority_high)
    TaskPriority.MEDIUM -> stringResource(R.string.settings_stats_priority_medium)
    TaskPriority.LOW -> stringResource(R.string.settings_stats_priority_low)
    TaskPriority.NONE -> stringResource(R.string.settings_stats_priority_none)
}

@Composable
private fun weekdayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> stringResource(R.string.settings_stats_weekday_monday)
    DayOfWeek.TUESDAY -> stringResource(R.string.settings_stats_weekday_tuesday)
    DayOfWeek.WEDNESDAY -> stringResource(R.string.settings_stats_weekday_wednesday)
    DayOfWeek.THURSDAY -> stringResource(R.string.settings_stats_weekday_thursday)
    DayOfWeek.FRIDAY -> stringResource(R.string.settings_stats_weekday_friday)
    DayOfWeek.SATURDAY -> stringResource(R.string.settings_stats_weekday_saturday)
    DayOfWeek.SUNDAY -> stringResource(R.string.settings_stats_weekday_sunday)
}
