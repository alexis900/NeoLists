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
import io.alexis900.neolists.core.designsystem.components.AvatarInitialsBadge
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.designsystem.components.WorkspaceSwitcherRow
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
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

enum class TaskView { TODAY, UPCOMING, ALL }

data class TasksUiState(
    val workspaces: List<Workspace> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val tasks: List<Task> = emptyList(),
    val membersByWorkspace: Map<String, List<WorkspaceMember>> = emptyMap(),
    val showCompleted: Boolean = false,
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val view: TaskView = TaskView.ALL,
    val searchQuery: String = "",
    val priorityFilter: TaskPriority? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TasksViewModel @Inject constructor(
    private val workspaceRepository: WorkspaceRepository,
    private val taskRepository: TaskRepository,
    private val syncRepository: SyncRepository
) : ViewModel() {
    private val selectedWorkspaceId = MutableStateFlow<String?>(null)
    private val showCompleted = MutableStateFlow(false)
    private val view = MutableStateFlow(TaskView.ALL)
    private val searchQuery = MutableStateFlow("")
    private val priorityFilter = MutableStateFlow<TaskPriority?>(null)

    private val tasksFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        taskRepository.observeTasks(wsId)
    }

    private val membersFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        if (wsId != null) {
            workspaceRepository.observeMembers(wsId).combine(flowOf(wsId)) { m, id -> mapOf(id to m) }
        } else {
            flowOf(emptyMap())
        }
    }

    val uiState: StateFlow<TasksUiState> = combine(
        workspaceRepository.observeWorkspaces(),
        selectedWorkspaceId,
        tasksFlow,
        membersFlow,
        showCompleted,
        syncRepository.syncSummaryFlow,
        view,
        searchQuery,
        priorityFilter
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val workspaces = values[0] as List<Workspace>
        val selWs = values[1] as String?
        @Suppress("UNCHECKED_CAST")
        val allTasks = values[2] as List<Task>
        @Suppress("UNCHECKED_CAST")
        val members = values[3] as Map<String, List<WorkspaceMember>>
        val completed = values[4] as Boolean
        val syncSummary = values[5] as SyncSummary
        val currentView = values[6] as TaskView
        val query = values[7] as String
        val priority = values[8] as TaskPriority?

        val zone = ZoneId.systemDefault()
        val endOfToday = LocalDate.now(zone)
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val scoped = if (selWs == null) {
            allTasks
        } else {
            allTasks.filter { it.workspaceId == selWs }
        }
        val byView = when (currentView) {
            TaskView.TODAY -> scoped
                .filter { task ->
                    val due = task.dueAtMillis
                    task.status == TaskStatus.OPEN && due != null && due < endOfToday
                }
                .sortedBy { it.dueAtMillis }
            TaskView.UPCOMING -> scoped
                .filter { task ->
                    val due = task.dueAtMillis
                    task.status == TaskStatus.OPEN && due != null && due >= endOfToday
                }
                .sortedBy { it.dueAtMillis }
            TaskView.ALL -> if (completed) {
                scoped
            } else {
                scoped.filter { it.status == TaskStatus.OPEN }
            }
        }
        val bySearch = if (query.isBlank()) {
            byView
        } else {
            byView.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.notes.contains(query, ignoreCase = true)
            }
        }
        val filtered = if (priority == null) {
            bySearch
        } else {
            bySearch.filter { it.priority == priority }
        }
        TasksUiState(
            workspaces = workspaces,
            selectedWorkspaceId = selWs,
            tasks = filtered,
            membersByWorkspace = members,
            showCompleted = completed,
            syncSummary = syncSummary,
            view = currentView,
            searchQuery = query,
            priorityFilter = priority
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUiState())

    fun selectView(value: TaskView) {
        view.value = value
    }

    fun setSearchQuery(value: String) {
        searchQuery.value = value
    }

    fun setPriorityFilter(value: TaskPriority?) {
        priorityFilter.value = value
    }

    fun selectWorkspace(workspaceId: String?) {
        selectedWorkspaceId.value = workspaceId
    }

    fun toggleShowCompleted() {
        showCompleted.value = !showCompleted.value
    }

    fun createTask(
        workspaceId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?
    ) {
        viewModelScope.launch {
            taskRepository.createTask(
                workspaceId = workspaceId,
                title = title,
                notes = notes,
                priority = priority,
                dueAtMillis = dueAtMillis
            )
        }
    }

    fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?
    ) {
        viewModelScope.launch {
            taskRepository.updateTask(taskId, title, notes, priority, dueAtMillis, assignedToUserId)
        }
    }

    fun toggleCompleted(taskId: String) {
        viewModelScope.launch { taskRepository.toggleTaskCompleted(taskId) }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch { taskRepository.deleteTask(taskId) }
    }

    fun triggerSync() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }
}

@Composable
private fun taskViewLabel(view: TaskView): String = when (view) {
    TaskView.TODAY -> stringResource(R.string.tasks_view_today)
    TaskView.UPCOMING -> stringResource(R.string.tasks_view_upcoming)
    TaskView.ALL -> stringResource(R.string.tasks_view_all)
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
    viewModel: TasksViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateSheet by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Task?>(null) }
    var detailTask by remember { mutableStateOf<Task?>(null) }
    var showPriorityMenu by remember { mutableStateOf(false) }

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

    val wsMap = remember(state.workspaces) { state.workspaces.associateBy { it.id } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tasks_title)) },
                actions = {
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
                FloatingActionButton(onClick = { showCreateSheet = true }) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.tasks_new_task_cd)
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
            }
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
            WorkspaceSwitcherRow(
                workspaces = state.workspaces,
                selectedWorkspaceId = state.selectedWorkspaceId,
                onSelectWorkspace = viewModel::selectWorkspace
            )
            if (state.view == TaskView.ALL) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !state.showCompleted,
                        onClick = { if (state.showCompleted) viewModel.toggleShowCompleted() },
                        label = { Text(stringResource(R.string.tasks_filter_open)) }
                    )
                    FilterChip(
                        selected = state.showCompleted,
                        onClick = { if (!state.showCompleted) viewModel.toggleShowCompleted() },
                        label = { Text(stringResource(R.string.tasks_filter_completed)) }
                    )
                }
            }

            if (state.tasks.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(
                            when {
                                state.searchQuery.isNotBlank() -> R.string.tasks_empty_search
                                state.view == TaskView.TODAY -> R.string.tasks_empty_today
                                state.view == TaskView.UPCOMING -> R.string.tasks_empty_upcoming
                                else -> R.string.tasks_empty
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.tasks, key = { it.id }) { task ->
                        val ws = wsMap[task.workspaceId]
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value == SwipeToDismissBoxValue.EndToStart) {
                                    pendingDelete = task
                                }
                                false
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = false,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(MaterialTheme.colorScheme.errorContainer)
                                        .padding(horizontal = 20.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        ) {
                            TaskCard(
                                task = task,
                                workspace = ws,
                                assigneeName = state.membersByWorkspace[task.workspaceId]
                                    ?.firstOrNull { it.userId == task.assignedToUserId }
                                    ?.displayName,
                                onToggle = { viewModel.toggleCompleted(task.id) },
                                onOpen = { detailTask = task }
                            )
                        }
                    }
                }
            }
        }
    }

    detailTask?.let { task ->
        TaskDetailSheet(
            task = task,
            onDismiss = { detailTask = null },
            onSave = { title, notes, priority, dueAtMillis ->
                viewModel.updateTask(
                    taskId = task.id,
                    title = title,
                    notes = notes,
                    priority = priority,
                    dueAtMillis = dueAtMillis,
                    assignedToUserId = task.assignedToUserId
                )
                detailTask = null
            },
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
            initialWorkspaceId = defaultWs,
            onDismiss = { showCreateSheet = false },
            onCreate = { wsId, title, notes, priority, dueAt ->
                if (dueAt != null) requestNotificationsIfNeeded()
                viewModel.createTask(wsId, title, notes, priority, dueAt)
                showCreateSheet = false
            }
        )
    }
}

@Composable
private fun TaskCard(
    task: Task,
    workspace: Workspace?,
    assigneeName: String?,
    onToggle: () -> Unit,
    onOpen: () -> Unit
) {
    val completed = task.status == TaskStatus.COMPLETED
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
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
                    if (task.localSyncState != LocalSyncState.SYNCED) {
                        Text(
                            text = stringResource(R.string.tasks_pending_sync),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            if (assigneeName != null) {
                AvatarInitialsBadge(displayName = assigneeName)
                Spacer(Modifier.width(4.dp))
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
private fun DueDateControls(
    dueAtMillis: Long?,
    onDueChange: (Long?) -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()) }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    val currentHour = dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(zone).hour } ?: DUE_HOUR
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
                } ?: stringResource(R.string.task_due_label)
            )
        }
        OutlinedButton(
            onClick = { showTimePicker = true },
            modifier = Modifier.weight(1f)
        ) {
            Text(
                dueAtMillis?.let {
                    Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(timeFormatter)
                } ?: String.format(Locale.getDefault(), "%02d:%02d", DUE_HOUR, 0)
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
    val status = DueDates.status(dueAtMillis, System.currentTimeMillis(), zone)
    val dateText = remember(dueAtMillis, zone) {
        Instant.ofEpochMilli(dueAtMillis)
            .atZone(zone)
            .toLocalDate()
            .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }
    val timeText = remember(dueAtMillis, zone) {
        Instant.ofEpochMilli(dueAtMillis)
            .atZone(zone)
            .toLocalTime()
            .format(DateTimeFormatter.ofPattern("HH:mm"))
    }
    val (text, emphasize) = when (status) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickCreateTaskSheet(
    workspaces: List<Workspace>,
    initialWorkspaceId: String,
    onDismiss: () -> Unit,
    onCreate: (workspaceId: String, title: String, notes: String, priority: TaskPriority, dueAtMillis: Long?) -> Unit
) {
    var selectedWsId by remember { mutableStateOf(initialWorkspaceId) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var dueAtMillis by remember { mutableStateOf<Long?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(R.string.task_new),
                style = MaterialTheme.typography.titleMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                workspaces.forEach { ws ->
                    FilterChip(
                        selected = ws.id == selectedWsId,
                        onClick = { selectedWsId = ws.id },
                        label = { Text(ws.name) }
                    )
                }
            }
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
                modifier = Modifier.fillMaxWidth()
            )
            DueDateControls(
                dueAtMillis = dueAtMillis,
                onDueChange = { dueAtMillis = it }
            )
            Button(
                onClick = { onCreate(selectedWsId, title, notes, TaskPriority.NONE, dueAtMillis) },
                enabled = title.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.task_add))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskDetailSheet(
    task: Task,
    onDismiss: () -> Unit,
    onSave: (title: String, notes: String, priority: TaskPriority, dueAtMillis: Long?) -> Unit,
    onDelete: () -> Unit
) {
    var title by remember(task.id) { mutableStateOf(task.title) }
    var notes by remember(task.id) { mutableStateOf(task.notes) }
    var priority by remember(task.id) { mutableStateOf(task.priority) }
    var dueAtMillis by remember(task.id) { mutableStateOf(task.dueAtMillis) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            DueDateControls(
                dueAtMillis = dueAtMillis,
                onDueChange = { dueAtMillis = it }
            )
            Button(
                onClick = { onSave(title, notes, priority, dueAtMillis) },
                enabled = title.isNotBlank(),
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
}

/** Default hour when a date is picked without choosing a time. */
private const val DUE_HOUR = 9

/** Converts a stored instant to the UTC midnight millis that Material's DatePicker expects. */
private fun dueAtToPickerMillis(dueAtMillis: Long, zone: ZoneId): Long =
    Instant.ofEpochMilli(dueAtMillis)
        .atZone(zone)
        .toLocalDate()
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()

/** Converts the DatePicker's UTC-midnight selection to the chosen local time. */
private fun pickerDateToLocalTime(pickerMillis: Long, hour: Int, minute: Int, zone: ZoneId): Long {
    val date = Instant.ofEpochMilli(pickerMillis).atZone(ZoneOffset.UTC).toLocalDate()
    return date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}

/** Applies an hour and minute to the current due date, or to today. */
private fun applyDueTime(dueAtMillis: Long?, hour: Int, minute: Int, zone: ZoneId): Long {
    val date = dueAtMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        ?: LocalDate.now(zone)
    return date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}
