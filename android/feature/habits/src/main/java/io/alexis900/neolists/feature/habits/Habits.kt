package io.alexis900.neolists.feature.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.model.SyncSummary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.domain.HabitRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.model.HabitEntry
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** Which window the card is showing. */
enum class HabitPeriod(val days: Long) {
    DAY(1),
    WEEK(7),
    MONTH(30)
}

/** A habit with the numbers the row needs. */
data class HabitRow(
    val task: Task,
    val today: Int,
    val total: Int,
    val goal: Int?,
    val relapses: Int,
    val streak: Int
)

data class HabitsUiState(
    val habits: List<HabitRow> = emptyList(),
    val workspaces: List<Workspace> = emptyList(),
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val period: HabitPeriod = HabitPeriod.DAY,
    val loading: Boolean = true
)

@HiltViewModel
class HabitsViewModel @Inject constructor(
    private val habitRepository: HabitRepository,
    private val taskRepository: TaskRepository,
    private val workspaceRepository: io.alexis900.neolists.core.domain.WorkspaceRepository,
    private val syncRepository: io.alexis900.neolists.core.domain.SyncRepository
) : ViewModel() {
    private val workspaceId = MutableStateFlow<String?>(null)
    private val period = MutableStateFlow(HabitPeriod.DAY)

    val uiState: StateFlow<HabitsUiState> = combine(
        workspaceId,
        habitRepository.observeHabits(null),
        habitRepository.observeAllEntries(),
        workspaceRepository.observeWorkspaces(),
        syncRepository.syncSummaryFlow,
        period
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val ws = values[0] as String?
        val habits = values[1] as List<Task>
        val entries = values[2] as List<HabitEntry>
        val workspaces = values[3] as List<Workspace>
        val syncSummary = values[4] as SyncSummary
        val selected = values[5] as HabitPeriod
        HabitsUiState(
            habits = habits
                .filter { ws == null || it.workspaceId == ws }
                .map { habit -> row(habit, entries.filter { it.taskId == habit.id }, selected) },
            workspaces = workspaces,
            syncSummary = syncSummary,
            period = selected,
            loading = false
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HabitsUiState())

    fun showWorkspace(id: String?) {
        workspaceId.value = id
    }

    fun selectPeriod(value: HabitPeriod) {
        period.value = value
    }

    fun create(
        workspaceId: String,
        name: String,
        kind: HabitKind,
        target: Int?,
        unit: String?
    ) {
        viewModelScope.launch {
            taskRepository.createTask(
                workspaceId = workspaceId,
                title = name,
                isHabit = true,
                habitKind = kind,
                habitTarget = target,
                habitUnit = unit
            )
        }
    }

    fun record(task: Task, amount: Int) {
        viewModelScope.launch { habitRepository.recordEntry(task.id, amount) }
    }

    fun syncNow() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }

    fun undo(entry: HabitEntry) {
        viewModelScope.launch { habitRepository.removeEntry(entry.id) }
    }

    private fun row(habit: Task, entries: List<HabitEntry>, period: HabitPeriod): HabitRow {
        val today = LocalDate.now()
        val windowStart = today.minusDays(period.days - 1)
        val inWindow = entries.filter { it.entryDate >= windowStart && it.entryDate <= today }
        val total = inWindow.sumOf { it.amount }
        val todayTotal = entries.filter { it.entryDate == today }.sumOf { it.amount }
        val dailyTotals = entries.groupBy { it.entryDate }.mapValues { (_, day) -> day.sumOf { it.amount } }

        val streak = if (habit.habitKind == HabitKind.QUIT) {
            // Days clean: count back until a relapse.
            var days = 0
            var cursor = today
            while (dailyTotals[cursor] == null && days < 3660) {
                days++
                cursor = cursor.minusDays(1)
            }
            days
        } else {
            val target = habit.habitTarget ?: 1
            var days = 0
            var cursor = today
            // Today only counts once it is met; an unfinished day does not break it.
            while (true) {
                val total = dailyTotals[cursor] ?: 0
                if (cursor == today && total < target) {
                    cursor = cursor.minusDays(1)
                    continue
                }
                if (total >= target) {
                    days++
                    cursor = cursor.minusDays(1)
                } else {
                    break
                }
            }
            days
        }
        return HabitRow(
            task = habit,
            today = todayTotal,
            total = total,
            goal = habit.habitTarget?.let { it * period.days.toInt() },
            relapses = if (habit.habitKind == HabitKind.QUIT) inWindow.size else 0,
            streak = streak
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(
    viewModel: HabitsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Task?>(null) }
    var amount by remember { mutableStateOf("1") }

    val workspace = state.workspaces.firstOrNull()

    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text(stringResource(R.string.habits_title)) },
                actions = {
                    SyncStatusPill(
                        summary = state.syncSummary,
                        onClick = viewModel::syncNow,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        },
        floatingActionButton = {
            androidx.compose.material3.FloatingActionButton(onClick = { editing = true }) {
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.habits_create)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                HabitPeriod.entries.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = state.period == value,
                        onClick = { viewModel.selectPeriod(value) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = HabitPeriod.entries.size
                        )
                    ) {
                        Text(periodLabel(value))
                    }
                }
            }
        if (state.habits.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.habits_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.habits, key = { it.task.id }) { habit ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(habit.task.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = habitProgressLabel(habit),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = {
                                amount = if (habit.today > 0) habit.today.toString() else "1"
                                recording = habit.task
                            }) {
                                Text(
                                    stringResource(
                                        if (habit.task.habitKind == HabitKind.QUIT) {
                                            R.string.habits_relapse
                                        } else {
                                            R.string.habits_add
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (editing) {
        NewHabitDialog(
            workspace = workspace,
            onDismiss = { editing = false },
            onCreate = { name, kind, target, unit ->
                workspace?.let { viewModel.create(it.id, name, kind, target, unit) }
                editing = false
            }
        )
    }

    recording?.let { habit ->
        val quitHabit = habit.habitKind == HabitKind.QUIT
        AlertDialog(
            onDismissRequest = { recording = null },
            title = { Text(habit.title) },
            text = {
                if (quitHabit) {
                    Text(stringResource(R.string.habits_relapse_body))
                } else {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { value -> amount = value.filter(Char::isDigit) },
                        label = {
                            Text(
                                habit.habitUnit?.let {
                                    stringResource(R.string.habits_amount_unit, it)
                                } ?: stringResource(R.string.habits_amount)
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.record(habit, if (quitHabit) 1 else amount.toIntOrNull() ?: 0)
                        recording = null
                        amount = "1"
                    },
                    enabled = quitHabit || (amount.toIntOrNull() ?: 0) > 0
                ) {
                    Text(stringResource(if (quitHabit) R.string.habits_relapse else R.string.habits_add))
                }
            },
            dismissButton = {
                TextButton(onClick = { recording = null }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }
}

@Composable
private fun NewHabitDialog(
    workspace: Workspace?,
    onDismiss: () -> Unit,
    onCreate: (String, HabitKind, Int?, String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    var quit by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.habits_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.habits_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = target,
                        onValueChange = { value -> target = value.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.habits_target)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = unit,
                        onValueChange = { unit = it.take(24) },
                        label = { Text(stringResource(R.string.habits_unit)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                TextButton(onClick = { quit = !quit }) {
                    Text(
                        stringResource(
                            if (quit) R.string.habits_kind_quit else R.string.habits_kind_build
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onCreate(
                        name.trim(),
                        if (quit) HabitKind.QUIT else HabitKind.BUILD,
                        target.toIntOrNull(),
                        unit.trim().ifBlank { null }
                    )
                },
                enabled = name.isNotBlank() && workspace != null
            ) {
                Text(stringResource(R.string.habits_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.habits_close)) }
        }
    )
}

@Composable
private fun periodLabel(period: HabitPeriod): String = stringResource(
    when (period) {
        HabitPeriod.DAY -> R.string.habits_period_day
        HabitPeriod.WEEK -> R.string.habits_period_week
        HabitPeriod.MONTH -> R.string.habits_period_month
    }
)

@Composable
private fun habitProgressLabel(row: HabitRow): String {
    val task = row.task
    return when {
        task.habitKind == HabitKind.QUIT ->
            if (row.relapses > 0) {
                stringResource(R.string.habits_quit_relapsed, row.relapses, row.streak)
            } else {
                stringResource(R.string.habits_quit_clean, row.streak)
            }
        row.goal != null -> stringResource(
            R.string.habits_progress,
            row.total,
            row.goal ?: 0,
            task.habitUnit.orEmpty()
        ).trim()
        else -> stringResource(R.string.habits_progress_plain, row.total, row.streak)
    }
}
