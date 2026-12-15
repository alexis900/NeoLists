package io.alexis900.neolists.feature.lists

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.components.SpaceKindBadge
import io.alexis900.neolists.core.designsystem.components.SyncStatusPill
import io.alexis900.neolists.core.designsystem.components.WorkspaceSwitcherRow
import io.alexis900.neolists.core.domain.ListRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.WorkspaceRepository
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.Workspace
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
import io.alexis900.neolists.core.designsystem.components.NeoEmptyState
import io.alexis900.neolists.core.designsystem.components.neoFabPosition

data class ListsUiState(
    val workspaces: List<Workspace> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val lists: List<TaskList> = emptyList(),
    val activeList: TaskList? = null,
    val activeItems: List<ListItem> = emptyList(),
    val syncSummary: SyncSummary = SyncSummary.Synced
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ListsViewModel @Inject constructor(
    private val workspaceRepository: WorkspaceRepository,
    private val listRepository: ListRepository,
    private val syncRepository: SyncRepository
) : ViewModel() {
    private val selectedWorkspaceId = MutableStateFlow<String?>(null)
    private val activeListId = MutableStateFlow<String?>(null)

    private val listsFlow = selectedWorkspaceId.flatMapLatest { listRepository.observeLists(it) }
    private val activeListFlow = activeListId.flatMapLatest { id ->
        if (id == null) flowOf(null) else listRepository.observeList(id)
    }
    private val activeItemsFlow = activeListId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else listRepository.observeListItems(id)
    }

    val uiState: StateFlow<ListsUiState> = combine(
        workspaceRepository.observeWorkspaces(),
        selectedWorkspaceId,
        listsFlow,
        activeListFlow,
        activeItemsFlow,
        syncRepository.syncSummaryFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val workspaces = values[0] as List<Workspace>
        val selWs = values[1] as String?
        @Suppress("UNCHECKED_CAST")
        val lists = values[2] as List<TaskList>
        val activeList = values[3] as TaskList?
        @Suppress("UNCHECKED_CAST")
        val activeItems = values[4] as List<ListItem>
        val syncSummary = values[5] as SyncSummary

        ListsUiState(
            workspaces = workspaces,
            selectedWorkspaceId = selWs,
            lists = lists,
            activeList = activeList,
            activeItems = activeItems,
            syncSummary = syncSummary
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListsUiState())

    fun selectWorkspace(workspaceId: String?) {
        selectedWorkspaceId.value = workspaceId
    }

    fun openList(listId: String?) {
        activeListId.value = listId
    }

    fun createList(workspaceId: String, title: String, kind: ListKind) {
        viewModelScope.launch { listRepository.createList(workspaceId, title, kind) }
    }

    fun deleteList(listId: String) {
        viewModelScope.launch {
            listRepository.deleteList(listId)
            if (activeListId.value == listId) activeListId.value = null
        }
    }

    fun addItem(list: TaskList, label: String, quantity: String?) {
        viewModelScope.launch {
            listRepository.addListItem(list.id, list.workspaceId, label, quantity)
        }
    }

    fun toggleItem(itemId: String) {
        viewModelScope.launch { listRepository.toggleListItemChecked(itemId) }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch { listRepository.deleteListItem(itemId) }
    }

    fun triggerSync() {
        viewModelScope.launch { syncRepository.triggerSyncNow() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(
    fabPosition: String = "right",
    viewModel: ListsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showNewListDialog by remember { mutableStateOf(false) }

    val activeList = state.activeList
    if (activeList != null) {
        ListDetailView(
            list = activeList,
            items = state.activeItems,
            syncSummary = state.syncSummary,
            onBack = { viewModel.openList(null) },
            onAddItem = { label, qty -> viewModel.addItem(activeList, label, qty) },
            onToggleItem = viewModel::toggleItem,
            onDeleteItem = viewModel::deleteItem,
            onTriggerSync = viewModel::triggerSync
        )
        return
    }

    val wsMap = remember(state.workspaces) { state.workspaces.associateBy { it.id } }

    Scaffold(
        floatingActionButtonPosition = neoFabPosition(fabPosition),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lists_title)) },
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
                FloatingActionButton(onClick = { showNewListDialog = true }) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.lists_new_cd)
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
            if (state.lists.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    NeoEmptyState(
                        title = stringResource(R.string.lists_empty_title),
                        body = stringResource(R.string.lists_empty_body)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.lists, key = { it.id }) { list ->
                        val ws = wsMap[list.workspaceId]
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.openList(list.id) }
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (list.kind == ListKind.SHOPPING) {
                                    Icon(
                                        Icons.Rounded.ShoppingCart,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(12.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(list.title, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (ws != null) {
                                            SpaceKindBadge(kind = ws.kind, spaceName = ws.name)
                                        }
                                        Text(
                                            text = stringResource(
                                                R.string.lists_count,
                                                list.openItemCount,
                                                list.totalItemCount
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = { viewModel.deleteList(list.id) }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.lists_delete_cd),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewListDialog && state.workspaces.isNotEmpty()) {
        val defaultWs = state.selectedWorkspaceId ?: state.workspaces.first().id
        NewListDialog(
            workspaces = state.workspaces,
            initialWorkspaceId = defaultWs,
            onDismiss = { showNewListDialog = false },
            onCreate = { wsId, title, kind ->
                viewModel.createList(wsId, title, kind)
                showNewListDialog = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListDetailView(
    list: TaskList,
    items: List<ListItem>,
    syncSummary: SyncSummary,
    onBack: () -> Unit,
    onAddItem: (label: String, quantity: String?) -> Unit,
    onToggleItem: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onTriggerSync: () -> Unit
) {
    var newLabel by remember { mutableStateOf("") }
    var newQty by remember { mutableStateOf("") }
    var showChecked by remember { mutableStateOf(true) }

    val openItems = remember(items) { items.filter { !it.isChecked } }
    val checkedItems = remember(items) { items.filter { it.isChecked } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(list.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.lists_back_cd)
                        )
                    }
                },
                actions = {
                    SyncStatusPill(
                        summary = syncSummary,
                        onClick = onTriggerSync,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newLabel,
                    onValueChange = { newLabel = it },
                    label = { Text(stringResource(R.string.list_add_item)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = newQty,
                    onValueChange = { newQty = it },
                    label = { Text(stringResource(R.string.list_qty)) },
                    singleLine = true,
                    modifier = Modifier.width(84.dp)
                )
                Button(
                    onClick = {
                        onAddItem(newLabel, newQty.takeIf { it.isNotBlank() })
                        newLabel = ""
                        newQty = ""
                    },
                    enabled = newLabel.isNotBlank()
                ) {
                    Text(stringResource(R.string.list_add))
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(openItems, key = { it.id }) { item ->
                    ListItemRow(
                        item = item,
                        onToggle = { onToggleItem(item.id) },
                        onDelete = { onDeleteItem(item.id) }
                    )
                }
                if (checkedItems.isNotEmpty()) {
                    item(key = "checked_header") {
                        TextButton(onClick = { showChecked = !showChecked }) {
                            Text(
                                stringResource(
                                    if (showChecked) R.string.list_hide_checked
                                    else R.string.list_show_checked,
                                    checkedItems.size
                                )
                            )
                        }
                    }
                    if (showChecked) {
                        items(checkedItems, key = { it.id }) { item ->
                            ListItemRow(
                                item = item,
                                onToggle = { onToggleItem(item.id) },
                                onDelete = { onDeleteItem(item.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListItemRow(
    item: ListItem,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = item.isChecked, onCheckedChange = { onToggle() })
            Spacer(Modifier.width(6.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None,
                modifier = Modifier.weight(1f)
            )
            if (!item.quantityText.isNullOrBlank()) {
                Text(
                    text = item.quantityText.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.list_delete_item_cd),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun NewListDialog(
    workspaces: List<Workspace>,
    initialWorkspaceId: String,
    onDismiss: () -> Unit,
    onCreate: (workspaceId: String, title: String, kind: ListKind) -> Unit
) {
    var selectedWsId by remember { mutableStateOf(initialWorkspaceId) }
    var title by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ListKind.SHOPPING) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.list_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    workspaces.forEach { ws ->
                        FilterChip(
                            selected = ws.id == selectedWsId,
                            onClick = { selectedWsId = ws.id },
                            label = { Text(ws.name) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = kind == ListKind.SHOPPING,
                        onClick = { kind = ListKind.SHOPPING },
                        label = { Text(stringResource(R.string.list_kind_shopping)) }
                    )
                    FilterChip(
                        selected = kind == ListKind.CHECKLIST,
                        onClick = { kind = ListKind.CHECKLIST },
                        label = { Text(stringResource(R.string.list_kind_checklist)) }
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.list_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(selectedWsId, title, kind) },
                enabled = title.isNotBlank()
            ) { Text(stringResource(R.string.list_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.list_cancel)) }
        }
    )
}
