package io.alexis900.neolists.feature.habits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitDraft
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Workspace
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(viewModel: HabitsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Habit?>(null) }

    val selected = state.selected
    BackHandler(enabled = selected != null) { viewModel.closeHabit() }
    if (selected != null) {
        HabitDetail(
            state = selected,
            period = state.period,
            myUserId = state.myUserId,
            onBack = viewModel::closeHabit,
            onRecord = { amount, note -> viewModel.record(selected.habit, amount, note) },
            onDeleteCompletion = viewModel::deleteCompletion,
            onDeleteHabit = { viewModel.deleteHabit(selected.habit.id) },
            onSaveReminder = { hour, minute, days, enabled ->
                viewModel.saveReminder(selected.habit.id, hour, minute, days, enabled)
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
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
            FloatingActionButton(onClick = { creating = true }) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.habits_create))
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
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.habits, key = { it.habit.id }) { row ->
                        HabitCard(
                            row = row,
                            onClick = { viewModel.openHabit(row.habit.id) },
                            onRecord = { recording = row.habit }
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        NewHabitDialog(
            workspaces = state.workspaces,
            categories = state.categories,
            onDismiss = { creating = false },
            onCreateCategory = viewModel::createCategory,
            onCreate = { draft ->
                viewModel.create(draft) { creating = false }
            }
        )
    }

    recording?.let { habit ->
        RecordDialog(
            habit = habit,
            todayAmount = state.habits.firstOrNull { it.habit.id == habit.id }?.myToday ?: 0,
            onDismiss = { recording = null },
            onRecord = { amount, note ->
                viewModel.record(habit, amount, note)
                recording = null
            }
        )
    }
}

@Composable
private fun HabitCard(row: HabitRow, onClick: () -> Unit, onRecord: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(row.habit.name, style = MaterialTheme.typography.titleMedium)
            row.categoryName?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = habitProgressLabel(row),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRecord) {
                    Text(
                        stringResource(
                            if (row.habit.kind == HabitKind.QUIT) {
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

@Composable
private fun NewHabitDialog(
    workspaces: List<Workspace>,
    categories: List<io.alexis900.neolists.core.model.HabitCategory>,
    onDismiss: () -> Unit,
    onCreateCategory: (String, String, (String) -> Unit) -> Unit,
    onCreate: (HabitDraft) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    var quit by remember { mutableStateOf(false) }
    var collective by remember { mutableStateOf(false) }
    var frequency by remember { mutableStateOf(HabitFrequency.DAILY) }
    var days by remember { mutableStateOf(setOf<Int>()) }
    var interval by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<String?>(null) }
    var workspace by remember { mutableStateOf(workspaces.firstOrNull()) }
    var categoryMenu by remember { mutableStateOf(false) }
    var workspaceMenu by remember { mutableStateOf(false) }
    var newCategory by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.habits_new)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(120) },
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !quit,
                        onClick = { quit = false },
                        label = { Text(stringResource(R.string.habits_kind_build)) }
                    )
                    FilterChip(
                        selected = quit,
                        onClick = { quit = true },
                        label = { Text(stringResource(R.string.habits_kind_quit)) }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !collective,
                        onClick = { collective = false },
                        label = { Text(stringResource(R.string.habits_scope_individual)) }
                    )
                    FilterChip(
                        selected = collective,
                        onClick = { collective = true },
                        label = { Text(stringResource(R.string.habits_scope_collective)) }
                    )
                }
                FrequencyChips(value = frequency, onChange = { frequency = it })
                if (frequency == HabitFrequency.WEEKLY) {
                    WeekdayChips(selected = days, onChange = { days = it })
                }
                if (frequency == HabitFrequency.CUSTOM) {
                    OutlinedTextField(
                        value = interval,
                        onValueChange = { value -> interval = value.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.habits_interval)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { categoryMenu = true }) {
                        Text(
                            categories.firstOrNull { it.id == categoryId }?.name
                                ?: stringResource(R.string.habits_category_none)
                        )
                    }
                    TextButton(onClick = { newCategory = true }) {
                        Text(stringResource(R.string.habits_new_category))
                    }
                }
                DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.habits_category_none)) },
                        onClick = {
                            categoryId = null
                            categoryMenu = false
                        }
                    )
                    categories.forEach { category ->
                        DropdownMenuItem(
                            text = { Text(category.name) },
                            onClick = {
                                categoryId = category.id
                                categoryMenu = false
                            }
                        )
                    }
                }
                if (workspaces.size > 1) {
                    TextButton(onClick = { workspaceMenu = true }) {
                        Text(
                            workspace?.name ?: stringResource(R.string.habits_workspace)
                        )
                    }
                    DropdownMenu(
                        expanded = workspaceMenu,
                        onDismissRequest = { workspaceMenu = false }
                    ) {
                        workspaces.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.name) },
                                onClick = {
                                    workspace = option
                                    workspaceMenu = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val selected = workspace ?: return@TextButton
                    onCreate(
                        HabitDraft(
                            workspaceId = selected.id,
                            name = name.trim(),
                            kind = if (quit) HabitKind.QUIT else HabitKind.BUILD,
                            unit = unit.trim().ifBlank { null },
                            target = target.toIntOrNull(),
                            goalScope = if (collective) GoalScope.COLLECTIVE else GoalScope.INDIVIDUAL,
                            frequency = frequency,
                            daysOfWeek = days.toList(),
                            intervalDays = interval.toIntOrNull(),
                            categoryId = categoryId,
                            startsOn = LocalDate.now()
                        )
                    )
                },
                enabled = name.isNotBlank() && workspace != null
            ) {
                Text(stringResource(R.string.habits_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
        }
    )

    if (newCategory) {
        AlertDialog(
            onDismissRequest = { newCategory = false },
            title = { Text(stringResource(R.string.habits_new_category)) },
            text = {
                OutlinedTextField(
                    value = newCategoryName,
                    onValueChange = { newCategoryName = it.take(40) },
                    label = { Text(stringResource(R.string.habits_category_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = workspace ?: return@TextButton
                        onCreateCategory(target.id, newCategoryName.trim()) { created ->
                            categoryId = created
                        }
                        newCategoryName = ""
                        newCategory = false
                    },
                    enabled = newCategoryName.isNotBlank() && workspace != null
                ) {
                    Text(stringResource(R.string.habits_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { newCategory = false }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }
}

@Composable
private fun FrequencyChips(value: HabitFrequency, onChange: (HabitFrequency) -> Unit) {
    val options = listOf(
        HabitFrequency.DAILY to R.string.habits_freq_daily,
        HabitFrequency.WEEKLY to R.string.habits_freq_weekly,
        HabitFrequency.MONTHLY to R.string.habits_freq_monthly,
        HabitFrequency.CUSTOM to R.string.habits_freq_custom
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        options.forEach { (freq, label) ->
            FilterChip(
                selected = value == freq,
                onClick = { onChange(freq) },
                label = { Text(stringResource(label)) }
            )
        }
    }
}

@Composable
internal fun WeekdayChips(selected: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val labels = (1..7).map { day ->
        java.time.DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        labels.forEachIndexed { index, label ->
            val day = index + 1
            FilterChip(
                selected = day in selected,
                onClick = {
                    onChange(if (day in selected) selected - day else selected + day)
                },
                label = { Text(label) }
            )
        }
    }
}

@Composable
internal fun RecordDialog(
    habit: Habit,
    todayAmount: Int,
    onDismiss: () -> Unit,
    onRecord: (Int, String?) -> Unit
) {
    val quitHabit = habit.kind == HabitKind.QUIT
    var amount by remember { mutableStateOf(if (todayAmount > 0) todayAmount.toString() else "1") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(habit.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (quitHabit) {
                    Text(stringResource(R.string.habits_relapse_body))
                } else {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { value -> amount = value.filter(Char::isDigit) },
                        label = {
                            Text(
                                habit.unit?.let {
                                    stringResource(R.string.habits_amount_unit, it)
                                } ?: stringResource(R.string.habits_amount)
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(280) },
                    label = { Text(stringResource(R.string.habits_note)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRecord(
                        if (quitHabit) 1 else amount.toIntOrNull() ?: 0,
                        note.trim().ifBlank { null }
                    )
                },
                enabled = quitHabit || (amount.toIntOrNull() ?: 0) > 0
            ) {
                Text(stringResource(if (quitHabit) R.string.habits_relapse else R.string.habits_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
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
    val habit = row.habit
    val plural = if (habit.goalScope == GoalScope.COLLECTIVE) {
        stringResource(R.string.habits_total_everyone, row.allTotal)
    } else {
        null
    }
    return when {
        habit.kind == HabitKind.QUIT ->
            if (row.relapses > 0) {
                stringResource(R.string.habits_quit_relapsed, row.relapses, row.streak)
            } else {
                stringResource(R.string.habits_quit_clean, row.streak)
            }
        row.goal != null -> listOfNotNull(
            stringResource(R.string.habits_progress, row.myTotal, row.goal, habit.unit.orEmpty()).trim(),
            plural
        ).joinToString(" · ")
        else -> listOfNotNull(
            stringResource(R.string.habits_progress_plain, row.myTotal),
            plural
        ).joinToString(" · ")
    }
}
