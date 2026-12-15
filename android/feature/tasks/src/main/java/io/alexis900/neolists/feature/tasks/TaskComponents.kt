package io.alexis900.neolists.feature.tasks

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.LocalUserFormats
import io.alexis900.neolists.core.designsystem.components.NeoAvatar
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.designsystem.components.WorkspaceSwitcherRow
import io.alexis900.neolists.core.domain.LabelRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.DueDateStatus
import io.alexis900.neolists.core.model.DueDates
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@Composable
internal fun TaskCard(
    task: Task,
    workspace: Workspace?,
    labels: List<Label>,
    assigneeName: String?,
    subtaskDone: Int,
    subtaskTotal: Int,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    showDragHandle: Boolean = false,
    dragHandleModifier: Modifier = Modifier
) {
    val completed = task.status == TaskStatus.COMPLETED
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = completed, onCheckedChange = { onToggle() })
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (completed) TextDecoration.LineThrough else TextDecoration.None
                )
                if (task.notes.isNotBlank()) {
                    Text(
                        text = task.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                val dueAtMillis = task.dueAtMillis
                if (dueAtMillis != null) {
                    Spacer(Modifier.height(4.dp))
                    DueDateLabel(dueAtMillis = dueAtMillis)
                }
                if (subtaskTotal > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.task_subtasks_progress,
                            subtaskDone,
                            subtaskTotal
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (workspace != null) {
                        SpaceKindBadge(kind = workspace.kind, spaceName = workspace.name)
                    }
                    if (task.priority != TaskPriority.NONE) {
                        PriorityBadge(priority = task.priority)
                    }
                    val recurrence = task.recurrence
                    if (recurrence != null) {
                        RecurrenceBadge(recurrence)
                    }
                    if (task.localSyncState != LocalSyncState.SYNCED) {
                        Text(
                            text = stringResource(R.string.tasks_pending_sync),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (labels.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        labels.forEach { label -> LabelPill(label) }
                    }
                }
            }
            if (assigneeName != null) {
                NeoAvatar(displayName = assigneeName, contentDescription = assigneeName)
                Spacer(Modifier.width(4.dp))
            }
            if (showDragHandle) {
                Icon(
                    imageVector = Icons.Rounded.DragHandle,
                    contentDescription = stringResource(R.string.tasks_reorder_cd),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = dragHandleModifier.padding(start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PriorityBadge(priority: TaskPriority) {
    val (label, color) = when (priority) {
        TaskPriority.LOW -> R.string.task_priority_low to MaterialTheme.colorScheme.tertiary
        TaskPriority.MEDIUM -> R.string.task_priority_medium to MaterialTheme.colorScheme.primary
        TaskPriority.HIGH -> R.string.task_priority_high to MaterialTheme.colorScheme.error
        TaskPriority.NONE -> return
    }
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DueDateControls(
    dueAtMillis: Long?,
    defaultHour: Int = DUE_HOUR,
    @StringRes labelRes: Int = R.string.task_due_label,
    onDueChange: (Long?) -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val formats = LocalUserFormats.current
    val dateFormatter = remember(formats.dateFormat) {
        val pattern = if (formats.dateFormat == DateFormat.DMY) "d/M/yyyy" else "M/d/yyyy"
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    }
    val timeFormatter = remember(formats.timeFormat) {
        val pattern = if (formats.timeFormat == TimeFormat.H24) "HH:mm" else "h:mm a"
        DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    val currentHour = dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(zone).hour } ?: defaultHour
    val currentMinute = dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(zone).minute } ?: 0

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { showDatePicker = true },
            modifier = Modifier.weight(1f)
        ) {
            Icon(Icons.Rounded.DateRange, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(
                dueAtMillis?.let {
                    Instant.ofEpochMilli(it).atZone(zone).toLocalDate().format(dateFormatter)
                } ?: stringResource(labelRes)
            )
        }
        OutlinedButton(
            onClick = { showTimePicker = true },
            modifier = Modifier.weight(1f)
        ) {
            Text(
                dueAtMillis?.let {
                    Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(timeFormatter)
                } ?: LocalTime.of(defaultHour, 0).format(timeFormatter)
            )
        }
    }
    if (dueAtMillis != null) {
        TextButton(onClick = { onDueChange(null) }) {
            Text(stringResource(R.string.task_due_clear))
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = dueAtMillis?.let { dueAtToPickerMillis(it, zone) }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { selected ->
                            onDueChange(
                                pickerDateToLocalTime(selected, currentHour, currentMinute, zone)
                            )
                        }
                        showDatePicker = false
                    }
                ) {
                    Text(stringResource(R.string.task_due_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.task_due_cancel))
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = currentHour,
            initialMinute = currentMinute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDueChange(applyDueTime(dueAtMillis, timeState.hour, timeState.minute, zone))
                        showTimePicker = false
                    }
                ) {
                    Text(stringResource(R.string.task_due_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(R.string.task_due_cancel))
                }
            },
            text = { TimePicker(state = timeState) }
        )
    }
}

@Composable
private fun DueDateLabel(dueAtMillis: Long) {
    val zone = remember { ZoneId.systemDefault() }
    val formats = LocalUserFormats.current
    val status = DueDates.status(
        dueAtMillis,
        System.currentTimeMillis(),
        zone,
        formats.dayStartHour
    )
    val dateText = remember(dueAtMillis, zone, formats.dateFormat) {
        val pattern = if (formats.dateFormat == DateFormat.DMY) "d MMM" else "MMM d"
        Instant.ofEpochMilli(dueAtMillis)
            .atZone(zone)
            .toLocalDate()
            .format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }
    val timeText = remember(dueAtMillis, zone, formats.timeFormat) {
        val pattern = if (formats.timeFormat == TimeFormat.H24) "HH:mm" else "h:mm a"
        Instant.ofEpochMilli(dueAtMillis)
            .atZone(zone)
            .toLocalTime()
            .format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }
    val shownStatus = if (formats.relativeDates) status else DueDateStatus.LATER
    val (text, emphasize) = when (shownStatus) {
        DueDateStatus.OVERDUE -> stringResource(R.string.task_due_overdue, dateText) to true
        DueDateStatus.TODAY -> stringResource(R.string.task_due_today) to true
        DueDateStatus.TOMORROW -> stringResource(R.string.task_due_tomorrow) to false
        DueDateStatus.LATER -> stringResource(R.string.task_due_on, dateText) to false
    }.let { (label, highlight) -> "$label · $timeText" to highlight }
    val color = if (emphasize) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.DateRange,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
