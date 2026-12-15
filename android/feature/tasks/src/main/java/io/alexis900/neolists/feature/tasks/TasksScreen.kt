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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Label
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.components.NeoEmptyState
import io.alexis900.neolists.core.designsystem.components.neoFabPosition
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
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@Composable
private fun taskViewLabel(view: TaskView): String = when (view) {
    TaskView.INBOX -> stringResource(R.string.tasks_view_inbox)
    TaskView.TODAY -> stringResource(R.string.tasks_view_today)
    TaskView.UPCOMING -> stringResource(R.string.tasks_view_upcoming)
    TaskView.ALL -> stringResource(R.string.tasks_view_all)
    TaskView.CALENDAR -> stringResource(R.string.tasks_view_calendar)
}

@Composable
private fun priorityFilterLabel(priority: TaskPriority?): String = when (priority) {
    null -> stringResource(R.string.tasks_priority_any)
    TaskPriority.HIGH -> stringResource(R.string.task_priority_high)
    TaskPriority.MEDIUM -> stringResource(R.string.task_priority_medium)
    TaskPriority.LOW -> stringResource(R.string.task_priority_low)
    TaskPriority.NONE -> stringResource(R.string.task_priority_none)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    quickAddRequest: Int = 0,
    fabPosition: String = "right",
    viewModel: TasksViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateSheet by remember { mutableStateOf(false) }
    var consumedQuickAdd by rememberSaveable { mutableIntStateOf(0) }
    var pendingDelete by remember { mutableStateOf<Task?>(null) }
    var detailTask by remember { mutableStateOf<Task?>(null) }
    var showPriorityMenu by remember { mutableStateOf(false) }
    var showLabelMenu by remember { mutableStateOf(false) }
    var showLabelManager by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val requestNotificationsIfNeeded = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(quickAddRequest, state.workspaces) {
        if (quickAddRequest > consumedQuickAdd && state.workspaces.isNotEmpty()) {
            showCreateSheet = true
            consumedQuickAdd = quickAddRequest
        }
    }

    val wsMap = remember(state.workspaces) { state.workspaces.associateBy { it.id } }
    val canReorder = state.selectedWorkspaceId != null &&
        (state.view == TaskView.INBOX || state.view == TaskView.ALL) &&
        state.statusFilter == TaskStatusFilter.OPEN &&
        state.searchQuery.isBlank() &&
        state.priorityFilter == null &&
        state.labelFilter == null

    val cleanInboxEmpty = state.view == TaskView.INBOX &&
        state.tasks.isEmpty() &&
        state.searchQuery.isBlank() &&
        state.priorityFilter == null &&
        state.labelFilter == null

    Scaffold(
        floatingActionButtonPosition = neoFabPosition(fabPosition),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(
                            if (state.view == TaskView.INBOX) {
                                R.string.tasks_title_inbox
                            } else {
                                R.string.tasks_title
                            }
                        ),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { showLabelManager = true }) {
                        Icon(
                            Icons.Rounded.Label,
                            contentDescription = stringResource(R.string.labels_manage)
                        )
                    }
                    IconButton(onClick = { showTrash = true }) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.tasks_trash)
                        )
                    }
                    SyncStatusPill(
                        summary = state.syncSummary,
                        onClick = viewModel::triggerSync,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        },
        floatingActionButton = {
            if (state.workspaces.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showCreateSheet = true },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.size(62.dp)
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.tasks_new_task_cd),
                        modifier = Modifier.size(30.dp)
                    )
                }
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
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TaskView.entries.forEach { value ->
                    FilterChip(
                        selected = state.view == value,
                        onClick = { viewModel.selectView(value) },
                        label = { Text(taskViewLabel(value)) }
                    )
                }
                if (state.view != TaskView.CALENDAR) {
                Box {
                    FilterChip(
                        selected = state.priorityFilter != null,
                        onClick = { showPriorityMenu = true },
                        label = {
                            Text(
                                if (state.priorityFilter == null) {
                                    stringResource(R.string.tasks_priority_filter)
                                } else {
                                    priorityFilterLabel(state.priorityFilter)
                                }
                            )
                        }
                    )
                    DropdownMenu(
                        expanded = showPriorityMenu,
                        onDismissRequest = { showPriorityMenu = false }
                    ) {
                        listOf(
                            null to R.string.tasks_priority_any,
                            TaskPriority.HIGH to R.string.task_priority_high,
                            TaskPriority.MEDIUM to R.string.task_priority_medium,
                            TaskPriority.LOW to R.string.task_priority_low,
                            TaskPriority.NONE to R.string.task_priority_none
                        ).forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(stringResource(label)) },
                                onClick = {
                                    viewModel.setPriorityFilter(value)
                                    showPriorityMenu = false
                                }
                            )
                        }
                    }
                }
                Box {
                    FilterChip(
                        selected = state.labelFilter != null,
                        onClick = { showLabelMenu = true },
                        label = {
                            Text(
                                state.labelFilter
                                    ?.let { id -> state.labels.firstOrNull { it.id == id }?.name }
                                    ?: stringResource(R.string.labels_filter)
                            )
                        }
                    )
                    DropdownMenu(
                        expanded = showLabelMenu,
                        onDismissRequest = { showLabelMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.labels_any)) },
                            onClick = {
                                viewModel.setLabelFilter(null)
                                showLabelMenu = false
                            }
                        )
                        state.labels.forEach { label ->
                            DropdownMenuItem(
                                text = { Text(label.name) },
                                onClick = {
                                    viewModel.setLabelFilter(label.id)
                                    showLabelMenu = false
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.labels_manage)) },
                            onClick = {
                                showLabelMenu = false
                                showLabelManager = true
                            }
                        )
                    }
                }
                }
            }
            if (state.view != TaskView.CALENDAR && !cleanInboxEmpty) {
                TextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text(stringResource(R.string.tasks_search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setSearchQuery("") }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.tasks_search_clear)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    )
                )
            }
            if (!cleanInboxEmpty) {
                WorkspaceSwitcherRow(
                    workspaces = state.workspaces,
                    selectedWorkspaceId = state.selectedWorkspaceId,
                    onSelectWorkspace = viewModel::selectWorkspace
                )
            }
            if (state.view == TaskView.ALL) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        TaskStatusFilter.OPEN to R.string.tasks_filter_open,
                        TaskStatusFilter.COMPLETED to R.string.tasks_filter_completed,
                        TaskStatusFilter.ALL to R.string.tasks_filter_all
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = state.statusFilter == value,
                            onClick = { viewModel.setStatusFilter(value) },
                            label = { Text(stringResource(label)) }
                        )
                    }
                }
            }

            if (state.view == TaskView.CALENDAR) {
                CalendarView(
                    month = state.visibleMonth,
                    tasks = state.calendarTasks,
                    workspaces = state.workspaces,
                    labels = state.labels,
                    membersByWorkspace = state.membersByWorkspace,
                    subtasksByParent = state.subtasksByParent,
                    weekStart = state.weekStart,
                    onPreviousMonth = viewModel::previousMonth,
                    onNextMonth = viewModel::nextMonth,
                    onToday = viewModel::goToToday,
                    onToggle = viewModel::toggleCompleted,
                    onOpen = { detailTask = it }
                )
            } else if (state.tasks.isEmpty()) {
                val (titleRes, bodyRes) = when {
                    state.searchQuery.isNotBlank() ->
                        R.string.tasks_empty_search to R.string.tasks_empty_search_body
                    state.view == TaskView.INBOX ->
                        R.string.tasks_inbox_empty_title to R.string.tasks_inbox_empty_body
                    state.view == TaskView.TODAY ->
                        R.string.tasks_empty_today to R.string.tasks_empty_today_body
                    state.view == TaskView.UPCOMING ->
                        R.string.tasks_empty_upcoming to R.string.tasks_empty_upcoming_body
                    state.statusFilter == TaskStatusFilter.COMPLETED ->
                        R.string.tasks_empty_completed to R.string.tasks_empty_completed_body
                    else ->
                        R.string.tasks_empty_all_title to R.string.tasks_empty
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    NeoEmptyState(
                        title = stringResource(titleRes),
                        body = stringResource(bodyRes)
                    )
                }
            } else {
                TaskList(
                    tasks = state.tasks,
                    workspaces = wsMap,
                    labels = state.labels,
                    membersByWorkspace = state.membersByWorkspace,
                    subtasksByParent = state.subtasksByParent,
                    reorderEnabled = canReorder,
                    hasMoreCompleted = state.hasMoreCompleted,
                    showLoadMore = state.view == TaskView.ALL &&
                        state.statusFilter != TaskStatusFilter.OPEN,
                    onToggle = viewModel::toggleCompleted,
                    onOpen = { detailTask = it },
                    onDeleteRequest = { pendingDelete = it },
                    onLoadMore = viewModel::loadMoreCompleted,
                    onReorder = viewModel::reorderTasks
                )
            }
        }
    }

    detailTask?.let { task ->
        TaskDetailSheet(
            task = task,
            labels = state.labels.filter { it.workspaceId == task.workspaceId },
            subtasks = state.subtasksByParent[task.id].orEmpty(),
            defaultDueHour = state.defaultDueHour,
            onDismiss = { detailTask = null },
            onSave = { draft ->
                viewModel.updateTask(
                    taskId = task.id,
                    title = draft.title,
                    notes = draft.notes,
                    priority = draft.priority,
                    dueAtMillis = draft.dueAtMillis,
                    assignedToUserId = task.assignedToUserId,
                    labelIds = draft.labelIds,
                    recurrence = draft.recurrence,
                    deadlineAtMillis = draft.deadlineAtMillis,
                    reminderAtMillis = draft.reminderAtMillis,
                    locationName = draft.locationName,
                    attachmentUrl = draft.attachmentUrl
                )
                detailTask = null
            },
            onAddSubtask = { title ->
                viewModel.createSubtask(task.id, task.workspaceId, title)
            },
            onToggleSubtask = { subtaskId -> viewModel.toggleCompleted(subtaskId) },
            onDeleteSubtask = { subtaskId -> viewModel.deleteTask(subtaskId) },
            onReorderSubtasks = viewModel::reorderTasks,
            onDelete = {
                detailTask = null
                pendingDelete = task
            }
        )
    }

    pendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.tasks_delete_confirm_title)) },
            text = { Text(stringResource(R.string.tasks_delete_confirm_body, task.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteTask(task.id)
                        pendingDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.tasks_delete_confirm_action),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.task_due_cancel))
                }
            }
        )
    }

    if (showCreateSheet && state.workspaces.isNotEmpty()) {
        val defaultWs = state.selectedWorkspaceId ?: state.workspaces.first().id
        QuickCreateTaskSheet(
            workspaces = state.workspaces,
            allLabels = state.allLabels,
            membersByWorkspace = state.membersByWorkspace,
            quickAddActions = state.quickAddActions,
            initialWorkspaceId = defaultWs,
            defaultDueHour = state.defaultDueHour,
            dayStartHour = state.dayStartHour,
            onDismiss = { showCreateSheet = false },
            onCreate = { draft ->
                if (draft.dueAtMillis != null || draft.reminderAtMillis != null) {
                    requestNotificationsIfNeeded()
                }
                viewModel.createTask(
                    workspaceId = draft.workspaceId,
                    title = draft.title,
                    notes = draft.notes,
                    priority = draft.priority,
                    dueAtMillis = draft.dueAtMillis,
                    assignedToUserId = draft.assignedToUserId,
                    labelIds = draft.labelIds,
                    recurrence = draft.recurrence,
                    deadlineAtMillis = draft.deadlineAtMillis,
                    reminderAtMillis = draft.reminderAtMillis,
                    locationName = draft.locationName,
                    attachmentUrl = draft.attachmentUrl
                )
                showCreateSheet = false
            }
        )
    }

    if (showTrash) {
        TrashDialog(
            tasks = state.deletedTasks,
            workspaces = state.workspaces,
            onDismiss = { showTrash = false },
            onRestore = viewModel::restoreTask
        )
    }

    if (showLabelManager) {
        LabelManagerSheet(
            labels = state.allLabels,
            workspaces = state.workspaces,
            initialWorkspaceId = state.selectedWorkspaceId,
            onDismiss = { showLabelManager = false },
            onCreate = { workspaceId, name, colorKey ->
                viewModel.createLabel(workspaceId, name, colorKey)
            },
            onUpdate = { labelId, name, colorKey -> viewModel.updateLabel(labelId, name, colorKey) },
            onDelete = { labelId -> viewModel.deleteLabel(labelId) }
        )
    }
}
