package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource

private data class NavTabOption(val key: String, val labelRes: Int, val icon: ImageVector)

@Composable
internal fun NavigationSection(
    hiddenNavTabs: Set<String>,
    onNavTabHiddenChange: (String, Boolean) -> Unit,
    onAllNavTabsHiddenChange: (Boolean) -> Unit,
    navTaskBadge: Boolean,
    onNavTaskBadgeChange: (Boolean) -> Unit,
    navTabOrder: List<String>,
    onNavTabOrderChange: (List<String>) -> Unit,
    fabPosition: String,
    onFabPositionChange: (String) -> Unit,
    onResetNavigation: () -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        NavTabOption("tasks", R.string.settings_nav_tab_tasks, Icons.Rounded.Checklist),
        NavTabOption("habits", R.string.settings_nav_tab_habits, Icons.Rounded.Repeat),
        NavTabOption("lists", R.string.settings_nav_tab_lists, Icons.Rounded.FormatListBulleted),
        NavTabOption("spaces", R.string.settings_nav_tab_spaces, Icons.Rounded.GroupWork)
    )
    val allHidden = options.all { it.key in hiddenNavTabs }
    val orderedOptions = navTabOrder.mapNotNull { key -> options.firstOrNull { it.key == key } }
        .let { present -> present + options.filterNot { o -> present.any { it.key == o.key } } }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragAccumulated by remember { mutableFloatStateOf(0f) }
    val rowStepPx = with(LocalDensity.current) { 74.dp.toPx() }
    val latestOrder = rememberUpdatedState(orderedOptions.map { it.key })
    val latestOrderChange = rememberUpdatedState(onNavTabOrderChange)

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TaskAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_nav_badge_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_nav_badge_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = navTaskBadge,
                        onCheckedChange = onNavTaskBadgeChange
                    )
                }
            }
        }
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_nav_fab_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.settings_nav_fab_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            "left" to R.string.settings_nav_fab_left,
                            "center" to R.string.settings_nav_fab_center,
                            "right" to R.string.settings_nav_fab_right
                        ).forEachIndexed { index, (value, labelRes) ->
                            SegmentedButton(
                                selected = fabPosition == value,
                                onClick = { onFabPositionChange(value) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = 3)
                            ) { Text(stringResource(labelRes)) }
                        }
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_nav_items),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onAllNavTabsHiddenChange(!allHidden) }) {
                    Text(
                        stringResource(
                            if (allHidden) {
                                R.string.settings_nav_show_all
                            } else {
                                R.string.settings_nav_hide_all
                            }
                        )
                    )
                }
            }
        }
        items(orderedOptions, key = { it.key }) { option ->
            val visible = option.key !in hiddenNavTabs
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (draggingKey == option.key) 0.65f else 1f)
                        .clickable { onNavTabHiddenChange(option.key, visible) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Checkbox(
                        checked = visible,
                        onCheckedChange = { checked -> onNavTabHiddenChange(option.key, !checked) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                if (visible) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = option.icon,
                            contentDescription = null,
                            tint = if (visible) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = stringResource(option.labelRes),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .pointerInput(option.key) {
                                detectDragGestures(
                                    onDragStart = {
                                        draggingKey = option.key
                                        dragAccumulated = 0f
                                    },
                                    onDragEnd = {
                                        draggingKey = null
                                        dragAccumulated = 0f
                                    },
                                    onDragCancel = {
                                        draggingKey = null
                                        dragAccumulated = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumulated += dragAmount.y
                                        val current = latestOrder.value
                                        val from = current.indexOf(option.key)
                                        if (from < 0) return@detectDragGestures
                                        val shift = (dragAccumulated / rowStepPx).toInt()
                                        if (shift != 0) {
                                            val target = (from + shift).coerceIn(0, current.lastIndex)
                                            if (target != from) {
                                                val reordered = current.toMutableList()
                                                reordered.removeAt(from)
                                                reordered.add(target, option.key)
                                                latestOrderChange.value(reordered)
                                                dragAccumulated -= shift * rowStepPx
                                            }
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = stringResource(R.string.settings_nav_move),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = onResetNavigation,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Restore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.settings_nav_reset),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
        item {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                text = stringResource(R.string.settings_nav_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp)
            )
        }
    }
}
