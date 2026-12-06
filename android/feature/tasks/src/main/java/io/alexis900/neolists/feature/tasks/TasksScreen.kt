package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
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
import javax.inject.Inject

data class TasksUiState(
    val workspaces: List<Workspace> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val tasks: List<Task> = emptyList(),
    val membersByWorkspace: Map<String, List<WorkspaceMember>> = emptyMap(),
    val showCompleted: Boolean = false,
    val syncSummary: SyncSummary = SyncSummary.Synced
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
        syncRepository.syncSummaryFlow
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

        val filtered = if (completed) allTasks else allTasks.filter { it.status == TaskStatus.OPEN }
        TasksUiState(
            workspaces = workspaces,
            selectedWorkspaceId = selWs,
            tasks = filtered,
            membersByWorkspace = members,
            showCompleted = completed,
            syncSummary = syncSummary
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUiState())

    fun selectWorkspace(workspaceId: String?) {
        selectedWorkspaceId.value = workspaceId
    }

    fun toggleShowCompleted() {
        showCompleted.value = !showCompleted.value
    }

    fun createTask(workspaceId: String, title: String, notes: String, priority: TaskPriority) {
        viewModelScope.launch {
            taskRepository.createTask(
                workspaceId = workspaceId,
                title = title,
                notes = notes,
                priority = priority
            )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    viewModel: TasksViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateSheet by remember { mutableStateOf(false) }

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
            WorkspaceSwitcherRow(
                workspaces = state.workspaces,
                selectedWorkspaceId = state.selectedWorkspaceId,
                onSelectWorkspace = viewModel::selectWorkspace
            )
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

            if (state.tasks.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.tasks_empty),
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
                        TaskCard(
                            task = task,
                            workspace = ws,
                            assigneeName = state.membersByWorkspace[task.workspaceId]
                                ?.firstOrNull { it.userId == task.assignedToUserId }
                                ?.displayName,
                            onToggle = { viewModel.toggleCompleted(task.id) },
                            onDelete = { viewModel.deleteTask(task.id) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateSheet && state.workspaces.isNotEmpty()) {
        val defaultWs = state.selectedWorkspaceId ?: state.workspaces.first().id
        QuickCreateTaskSheet(
            workspaces = state.workspaces,
            initialWorkspaceId = defaultWs,
            onDismiss = { showCreateSheet = false },
            onCreate = { wsId, title, notes, priority ->
                viewModel.createTask(wsId, title, notes, priority)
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
    onDelete: () -> Unit
) {
    val completed = task.status == TaskStatus.COMPLETED
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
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
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (workspace != null) {
                        SpaceKindBadge(kind = workspace.kind, spaceName = workspace.name)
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
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.tasks_delete_cd),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickCreateTaskSheet(
    workspaces: List<Workspace>,
    initialWorkspaceId: String,
    onDismiss: () -> Unit,
    onCreate: (workspaceId: String, title: String, notes: String, priority: TaskPriority) -> Unit
) {
    var selectedWsId by remember { mutableStateOf(initialWorkspaceId) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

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
            Button(
                onClick = { onCreate(selectedWsId, title, notes, TaskPriority.NONE) },
                enabled = title.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.task_add))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
