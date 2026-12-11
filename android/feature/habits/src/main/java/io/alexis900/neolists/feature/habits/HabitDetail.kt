package io.alexis900.neolists.feature.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitDetail(
    state: HabitDetailState,
    period: HabitPeriod,
    myUserId: String?,
    onBack: () -> Unit,
    onRecord: (Int, String?) -> Unit,
    onDeleteCompletion: (String) -> Unit,
    onDeleteHabit: () -> Unit
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.habit.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.habits_back)
                        )
                    }
                },
                actions = {
                    if (state.canManage) {
                        TextButton(onClick = { confirmingDelete = true }) {
                            Text(
                                stringResource(R.string.habits_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HabitSummary(state, period)
            }
            item {
                OutlinedButton(
                    onClick = { recording = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (state.habit.kind == HabitKind.QUIT) {
                                R.string.habits_relapse
                            } else {
                                R.string.habits_add
                            }
                        )
                    )
                }
            }
            if (state.members.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.habits_members),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                items(state.members, key = { it.userId }) { member ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(member.displayName)
                        Text(
                            stringResource(
                                R.string.habits_member_progress,
                                member.amount,
                                member.days
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.habits_records),
                    style = MaterialTheme.typography.titleSmall
                )
            }
            if (state.records.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.habits_no_records),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(state.records, key = { it.id }) { record ->
                RecordRow(
                    record = record,
                    author = state.memberNames[record.userId],
                    mine = record.userId == myUserId,
                    onDelete = { onDeleteCompletion(record.id) }
                )
            }
        }
    }

    if (recording) {
        RecordDialog(
            habit = state.habit,
            todayAmount = 0,
            onDismiss = { recording = false },
            onRecord = { amount, note ->
                onRecord(amount, note)
                recording = false
            }
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.habits_delete)) },
            text = { Text(stringResource(R.string.habits_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDeleteHabit()
                    }
                ) {
                    Text(stringResource(R.string.habits_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }
}

@Composable
private fun HabitSummary(state: HabitDetailState, period: HabitPeriod) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.categoryName?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(scheduleLabel(state), style = MaterialTheme.typography.bodyMedium)
            when {
                state.habit.kind == HabitKind.QUIT -> {
                    Text(
                        stringResource(
                            if (state.relapses > 0) R.string.habits_quit_relapsed else R.string.habits_quit_clean,
                            state.relapses,
                            state.streak
                        )
                    )
                }
                state.goal != null -> {
                    Text(
                        stringResource(
                            R.string.habits_detail_progress,
                            state.myTotal,
                            state.goal ?: 0,
                            state.habit.unit.orEmpty()
                        ).trim()
                    )
                    if (state.habit.goalScope == io.alexis900.neolists.core.model.GoalScope.COLLECTIVE) {
                        Text(
                            stringResource(R.string.habits_total_everyone, state.allTotal),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> Text(stringResource(R.string.habits_progress_plain, state.myTotal, state.streak))
            }
            Text(
                stringResource(
                    R.string.habits_detail_streak,
                    state.streak,
                    stringResource(periodLabelRes(period))
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecordRow(
    record: HabitCompletion,
    author: String?,
    mine: Boolean,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val date = record.completedOn.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            Text(
                text = if (mine) {
                    date
                } else {
                    stringResource(R.string.habits_record_by, date, author ?: "")
                },
                style = MaterialTheme.typography.bodyMedium
            )
            val details = buildList {
                add(record.amount.toString())
                record.note?.takeIf { it.isNotBlank() }?.let(::add)
            }.joinToString(" · ")
            Text(
                details,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (mine) {
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.habits_undo))
            }
        }
    }
}

@Composable
private fun scheduleLabel(state: HabitDetailState): String {
    val habit = state.habit
    val frequency = when (habit.frequency) {
        HabitFrequency.DAILY -> stringResource(R.string.habits_freq_daily)
        HabitFrequency.WEEKLY -> stringResource(R.string.habits_freq_weekly)
        HabitFrequency.MONTHLY -> stringResource(R.string.habits_freq_monthly)
        HabitFrequency.CUSTOM -> stringResource(R.string.habits_freq_custom)
    }
    val scope = stringResource(
        if (habit.goalScope == io.alexis900.neolists.core.model.GoalScope.COLLECTIVE) {
            R.string.habits_scope_collective
        } else {
            R.string.habits_scope_individual
        }
    )
    return "$frequency · $scope"
}

private fun periodLabelRes(period: HabitPeriod): Int = when (period) {
    HabitPeriod.DAY -> R.string.habits_period_day
    HabitPeriod.WEEK -> R.string.habits_period_week
    HabitPeriod.MONTH -> R.string.habits_period_month
}
