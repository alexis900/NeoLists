package io.alexis900.neolists.feature.habits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.HabitHeatCell
import io.alexis900.neolists.core.designsystem.LocalUserFormats
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.RelativeDates
import io.alexis900.neolists.core.model.RelativeDay
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.HabitVisibility
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitDetail(
    state: HabitDetailState,
    period: HabitPeriod,
    myUserId: String?,
    onBack: () -> Unit,
    onRecord: (Int, LocalDate, String?) -> Unit,
    onUpdateCompletion: (String, Int, String?) -> Unit,
    onDeleteCompletion: (String) -> Unit,
    onDeleteHabit: () -> Unit,
    onSaveReminder: (Int, Int, Set<Int>, Boolean) -> Unit,
    onEditHabit: () -> Unit,
    onSetStatus: (HabitStatus) -> Unit
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingArchive by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var editingCompletion by remember { mutableStateOf<HabitCompletion?>(null) }
    var pickingTime by remember { mutableStateOf(false) }
    var reminderDays by remember(state.reminder) {
        mutableStateOf(state.reminder?.days ?: emptySet())
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSaveReminder(state.reminder?.hour ?: 20, state.reminder?.minute ?: 0, reminderDays, true)
        }
    }
    val enableReminder = { enabled: Boolean ->
        val needsPermission = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (enabled && needsPermission) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onSaveReminder(
                state.reminder?.hour ?: 20,
                state.reminder?.minute ?: 0,
                reminderDays,
                enabled
            )
        }
    }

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
                    IconButton(onClick = onEditHabit) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.habits_edit_action)
                        )
                    }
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
                StatsCard(state.stats)
            }
            if (state.canManage) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (state.habit.status) {
                            HabitStatus.ACTIVE -> OutlinedButton(
                                onClick = { onSetStatus(HabitStatus.PAUSED) }
                            ) {
                                Text(stringResource(R.string.habits_pause))
                            }
                            HabitStatus.PAUSED -> OutlinedButton(
                                onClick = { onSetStatus(HabitStatus.ACTIVE) }
                            ) {
                                Text(stringResource(R.string.habits_resume))
                            }
                            HabitStatus.ARCHIVED -> OutlinedButton(
                                onClick = { onSetStatus(HabitStatus.ACTIVE) }
                            ) {
                                Text(stringResource(R.string.habits_reactivate))
                            }
                        }
                        if (state.habit.status != HabitStatus.ARCHIVED) {
                            OutlinedButton(onClick = { confirmingArchive = true }) {
                                Text(stringResource(R.string.habits_archive))
                            }
                        }
                    }
                }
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
            item {
                ReminderCard(
                    enabled = state.reminder?.enabled == true,
                    hour = state.reminder?.hour ?: 20,
                    minute = state.reminder?.minute ?: 0,
                    days = reminderDays,
                    onToggle = enableReminder,
                    onPickTime = { pickingTime = true },
                    onDaysChange = { selected ->
                        reminderDays = selected
                        onSaveReminder(
                            state.reminder?.hour ?: 20,
                            state.reminder?.minute ?: 0,
                            selected,
                            state.reminder?.enabled == true
                        )
                    }
                )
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
                    today = state.today,
                    onEdit = { editingCompletion = record },
                    onDelete = { onDeleteCompletion(record.id) }
                )
            }
        }
    }

    if (recording) {
        HabitRecordDialog(
            habit = state.habit,
            todayAmount = 0,
            initialDate = state.today,
            onDismiss = { recording = false },
            onRecord = { amount, date, note ->
                onRecord(amount, date, note)
                recording = false
            }
        )
    }

    editingCompletion?.let { completion ->
        HabitEditCompletionDialog(
            habitName = state.habit.name,
            completion = completion,
            onDismiss = { editingCompletion = null },
            onSave = { amount, note ->
                onUpdateCompletion(completion.id, amount, note)
                editingCompletion = null
            }
        )
    }

    if (pickingTime) {
        val picker = androidx.compose.material3.rememberTimePickerState(
            initialHour = state.reminder?.hour ?: 20,
            initialMinute = state.reminder?.minute ?: 0,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            title = { Text(stringResource(R.string.habits_reminder_time)) },
            text = { androidx.compose.material3.TimePicker(state = picker) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveReminder(picker.hour, picker.minute, reminderDays, true)
                        pickingTime = false
                    }
                ) {
                    Text(stringResource(R.string.habits_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingTime = false }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }

    if (confirmingArchive) {
        AlertDialog(
            onDismissRequest = { confirmingArchive = false },
            title = { Text(stringResource(R.string.habits_archive)) },
            text = { Text(stringResource(R.string.habits_archive_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingArchive = false
                        onSetStatus(HabitStatus.ARCHIVED)
                    }
                ) {
                    Text(stringResource(R.string.habits_archive))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingArchive = false }) {
                    Text(stringResource(R.string.habits_close))
                }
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
            if (state.habit.visibility == HabitVisibility.PRIVATE) {
                Text(
                    stringResource(R.string.habits_private_tag),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            if (state.habit.status != HabitStatus.ACTIVE) {
                Text(
                    stringResource(
                        if (state.habit.status == HabitStatus.PAUSED) {
                            R.string.habits_paused
                        } else {
                            R.string.habits_archived
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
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
                    if (state.habit.goalScope == GoalScope.COLLECTIVE) {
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
private fun StatsCard(stats: HabitStats) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.habits_stats), style = MaterialTheme.typography.titleSmall)
            stats.compliance?.let { percent ->
                Text(stringResource(R.string.habits_compliance, percent))
                stats.previousCompliance?.let { previous ->
                    Text(
                        stringResource(R.string.habits_compliance_previous, previous),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                stats.deltaPoints?.let { delta ->
                    Text(
                        stringResource(
                            R.string.habits_compliance_delta,
                            if (delta > 0) "+$delta" else delta.toString()
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (delta >= 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
            Text(
                stringResource(R.string.habits_heatmap),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Heatmap(stats.heat)
        }
    }
}

@Composable
private fun Heatmap(cells: List<HabitHeatCell>) {
    // Weekday-major: seven rows (Monday..Sunday) and one column per week.
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        cells.chunked(HabitScheduleWeeks).forEachIndexed { weekday, week ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Text(
                    text = DayOfWeek.of(weekday + 1)
                        .getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(14.dp)
                )
                week.forEach { cell ->
                    val color = when (cell.level) {
                        0 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
                        1 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        2 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(color)
                    )
                }
            }
        }
    }
}

private const val HabitScheduleWeeks = 8

@Composable
private fun ReminderCard(
    enabled: Boolean,
    hour: Int,
    minute: Int,
    days: Set<Int>,
    onToggle: (Boolean) -> Unit,
    onPickTime: () -> Unit,
    onDaysChange: (Set<Int>) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.habits_reminder), style = MaterialTheme.typography.titleSmall)
                androidx.compose.material3.Switch(checked = enabled, onCheckedChange = onToggle)
            }
            Text(
                stringResource(R.string.habits_reminder_local),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.habits_reminder_conditional),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (enabled) {
                TextButton(onClick = onPickTime) {
                    Text(
                        stringResource(
                            R.string.habits_reminder_time_value,
                            String.format("%02d:%02d", hour, minute)
                        )
                    )
                }
                Text(
                    if (days.isEmpty()) {
                        stringResource(R.string.habits_reminder_every_day)
                    } else {
                        stringResource(R.string.habits_reminder_days)
                    },
                    style = MaterialTheme.typography.labelMedium
                )
                WeekdayChips(selected = days, onChange = onDaysChange)
            }
        }
    }
}

@Composable
private fun RecordRow(
    record: HabitCompletion,
    author: String?,
    mine: Boolean,
    today: LocalDate,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val formats = LocalUserFormats.current
            val relative = if (formats.relativeDates) {
                RelativeDates.day(record.completedOn, today)
            } else {
                null
            }
            val date = when (relative) {
                RelativeDay.TODAY -> stringResource(R.string.habits_relative_today)
                RelativeDay.TOMORROW -> stringResource(R.string.habits_relative_tomorrow)
                RelativeDay.YESTERDAY -> stringResource(R.string.habits_relative_yesterday)
                else -> record.completedOn.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            }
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
            TextButton(onClick = onEdit) {
                Text(stringResource(R.string.habits_edit_action))
            }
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
        if (habit.goalScope == GoalScope.COLLECTIVE) {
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
