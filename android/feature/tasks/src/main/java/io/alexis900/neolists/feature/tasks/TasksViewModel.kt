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
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.designsystem.components.WorkspaceSwitcherRow
import io.alexis900.neolists.core.domain.LabelRepository
import io.alexis900.neolists.core.domain.SettingsRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.LocalSyncState
import io.alexis900.neolists.core.model.QuickAddActionPreference
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.WeekStart
import io.alexis900.neolists.core.model.DueDateStatus
import io.alexis900.neolists.core.model.DueDates
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskRecurrence
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

enum class TaskView { INBOX, TODAY, UPCOMING, ALL, CALENDAR }

enum class TaskStatusFilter { OPEN, COMPLETED, ALL }

data class TasksUiState(
    val workspaces: List<Workspace> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val tasks: List<Task> = emptyList(),
    val membersByWorkspace: Map<String, List<WorkspaceMember>> = emptyMap(),
    val deletedTasks: List<Task> = emptyList(),
    val statusFilter: TaskStatusFilter = TaskStatusFilter.OPEN,
    val syncSummary: SyncSummary = SyncSummary.Synced,
    val view: TaskView = TaskView.INBOX,
    val searchQuery: String = "",
    val priorityFilter: TaskPriority? = null,
    val labels: List<Label> = emptyList(),
    val allLabels: List<Label> = emptyList(),
    val labelFilter: String? = null,
    val subtasksByParent: Map<String, List<Task>> = emptyMap(),
    val hasMoreCompleted: Boolean = false,
    val visibleMonth: YearMonth = YearMonth.now(),
    val calendarTasks: List<Task> = emptyList(),
    val defaultDueHour: Int = 9,
    val weekStart: WeekStart = WeekStart.MONDAY,
    val dayStartHour: Int = 0,
    val quickAddActions: List<QuickAddActionPreference> =
        io.alexis900.neolists.core.model.QuickAddConfig.defaults
)

private const val COMPLETED_PAGE_SIZE = 30

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TasksViewModel @Inject constructor(
    private val workspaceRepository: WorkspaceRepository,
    private val taskRepository: TaskRepository,
    private val labelRepository: LabelRepository,
    private val settingsRepository: SettingsRepository,
    private val syncRepository: SyncRepository
) : ViewModel() {
    private val selectedWorkspaceId = MutableStateFlow<String?>(null)
    private val statusFilter = MutableStateFlow(TaskStatusFilter.OPEN)
    private val view = MutableStateFlow(TaskView.INBOX)
    private val searchQuery = MutableStateFlow("")
    private val priorityFilter = MutableStateFlow<TaskPriority?>(null)
    private val labelFilter = MutableStateFlow<String?>(null)
    private val visibleMonth = MutableStateFlow(YearMonth.now())

    init {
        viewModelScope.launch {
            view.value = settingsRepository.defaultTaskViewFlow.first().toTaskView()
        }
        viewModelScope.launch {
            workspaceRepository.observeWorkspaces().collect { workspaces ->
                val current = selectedWorkspaceId.value
                if (current != null && workspaces.none { it.id == current }) {
                    selectedWorkspaceId.value = null
                }
            }
        }
    }

    private val completedLimit = MutableStateFlow(COMPLETED_PAGE_SIZE)

    private val openTasksFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        taskRepository.observeOpenTasks(wsId)
    }

    private val completedTasksFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        completedLimit.flatMapLatest { limit ->
            taskRepository.observeCompletedTasks(wsId, limit)
        }
    }

    private val subtasksFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        taskRepository.observeSubtasks(wsId)
    }

    private val deletedTasksFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        taskRepository.observeDeletedTasks(wsId)
    }

    private val calendarTasksFlow =
        combine(selectedWorkspaceId, visibleMonth) { wsId, month -> wsId to month }
            .flatMapLatest { (wsId, month) ->
                val zone = ZoneId.systemDefault()
                val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val end = month.plusMonths(1).atDay(1).atStartOfDay(zone)
                    .toInstant().toEpochMilli()
                taskRepository.observeTasksDueBetween(wsId, start, end)
            }

    private val labelsFlow = selectedWorkspaceId.flatMapLatest { wsId ->
        labelRepository.observeLabels(wsId)
    }

    private val allLabelsFlow = labelRepository.observeLabels(null)

    private val membersFlow = workspaceRepository.observeAllMembers()
        .map { members -> members.groupBy { it.workspaceId } }

    val uiState: StateFlow<TasksUiState> = combine(
        workspaceRepository.observeWorkspaces(),
        selectedWorkspaceId,
        openTasksFlow,
        completedTasksFlow,
        subtasksFlow,
        membersFlow,
        statusFilter,
        syncRepository.syncSummaryFlow,
        view,
        searchQuery,
        priorityFilter,
        labelsFlow,
        labelFilter,
        allLabelsFlow,
        completedLimit,
        calendarTasksFlow,
        visibleMonth,
        settingsRepository.defaultDueHourFlow,
        settingsRepository.weekStartFlow,
        deletedTasksFlow,
        settingsRepository.dayStartHourFlow,
        settingsRepository.quickAddActionsFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val workspaces = values[0] as List<Workspace>
        val selWs = values[1] as String?
        @Suppress("UNCHECKED_CAST")
        val openTasks = values[2] as List<Task>
        @Suppress("UNCHECKED_CAST")
        val completedTasks = values[3] as List<Task>
        @Suppress("UNCHECKED_CAST")
        val subtasks = values[4] as List<Task>
        @Suppress("UNCHECKED_CAST")
        val members = values[5] as Map<String, List<WorkspaceMember>>
        val statusFilterValue = values[6] as TaskStatusFilter
        val syncSummary = values[7] as SyncSummary
        val currentView = values[8] as TaskView
        val query = values[9] as String
        val priority = values[10] as TaskPriority?
        @Suppress("UNCHECKED_CAST")
        val labels = values[11] as List<Label>
        val labelFilterId = values[12] as String?
        @Suppress("UNCHECKED_CAST")
        val allLabels = values[13] as List<Label>
        val limit = values[14] as Int
        @Suppress("UNCHECKED_CAST")
        val calendarTasks = values[15] as List<Task>
        val visibleMonthValue = values[16] as YearMonth
        val defaultDueHour = values[17] as Int
        val weekStart = values[18] as WeekStart
        @Suppress("UNCHECKED_CAST")
        val deletedTasks = values[19] as List<Task>
        val dayStartHour = values[20] as Int
        @Suppress("UNCHECKED_CAST")
        val quickAddActions = values[21] as List<QuickAddActionPreference>

        val zone = ZoneId.systemDefault()
        val logicalToday = io.alexis900.neolists.core.model.DayBoundary.today(
            java.time.LocalDateTime.now(zone),
            dayStartHour
        )
        val endOfToday = logicalToday
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val openTopLevel = openTasks.filter { it.parentTaskId == null }
        val completedTopLevel = completedTasks.filter { it.parentTaskId == null }
        val subtasksByParent = subtasks
            .filter { it.parentTaskId != null }
            .groupBy { it.parentTaskId!! }
        val byView = when (currentView) {
            TaskView.INBOX -> openTopLevel
            TaskView.TODAY -> openTopLevel
                .filter { task ->
                    val due = task.dueAtMillis
                    task.status == TaskStatus.OPEN && due != null && due < endOfToday
                }
                .sortedBy { it.dueAtMillis }
            TaskView.UPCOMING -> openTopLevel
                .filter { task ->
                    val due = task.dueAtMillis
                    task.status == TaskStatus.OPEN && due != null && due >= endOfToday
                }
                .sortedBy { it.dueAtMillis }
            TaskView.ALL -> when (statusFilterValue) {
                TaskStatusFilter.OPEN -> openTopLevel
                TaskStatusFilter.COMPLETED -> completedTopLevel
                TaskStatusFilter.ALL -> openTopLevel + completedTopLevel
            }
            TaskView.CALENDAR -> emptyList()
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
        val byLabel = if (labelFilterId == null) {
            filtered
        } else {
            filtered.filter { it.labelIds.contains(labelFilterId) }
        }
        TasksUiState(
            workspaces = workspaces,
            selectedWorkspaceId = selWs,
            tasks = byLabel,
            membersByWorkspace = members,
            deletedTasks = deletedTasks,
            statusFilter = statusFilterValue,
            syncSummary = syncSummary,
            view = currentView,
            searchQuery = query,
            priorityFilter = priority,
            labels = labels,
            allLabels = allLabels,
            labelFilter = labelFilterId,
            subtasksByParent = subtasksByParent,
            hasMoreCompleted = completedTasks.size >= limit,
            visibleMonth = visibleMonthValue,
            calendarTasks = calendarTasks,
            defaultDueHour = defaultDueHour,
            weekStart = weekStart,
            dayStartHour = dayStartHour,
            quickAddActions = quickAddActions
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUiState())

    fun selectView(value: TaskView) {
        view.value = value
    }

    fun previousMonth() {
        visibleMonth.value = visibleMonth.value.minusMonths(1)
    }

    fun nextMonth() {
        visibleMonth.value = visibleMonth.value.plusMonths(1)
    }

    fun goToToday() {
        visibleMonth.value = YearMonth.now()
    }

    fun setSearchQuery(value: String) {
        searchQuery.value = value
    }

    fun setPriorityFilter(value: TaskPriority?) {
        priorityFilter.value = value
    }

    fun setLabelFilter(value: String?) {
        labelFilter.value = value
    }

    fun createLabel(workspaceId: String, name: String, colorKey: String) {
        viewModelScope.launch {
            labelRepository.createLabel(workspaceId, name, colorKey)
        }
    }

    fun updateLabel(labelId: String, name: String, colorKey: String) {
        viewModelScope.launch {
            labelRepository.updateLabel(labelId, name, colorKey)
        }
    }

    fun deleteLabel(labelId: String) {
        viewModelScope.launch {
            labelRepository.deleteLabel(labelId)
            if (labelFilter.value == labelId) labelFilter.value = null
        }
    }

    fun selectWorkspace(workspaceId: String?) {
        selectedWorkspaceId.value = workspaceId
    }

    fun restoreTask(taskId: String) {
        viewModelScope.launch { taskRepository.restoreTask(taskId) }
    }

    fun setStatusFilter(value: TaskStatusFilter) {
        statusFilter.value = value
    }

    fun loadMoreCompleted() {
        completedLimit.value += COMPLETED_PAGE_SIZE
    }

    fun createTask(
        workspaceId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String? = null,
        labelIds: List<String> = emptyList(),
        recurrence: TaskRecurrence? = null,
        deadlineAtMillis: Long? = null,
        reminderAtMillis: Long? = null,
        locationName: String? = null,
        attachmentUrl: String? = null
    ) {
        viewModelScope.launch {
            taskRepository.createTask(
                workspaceId = workspaceId,
                title = title,
                notes = notes,
                priority = priority,
                dueAtMillis = dueAtMillis,
                assignedToUserId = assignedToUserId,
                labelIds = labelIds,
                recurrence = recurrence,
                deadlineAtMillis = deadlineAtMillis,
                reminderAtMillis = reminderAtMillis,
                locationName = locationName,
                attachmentUrl = attachmentUrl
            )
        }
    }

    fun createSubtask(parentTaskId: String, workspaceId: String, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            taskRepository.createTask(
                workspaceId = workspaceId,
                title = title,
                parentTaskId = parentTaskId
            )
        }
    }

    fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?,
        labelIds: List<String> = emptyList(),
        recurrence: TaskRecurrence? = null,
        deadlineAtMillis: Long? = null,
        reminderAtMillis: Long? = null,
        locationName: String? = null,
        attachmentUrl: String? = null
    ) {
        viewModelScope.launch {
            taskRepository.updateTask(
                taskId,
                title,
                notes,
                priority,
                dueAtMillis,
                assignedToUserId,
                labelIds,
                recurrence,
                deadlineAtMillis,
                reminderAtMillis,
                locationName,
                attachmentUrl
            )
        }
    }

    fun toggleCompleted(taskId: String) {
        viewModelScope.launch { taskRepository.toggleTaskCompleted(taskId) }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch { taskRepository.deleteTask(taskId) }
    }

    fun reorderTasks(orderedIds: List<String>) {
        viewModelScope.launch { taskRepository.reorderTasks(orderedIds) }
    }

    fun triggerSync() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }
}

private fun DefaultTaskView.toTaskView(): TaskView = when (this) {
    DefaultTaskView.TODAY -> TaskView.TODAY
    DefaultTaskView.ALL -> TaskView.INBOX
    DefaultTaskView.CALENDAR -> TaskView.CALENDAR
}
