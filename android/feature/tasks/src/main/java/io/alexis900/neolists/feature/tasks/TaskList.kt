package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember

@Composable
internal fun TaskList(
    tasks: List<Task>,
    workspaces: Map<String, Workspace>,
    labels: List<Label>,
    membersByWorkspace: Map<String, List<WorkspaceMember>>,
    subtasksByParent: Map<String, List<Task>>,
    reorderEnabled: Boolean,
    hasMoreCompleted: Boolean,
    showLoadMore: Boolean,
    onToggle: (String) -> Unit,
    onOpen: (Task) -> Unit,
    onDeleteRequest: (Task) -> Unit,
    onLoadMore: () -> Unit,
    onReorder: (List<String>) -> Unit
) {
    val items = remember { mutableStateListOf<Task>() }
    LaunchedEffect(tasks) {
        items.clear()
        items.addAll(tasks)
    }
    val itemHeights = remember { mutableStateMapOf<String, Int>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(items, key = { _, task -> task.id }) { _, task ->
            val isDragging = draggingId == task.id
            val dismissState = rememberSwipeToDismissBoxState(
                confirmValueChange = { value ->
                    if (value == SwipeToDismissBoxValue.EndToStart) {
                        onDeleteRequest(task)
                    }
                    false
                }
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { itemHeights[task.id] = it.height }
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffset else 0f
                    }
                    .zIndex(if (isDragging) 1f else 0f)
            ) {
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
                        workspace = workspaces[task.workspaceId],
                        labels = task.labelIds.mapNotNull { id ->
                            labels.firstOrNull { it.id == id }
                        },
                        assigneeName = membersByWorkspace[task.workspaceId]
                            ?.firstOrNull { it.userId == task.assignedToUserId }
                            ?.displayName,
                        subtaskDone = subtasksByParent[task.id]
                            .orEmpty()
                            .count { it.status == TaskStatus.COMPLETED },
                        subtaskTotal = subtasksByParent[task.id].orEmpty().size,
                        onToggle = { onToggle(task.id) },
                        onOpen = { onOpen(task) },
                        showDragHandle = reorderEnabled,
                        dragHandleModifier = Modifier
                            .size(40.dp)
                            .pointerInput(task.id, reorderEnabled, items.size) {
                                if (!reorderEnabled) return@pointerInput
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingId = task.id
                                        dragOffset = 0f
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val currentIndex =
                                            items.indexOfFirst { it.id == task.id }
                                        if (currentIndex != -1) {
                                            val height = (itemHeights[task.id] ?: 1)
                                                .toFloat()
                                                .coerceAtLeast(1f)
                                            if (
                                                dragOffset > height / 2 &&
                                                currentIndex < items.lastIndex
                                            ) {
                                                val moved = items.removeAt(currentIndex)
                                                items.add(currentIndex + 1, moved)
                                                dragOffset -= height
                                            } else if (
                                                dragOffset < -height / 2 &&
                                                currentIndex > 0
                                            ) {
                                                val moved = items.removeAt(currentIndex)
                                                items.add(currentIndex - 1, moved)
                                                dragOffset += height
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        draggingId = null
                                        dragOffset = 0f
                                        onReorder(items.map { it.id })
                                    },
                                    onDragCancel = {
                                        draggingId = null
                                        dragOffset = 0f
                                    }
                                )
                            }
                            .padding(8.dp)
                    )
                }
            }
        }
        if (showLoadMore && hasMoreCompleted) {
            item {
                TextButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.tasks_load_more))
                }
            }
        }
    }
}
