package io.alexis900.neolists.feature.workspaces

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.QuickAddAction
import io.alexis900.neolists.core.model.QuickAddActionPreference
import io.alexis900.neolists.core.model.QuickAddConfig

@StringRes
private fun quickAddLabelRes(action: QuickAddAction): Int = when (action) {
    QuickAddAction.SPACE -> R.string.settings_quick_add_action_space
    QuickAddAction.ASSIGNEE -> R.string.settings_quick_add_action_assignee
    QuickAddAction.PRIORITY -> R.string.settings_quick_add_action_priority
    QuickAddAction.DATE -> R.string.settings_quick_add_action_date
    QuickAddAction.REMINDER -> R.string.settings_quick_add_action_reminder
    QuickAddAction.LABELS -> R.string.settings_quick_add_action_labels
    QuickAddAction.DEADLINE -> R.string.settings_quick_add_action_deadline
    QuickAddAction.LOCATION -> R.string.settings_quick_add_action_location
    QuickAddAction.ATTACHMENT -> R.string.settings_quick_add_action_attachment
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickAddSection(
    quickAddActions: List<QuickAddActionPreference>,
    onQuickAddActionsChange: (List<QuickAddActionPreference>) -> Unit,
    onResetQuickAddActions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ordered = remember(quickAddActions) {
        QuickAddConfig.parse(QuickAddConfig.format(quickAddActions))
    }
    val enabledActions = ordered.filter { it.enabled }.map { it.action }
    val latestPrefs = rememberUpdatedState(ordered)
    val latestChange = rememberUpdatedState(onQuickAddActionsChange)
    var draggingAction by remember { mutableStateOf<QuickAddAction?>(null) }
    var dragAccumulated by remember { mutableFloatStateOf(0f) }
    val rowStepPx = with(LocalDensity.current) { 76.dp.toPx() }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_quick_add_preview),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.settings_quick_add_preview_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            )
                            Text(
                                text = stringResource(R.string.settings_quick_add_preview_notes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (enabledActions.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            enabledActions.forEach { action ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = stringResource(quickAddLabelRes(action)),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.settings_quick_add_preview_add),
                            modifier = Modifier.padding(start = 8.dp)
                        )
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
                    text = stringResource(R.string.settings_quick_add_actions),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        items(ordered, key = { it.action.wire }) { pref ->
            val enabled = pref.enabled
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (draggingAction == pref.action) 0.65f else 1f)
                        .clickable {
                            latestChange.value(
                                QuickAddConfig.toggle(latestPrefs.value, pref.action)
                            )
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                if (enabled) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (enabled) "✓" else "·",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (enabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = stringResource(quickAddLabelRes(pref.action)),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            latestChange.value(
                                QuickAddConfig.toggle(latestPrefs.value, pref.action)
                            )
                        }
                    ) {
                        Text(
                            text = if (enabled) "−" else "+",
                            style = MaterialTheme.typography.titleLarge,
                            color = if (enabled) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .pointerInput(pref.action) {
                                detectDragGestures(
                                    onDragStart = {
                                        draggingAction = pref.action
                                        dragAccumulated = 0f
                                    },
                                    onDragEnd = {
                                        draggingAction = null
                                        dragAccumulated = 0f
                                    },
                                    onDragCancel = {
                                        draggingAction = null
                                        dragAccumulated = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragAccumulated += dragAmount.y
                                        val current = latestPrefs.value
                                        val from = current.indexOfFirst {
                                            it.action == pref.action
                                        }
                                        if (from < 0) return@detectDragGestures
                                        val shift = (dragAccumulated / rowStepPx).toInt()
                                        if (shift != 0) {
                                            val target = (from + shift)
                                                .coerceIn(0, current.lastIndex)
                                            if (target != from) {
                                                val reordered = current.toMutableList()
                                                val item = reordered.removeAt(from)
                                                reordered.add(target, item)
                                                latestChange.value(reordered)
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
                            contentDescription = stringResource(R.string.settings_quick_add_move),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = onResetQuickAddActions,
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
                    text = stringResource(R.string.settings_quick_add_reset),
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
                text = stringResource(R.string.settings_quick_add_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp)
            )
        }
    }
}
