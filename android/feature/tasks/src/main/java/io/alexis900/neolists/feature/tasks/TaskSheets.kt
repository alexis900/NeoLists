package io.alexis900.neolists.feature.tasks

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TaskAlt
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.designsystem.components.WorkspaceSwitcherRow
import io.alexis900.neolists.core.domain.LabelRepository
import io.alexis900.neolists.core.domain.Validation
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.NaturalDates
import io.alexis900.neolists.core.model.DueDateStatus
import io.alexis900.neolists.core.model.DueDates
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskRecurrence
import io.alexis900.neolists.core.model.QuickAddAction
import io.alexis900.neolists.core.model.QuickAddActionPreference
import io.alexis900.neolists.core.model.QuickAddConfig
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceKind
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
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

internal data class QuickTaskDraft(
    val workspaceId: String,
    val title: String,
    val notes: String,
    val priority: TaskPriority,
    val assignedToUserId: String?,
    val dueAtMillis: Long?,
    val reminderAtMillis: Long?,
    val deadlineAtMillis: Long?,
    val locationName: String?,
    val attachmentUrl: String?,
    val labelIds: List<String>,
    val recurrence: TaskRecurrence?
)

internal data class TaskEditDraft(
    val title: String,
    val notes: String,
    val priority: TaskPriority,
    val dueAtMillis: Long?,
    val reminderAtMillis: Long?,
    val deadlineAtMillis: Long?,
    val locationName: String?,
    val attachmentUrl: String?,
    val labelIds: List<String>,
    val recurrence: TaskRecurrence?
)

private fun quickActionIcon(action: QuickAddAction): ImageVector = when (action) {
    QuickAddAction.SPACE -> Icons.Rounded.GroupWork
    QuickAddAction.ASSIGNEE -> Icons.Rounded.Person
    QuickAddAction.PRIORITY -> Icons.Rounded.Flag
    QuickAddAction.DATE -> Icons.Rounded.DateRange
    QuickAddAction.REMINDER -> Icons.Rounded.Notifications
    QuickAddAction.LABELS -> Icons.Rounded.FormatListBulleted
    QuickAddAction.DEADLINE -> Icons.Rounded.TaskAlt
    QuickAddAction.LOCATION -> Icons.Rounded.Place
    QuickAddAction.ATTACHMENT -> Icons.Rounded.AttachFile
}

@Composable
private fun quickFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    errorContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = Color.Transparent
)

@Composable
private fun QuickActionCard(
    icon: ImageVector,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall
                )
            }
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickCreateTaskSheet(
    workspaces: List<Workspace>,
    allLabels: List<Label>,
    membersByWorkspace: Map<String, List<WorkspaceMember>>,
    quickAddActions: List<QuickAddActionPreference>,
    initialWorkspaceId: String,
    defaultDueHour: Int,
    dayStartHour: Int = 0,
    onDismiss: () -> Unit,
    onCreate: (QuickTaskDraft) -> Unit
) {
    var selectedWsId by remember { mutableStateOf(initialWorkspaceId) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(TaskPriority.NONE) }
    var assignedToUserId by remember { mutableStateOf<String?>(null) }
    var dueAtMillis by remember { mutableStateOf<Long?>(null) }
    var reminderAtMillis by remember { mutableStateOf<Long?>(null) }
    var deadlineAtMillis by remember { mutableStateOf<Long?>(null) }
    var locationName by remember { mutableStateOf("") }
    var attachmentUrl by remember { mutableStateOf("") }
    var recurrence by remember { mutableStateOf<TaskRecurrence?>(null) }
    var selectedLabelIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var naturalDateInput by remember { mutableStateOf("") }
    val naturalDateParsed = remember(naturalDateInput, dayStartHour, defaultDueHour) {
        if (naturalDateInput.isBlank()) {
            null
        } else {
            NaturalDates.parse(
                input = naturalDateInput,
                nowMillis = System.currentTimeMillis(),
                zone = java.time.ZoneId.systemDefault(),
                dayStartHour = dayStartHour,
                defaultHour = defaultDueHour
            )
        }
    }
    val labelsForWorkspace = allLabels.filter { it.workspaceId == selectedWsId }
    val selectedWorkspace = workspaces.firstOrNull { it.id == selectedWsId }
    val enabledActions = remember(quickAddActions) {
        QuickAddConfig.parse(QuickAddConfig.format(quickAddActions))
            .filter { it.enabled }
            .map { it.action }
    }
    val locationValid = Validation.validateTaskLocation(locationName).isSuccess
    val attachmentValid = Validation.validateTaskAttachment(attachmentUrl).isSuccess

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.task_new),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.tasks_close)
                    )
                }
            }
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    TextField(
                        value = title,
                        onValueChange = { title = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.task_quick_title_placeholder),
                                style = MaterialTheme.typography.titleMedium
                            )
                        },
                        textStyle = MaterialTheme.typography.titleMedium,
                        colors = quickFieldColors(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    TextField(
                        value = notes,
                        onValueChange = { notes = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.task_notes_label),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        colors = quickFieldColors(),
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            enabledActions.forEach { action ->
                when (action) {
                    QuickAddAction.SPACE -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_space_label)
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            workspaces.forEach { ws ->
                                FilterChip(
                                    selected = ws.id == selectedWsId,
                                    onClick = {
                                        if (ws.id != selectedWsId) {
                                            selectedWsId = ws.id
                                            selectedLabelIds = emptySet()
                                            assignedToUserId = null
                                        }
                                    },
                                    label = { Text(ws.name) }
                                )
                            }
                        }
                    }
                    QuickAddAction.ASSIGNEE -> {
                        if (selectedWorkspace?.kind == WorkspaceKind.SHARED) {
                            val members = membersByWorkspace[selectedWsId].orEmpty()
                            QuickActionCard(
                                icon = quickActionIcon(action),
                                title = stringResource(R.string.task_assignee_label)
                            ) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = assignedToUserId == null,
                                        onClick = { assignedToUserId = null },
                                        label = {
                                            Text(stringResource(R.string.task_assignee_none))
                                        }
                                    )
                                    members.forEach { member ->
                                        FilterChip(
                                            selected = assignedToUserId == member.userId,
                                            onClick = { assignedToUserId = member.userId },
                                            label = { Text(member.displayName) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    QuickAddAction.PRIORITY -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_priority_label)
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                TaskPriority.NONE to R.string.task_priority_none,
                                TaskPriority.LOW to R.string.task_priority_low,
                                TaskPriority.MEDIUM to R.string.task_priority_medium,
                                TaskPriority.HIGH to R.string.task_priority_high
                            ).forEach { (value, label) ->
                                FilterChip(
                                    selected = priority == value,
                                    onClick = { priority = value },
                                    label = { Text(stringResource(label)) }
                                )
                            }
                        }
                    }
                    QuickAddAction.DATE -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_date_label)
                    ) {
                        OutlinedTextField(
                            value = naturalDateInput,
                            onValueChange = { value ->
                                naturalDateInput = value
                                if (value.isNotBlank()) {
                                    val parsed = NaturalDates.parse(
                                        input = value,
                                        nowMillis = System.currentTimeMillis(),
                                        zone = java.time.ZoneId.systemDefault(),
                                        dayStartHour = dayStartHour,
                                        defaultHour = defaultDueHour
                                    )
                                    if (parsed != null) {
                                        dueAtMillis = parsed.dueAtMillis
                                        recurrence = parsed.recurrence
                                    }
                                }
                            },
                            label = {
                                Text(stringResource(R.string.task_natural_date_label))
                            },
                            placeholder = {
                                Text(stringResource(R.string.task_natural_date_hint))
                            },
                            isError = naturalDateInput.isNotBlank() && naturalDateParsed == null,
                            supportingText = {
                                when {
                                    naturalDateInput.isBlank() -> Text(
                                        stringResource(R.string.task_natural_date_hint)
                                    )
                                    naturalDateParsed == null -> Text(
                                        stringResource(R.string.task_natural_date_error)
                                    )
                                    else -> Text(
                                        stringResource(R.string.task_natural_date_ok)
                                    )
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth()
                        )
                        DueDateControls(
                            dueAtMillis = dueAtMillis,
                            defaultHour = defaultDueHour,
                            labelRes = R.string.task_date_label,
                            onDueChange = {
                                dueAtMillis = it
                                if (it == null) recurrence = null
                                naturalDateInput = ""
                            }
                        )
                        Text(
                            text = stringResource(R.string.recurrence_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        RecurrenceSelectorRow(
                            selected = recurrence,
                            onSelect = { value ->
                                recurrence = value
                                if (value != null && dueAtMillis == null) {
                                    dueAtMillis = defaultDueAt(
                                        java.time.ZoneId.systemDefault(),
                                        defaultDueHour
                                    )
                                }
                            }
                        )
                    }
                    QuickAddAction.REMINDER -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_reminder_label)
                    ) {
                        DueDateControls(
                            dueAtMillis = reminderAtMillis,
                            defaultHour = defaultDueHour,
                            labelRes = R.string.task_reminder_label,
                            onDueChange = { reminderAtMillis = it }
                        )
                    }
                    QuickAddAction.LABELS -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_labels_label)
                    ) {
                        LabelSelectorRow(
                            labels = labelsForWorkspace,
                            selectedIds = selectedLabelIds,
                            onToggle = { id ->
                                selectedLabelIds = if (id in selectedLabelIds) {
                                    selectedLabelIds - id
                                } else {
                                    selectedLabelIds + id
                                }
                            }
                        )
                    }
                    QuickAddAction.DEADLINE -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_deadline_label)
                    ) {
                        DueDateControls(
                            dueAtMillis = deadlineAtMillis,
                            defaultHour = defaultDueHour,
                            labelRes = R.string.task_deadline_label,
                            onDueChange = { deadlineAtMillis = it }
                        )
                    }
                    QuickAddAction.LOCATION -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_location_label)
                    ) {
                        OutlinedTextField(
                            value = locationName,
                            onValueChange = { locationName = it },
                            placeholder = {
                                Text(stringResource(R.string.task_location_placeholder))
                            },
                            isError = !locationValid,
                            supportingText = if (!locationValid) {
                                { Text(stringResource(R.string.task_location_error)) }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    QuickAddAction.ATTACHMENT -> QuickActionCard(
                        icon = quickActionIcon(action),
                        title = stringResource(R.string.task_attachment_label)
                    ) {
                        OutlinedTextField(
                            value = attachmentUrl,
                            onValueChange = { attachmentUrl = it },
                            placeholder = {
                                Text(stringResource(R.string.task_attachment_placeholder))
                            },
                            isError = attachmentUrl.isNotBlank() && !attachmentValid,
                            supportingText = if (attachmentUrl.isNotBlank() && !attachmentValid) {
                                { Text(stringResource(R.string.task_attachment_error)) }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            Button(
                onClick = {
                    onCreate(
                        QuickTaskDraft(
                            workspaceId = selectedWsId,
                            title = title.trim(),
                            notes = notes,
                            priority = priority,
                            assignedToUserId = assignedToUserId,
                            dueAtMillis = dueAtMillis,
                            reminderAtMillis = reminderAtMillis,
                            deadlineAtMillis = deadlineAtMillis,
                            locationName = Validation.validateTaskLocation(locationName).getOrNull(),
                            attachmentUrl = Validation.validateTaskAttachment(attachmentUrl).getOrNull(),
                            labelIds = selectedLabelIds.toList(),
                            recurrence = recurrence
                        )
                    )
                },
                enabled = title.isNotBlank() && locationValid && attachmentValid,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.task_add),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskDetailSheet(
    task: Task,
    labels: List<Label>,
    subtasks: List<Task>,
    defaultDueHour: Int,
    onDismiss: () -> Unit,
    onSave: (TaskEditDraft) -> Unit,
    onAddSubtask: (title: String) -> Unit,
    onToggleSubtask: (subtaskId: String) -> Unit,
    onDeleteSubtask: (subtaskId: String) -> Unit,
    onReorderSubtasks: (List<String>) -> Unit,
    onDelete: () -> Unit
) {
    var title by remember(task.id) { mutableStateOf(task.title) }
    var notes by remember(task.id) { mutableStateOf(task.notes) }
    var priority by remember(task.id) { mutableStateOf(task.priority) }
    var dueAtMillis by remember(task.id) { mutableStateOf(task.dueAtMillis) }
    var reminderAtMillis by remember(task.id) { mutableStateOf(task.reminderAtMillis) }
    var deadlineAtMillis by remember(task.id) { mutableStateOf(task.deadlineAtMillis) }
    var locationName by remember(task.id) { mutableStateOf(task.locationName.orEmpty()) }
    var attachmentUrl by remember(task.id) { mutableStateOf(task.attachmentUrl.orEmpty()) }
    var recurrence by remember(task.id) { mutableStateOf(task.recurrence) }
    var newSubtaskTitle by remember(task.id) { mutableStateOf("") }
    var pendingSubtaskDelete by remember { mutableStateOf<Task?>(null) }
    var selectedLabelIds by remember(task.id) {
        mutableStateOf(
            task.labelIds
                .filter { id -> labels.any { it.id == id } }
                .toSet()
        )
    }
    val subtaskItems = remember(task.id) { mutableStateListOf<Task>() }
    LaunchedEffect(subtasks) {
        subtaskItems.clear()
        subtaskItems.addAll(subtasks)
    }
    val subtaskHeights = remember(task.id) { mutableStateMapOf<String, Int>() }
    var draggingSubtaskId by remember(task.id) { mutableStateOf<String?>(null) }
    var subtaskDragOffset by remember(task.id) { mutableFloatStateOf(0f) }
    val locationValid = Validation.validateTaskLocation(locationName).isSuccess
    val attachmentValid = Validation.validateTaskAttachment(attachmentUrl).isSuccess

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.task_detail_title),
                style = MaterialTheme.typography.titleMedium
            )
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.task_title_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(stringResource(R.string.task_notes_label)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.task_priority_label),
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    TaskPriority.NONE to R.string.task_priority_none,
                    TaskPriority.LOW to R.string.task_priority_low,
                    TaskPriority.MEDIUM to R.string.task_priority_medium,
                    TaskPriority.HIGH to R.string.task_priority_high
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = priority == value,
                        onClick = { priority = value },
                        label = { Text(stringResource(label)) }
                    )
                }
            }
            Text(
                text = stringResource(R.string.task_date_label),
                style = MaterialTheme.typography.titleSmall
            )
            DueDateControls(
                dueAtMillis = dueAtMillis,
                defaultHour = defaultDueHour,
                labelRes = R.string.task_date_label,
                onDueChange = {
                    dueAtMillis = it
                    if (it == null) recurrence = null
                }
            )
            Text(
                text = stringResource(R.string.recurrence_label),
                style = MaterialTheme.typography.titleSmall
            )
            RecurrenceSelectorRow(
                selected = recurrence,
                onSelect = { value ->
                    recurrence = value
                    if (value != null && dueAtMillis == null) {
                        dueAtMillis = defaultDueAt(java.time.ZoneId.systemDefault(), defaultDueHour)
                    }
                }
            )
            Text(
                text = stringResource(R.string.task_reminder_label),
                style = MaterialTheme.typography.titleSmall
            )
            DueDateControls(
                dueAtMillis = reminderAtMillis,
                defaultHour = defaultDueHour,
                labelRes = R.string.task_reminder_label,
                onDueChange = { reminderAtMillis = it }
            )
            Text(
                text = stringResource(R.string.task_deadline_label),
                style = MaterialTheme.typography.titleSmall
            )
            DueDateControls(
                dueAtMillis = deadlineAtMillis,
                defaultHour = defaultDueHour,
                labelRes = R.string.task_deadline_label,
                onDueChange = { deadlineAtMillis = it }
            )
            OutlinedTextField(
                value = locationName,
                onValueChange = { locationName = it },
                label = { Text(stringResource(R.string.task_location_label)) },
                isError = !locationValid,
                supportingText = if (!locationValid) {
                    { Text(stringResource(R.string.task_location_error)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = attachmentUrl,
                onValueChange = { attachmentUrl = it },
                label = { Text(stringResource(R.string.task_attachment_label)) },
                isError = attachmentUrl.isNotBlank() && !attachmentValid,
                supportingText = if (attachmentUrl.isNotBlank() && !attachmentValid) {
                    { Text(stringResource(R.string.task_attachment_error)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.task_labels_label),
                style = MaterialTheme.typography.titleSmall
            )
            LabelSelectorRow(
                labels = labels,
                selectedIds = selectedLabelIds,
                onToggle = { id ->
                    selectedLabelIds = if (id in selectedLabelIds) {
                        selectedLabelIds - id
                    } else {
                        selectedLabelIds + id
                    }
                }
            )
            Text(
                text = stringResource(R.string.task_subtasks_label),
                style = MaterialTheme.typography.titleSmall
            )
            if (subtaskItems.isEmpty()) {
                Text(
                    text = stringResource(R.string.task_subtasks_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                subtaskItems.forEach { subtask ->
                    val done = subtask.status == TaskStatus.COMPLETED
                    val isDragging = draggingSubtaskId == subtask.id
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { subtaskHeights[subtask.id] = it.height }
                            .graphicsLayer {
                                translationY = if (isDragging) subtaskDragOffset else 0f
                            }
                            .zIndex(if (isDragging) 1f else 0f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = done,
                                onCheckedChange = { onToggleSubtask(subtask.id) }
                            )
                            Text(
                                text = subtask.title,
                                style = MaterialTheme.typography.bodyMedium,
                                textDecoration = if (done) {
                                    TextDecoration.LineThrough
                                } else {
                                    TextDecoration.None
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (subtaskItems.size > 1) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .pointerInput(subtask.id, subtaskItems.size) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    draggingSubtaskId = subtask.id
                                                    subtaskDragOffset = 0f
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    subtaskDragOffset += amount.y
                                                    val currentIndex = subtaskItems
                                                        .indexOfFirst { it.id == subtask.id }
                                                    if (currentIndex != -1) {
                                                        val height = (subtaskHeights[subtask.id] ?: 1)
                                                            .toFloat()
                                                            .coerceAtLeast(1f)
                                                        if (
                                                            subtaskDragOffset > height / 2 &&
                                                            currentIndex < subtaskItems.lastIndex
                                                        ) {
                                                            val moved = subtaskItems
                                                                .removeAt(currentIndex)
                                                            subtaskItems.add(currentIndex + 1, moved)
                                                            subtaskDragOffset -= height
                                                        } else if (
                                                            subtaskDragOffset < -height / 2 &&
                                                            currentIndex > 0
                                                        ) {
                                                            val moved = subtaskItems
                                                                .removeAt(currentIndex)
                                                            subtaskItems.add(currentIndex - 1, moved)
                                                            subtaskDragOffset += height
                                                        }
                                                    }
                                                },
                                                onDragEnd = {
                                                    draggingSubtaskId = null
                                                    subtaskDragOffset = 0f
                                                    onReorderSubtasks(
                                                        subtaskItems.map { it.id }
                                                    )
                                                },
                                                onDragCancel = {
                                                    draggingSubtaskId = null
                                                    subtaskDragOffset = 0f
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DragHandle,
                                        contentDescription = stringResource(
                                            R.string.task_subtask_reorder_cd
                                        ),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(onClick = { pendingSubtaskDelete = subtask }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(
                                        R.string.task_subtask_delete_cd
                                    )
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newSubtaskTitle,
                    onValueChange = { newSubtaskTitle = it },
                    label = { Text(stringResource(R.string.task_subtask_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        if (newSubtaskTitle.isNotBlank()) {
                            onAddSubtask(newSubtaskTitle.trim())
                            newSubtaskTitle = ""
                        }
                    },
                    enabled = newSubtaskTitle.isNotBlank()
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.task_subtask_add)
                    )
                }
            }
            Button(
                onClick = {
                    onSave(
                        TaskEditDraft(
                            title = title.trim(),
                            notes = notes,
                            priority = priority,
                            dueAtMillis = dueAtMillis,
                            reminderAtMillis = reminderAtMillis,
                            deadlineAtMillis = deadlineAtMillis,
                            locationName = Validation.validateTaskLocation(locationName).getOrNull(),
                            attachmentUrl = Validation.validateTaskAttachment(attachmentUrl).getOrNull(),
                            labelIds = selectedLabelIds.toList(),
                            recurrence = recurrence
                        )
                    )
                },
                enabled = title.isNotBlank() && locationValid && attachmentValid,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.task_save))
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.task_delete),
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    pendingSubtaskDelete?.let { subtask ->
        AlertDialog(
            onDismissRequest = { pendingSubtaskDelete = null },
            title = { Text(stringResource(R.string.task_subtask_delete_title)) },
            text = { Text(stringResource(R.string.task_subtask_delete_body, subtask.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSubtask(subtask.id)
                        pendingSubtaskDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.task_subtask_delete_action),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSubtaskDelete = null }) {
                    Text(stringResource(R.string.task_due_cancel))
                }
            }
        )
    }
}

/** Default hour when a date is picked without choosing a time. */
