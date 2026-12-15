package io.alexis900.neolists.feature.habits

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.alexis900.neolists.core.designsystem.components.NeoEmptyState
import io.alexis900.neolists.core.designsystem.components.neoFabPosition
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.HabitVisibility

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(
    fabPosition: String = "right",
    viewModel: HabitsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Habit?>(null) }

    val selected = state.selected
    BackHandler(enabled = selected != null) { viewModel.closeHabit() }

    if (selected != null) {
        HabitDetail(
            state = selected,
            period = state.period,
            myUserId = state.myUserId,
            onBack = viewModel::closeHabit,
            onRecord = { amount, date, note ->
                viewModel.record(selected.habit, amount, date, note)
            },
            onUpdateCompletion = viewModel::updateCompletion,
            onDeleteCompletion = viewModel::deleteCompletion,
            onDeleteHabit = { viewModel.deleteHabit(selected.habit.id) },
            onSaveReminder = { hour, minute, days, enabled ->
                viewModel.saveReminder(selected.habit.id, hour, minute, days, enabled)
            },
            onEditHabit = { editing = true },
            onSetStatus = { status ->
                viewModel.setStatus(selected.habit, status) {
                    // An archived habit leaves the list, so the detail closes itself.
                    if (status == HabitStatus.ARCHIVED) viewModel.closeHabit()
                }
            }
        )
        if (editing) {
            HabitFormDialog(
                workspaces = state.workspaces,
                categories = state.categories,
                myUserId = state.myUserId,
                initial = selected.habit,
                onDismiss = { editing = false },
                onCreateCategory = viewModel::createCategory,
                onRenameCategory = { id, name -> viewModel.renameCategory(id, name) },
                onDeleteCategory = viewModel::deleteCategory,
                onSubmit = { draft ->
                    viewModel.updateHabit(selected.habit.id, draft) { editing = false }
                }
            )
        }
        return
    }

    Scaffold(
        floatingActionButtonPosition = neoFabPosition(fabPosition),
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                androidx.compose.material3.FilterChip(
                    selected = state.mode == HabitScreenMode.TODAY,
                    onClick = { viewModel.selectMode(HabitScreenMode.TODAY) },
                    label = { Text(stringResource(R.string.habits_mode_today)) }
                )
                androidx.compose.material3.FilterChip(
                    selected = state.mode == HabitScreenMode.ALL,
                    onClick = { viewModel.selectMode(HabitScreenMode.ALL) },
                    label = { Text(stringResource(R.string.habits_mode_all)) }
                )
            }
            if (state.mode == HabitScreenMode.ALL) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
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
                    androidx.compose.material3.FilterChip(
                        selected = state.showArchived,
                        onClick = viewModel::toggleArchived,
                        label = { Text(stringResource(R.string.habits_show_archived)) }
                    )
                }
            } else {
                Text(
                    text = stringResource(
                        R.string.habits_today_summary,
                        state.todayDone,
                        state.todayTotal
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            val visible = if (state.mode == HabitScreenMode.TODAY) {
                state.habits
                    .filter { it.dueToday }
                    .sortedWith(compareBy({ it.doneToday }, { it.habit.name.lowercase() }))
            } else {
                state.habits.filter {
                    state.showArchived || it.habit.status != HabitStatus.ARCHIVED
                }
            }
            if (visible.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.mode == HabitScreenMode.TODAY) {
                        NeoEmptyState(
                            title = stringResource(R.string.habits_today_empty),
                            body = stringResource(R.string.habits_today_empty_body)
                        )
                    } else {
                        NeoEmptyState(
                            title = stringResource(R.string.habits_empty_title),
                            body = stringResource(R.string.habits_empty_body)
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(visible, key = { it.habit.id }) { row ->
                        HabitCard(
                            row = row,
                            todayMode = state.mode == HabitScreenMode.TODAY,
                            onClick = { viewModel.openHabit(row.habit.id) },
                            onAction = {
                                if (state.mode == HabitScreenMode.TODAY) {
                                    viewModel.checkIn(row)
                                } else {
                                    recording = row.habit
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        HabitFormDialog(
            workspaces = state.workspaces,
            categories = state.categories,
            myUserId = state.myUserId,
            onDismiss = { creating = false },
            onCreateCategory = viewModel::createCategory,
            onRenameCategory = { id, name -> viewModel.renameCategory(id, name) },
            onDeleteCategory = viewModel::deleteCategory,
            onSubmit = { draft -> viewModel.create(draft) { creating = false } }
        )
    }

    recording?.let { habit ->
        HabitRecordDialog(
            habit = habit,
            todayAmount = state.habits.firstOrNull { it.habit.id == habit.id }?.myToday ?: 0,
            initialDate = state.today,
            onDismiss = { recording = null },
            onRecord = { amount, date, note ->
                viewModel.record(habit, amount, date, note)
                recording = null
            }
        )
    }
}

@Composable
private fun HabitCard(
    row: HabitRow,
    todayMode: Boolean,
    onClick: () -> Unit,
    onAction: () -> Unit
) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.habit.name, style = MaterialTheme.typography.titleMedium)
                if (row.habit.visibility == HabitVisibility.PRIVATE) {
                    Text(
                        stringResource(R.string.habits_private_tag),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (row.habit.status != HabitStatus.ACTIVE) {
                    Text(
                        stringResource(
                            if (row.habit.status == HabitStatus.PAUSED) {
                                R.string.habits_paused
                            } else {
                                R.string.habits_archived
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            row.categoryName?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (todayMode) {
                Text(
                    text = stringResource(
                        if (row.doneToday) R.string.habits_done else R.string.habits_check_in
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (row.doneToday) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            } else {
                Text(
                    text = habitProgressLabel(row),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!todayMode || !row.doneToday) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAction) {
                        Text(
                            stringResource(
                                when {
                                    row.habit.kind == HabitKind.QUIT -> R.string.habits_relapse
                                    todayMode -> R.string.habits_check_in
                                    else -> R.string.habits_add
                                }
                            )
                        )
                    }
                }
            }
        }
    }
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
    val every = if (habit.goalScope == GoalScope.COLLECTIVE) {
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
            every
        ).joinToString(" · ")
        else -> listOfNotNull(
            stringResource(R.string.habits_progress_plain, row.myTotal),
            every
        ).joinToString(" · ")
    }
}
