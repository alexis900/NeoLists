package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.alexis900.neolists.core.designsystem.LocalUserFormats
import io.alexis900.neolists.core.model.DayBoundary
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.WeekStart
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun CalendarView(
    month: YearMonth,
    tasks: List<Task>,
    workspaces: List<Workspace>,
    labels: List<Label>,
    membersByWorkspace: Map<String, List<WorkspaceMember>>,
    subtasksByParent: Map<String, List<Task>>,
    weekStart: WeekStart,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToday: () -> Unit,
    onToggle: (String) -> Unit,
    onOpen: (Task) -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val locale = remember { Locale.getDefault() }
    val monthTitle = remember(month, locale) {
        month.atDay(1)
            .format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
            .replaceFirstChar { it.titlecase(locale) }
    }
    val weekDays = remember(locale, weekStart) {
        val start = when (weekStart) {
            WeekStart.MONDAY -> LocalDate.of(2024, 1, 1)
            WeekStart.SUNDAY -> LocalDate.of(2024, 1, 7)
        }
        (0..6).map { offset ->
            start.plusDays(offset.toLong()).format(DateTimeFormatter.ofPattern("EEE", locale))
        }
    }
    val first = month.atDay(1)
    val leading = when (weekStart) {
        WeekStart.MONDAY -> first.dayOfWeek.value - 1
        WeekStart.SUNDAY -> first.dayOfWeek.value % 7
    }
    val gridStart = first.minusDays(leading.toLong())
    val cells = (0 until 42).map { gridStart.plusDays(it.toLong()) }
    var selectedDay by remember(month) {
        mutableStateOf(if (month == YearMonth.now()) LocalDate.now() else first)
    }
    val tasksByDay = remember(tasks, zone) {
        tasks.filter { it.dueAtMillis != null }
            .groupBy { Instant.ofEpochMilli(it.dueAtMillis!!).atZone(zone).toLocalDate() }
    }
    val selectedTasks = tasksByDay[selectedDay].orEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPreviousMonth) {
                Icon(
                    Icons.Rounded.ChevronLeft,
                    contentDescription = stringResource(R.string.calendar_previous_month)
                )
            }
            Text(
                text = monthTitle,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onNextMonth) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = stringResource(R.string.calendar_next_month)
                )
            }
            TextButton(onClick = onToday) {
                Text(stringResource(R.string.calendar_today))
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            weekDays.forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        for (week in 0 until 6) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (day in 0 until 7) {
                    val date = cells[week * 7 + day]
                    val inMonth = date.year == month.year && date.month == month.month
                    val count = tasksByDay[date].orEmpty().size
                    val selected = date == selectedDay
                    val today = date == DayBoundary.today(
                        java.time.LocalDateTime.now(),
                        LocalUserFormats.current.dayStartHour
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .padding(2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    selected -> MaterialTheme.colorScheme.primaryContainer
                                    today -> MaterialTheme.colorScheme.secondaryContainer
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { selectedDay = date },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = date.dayOfMonth.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (inMonth) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                }
                            )
                            if (count > 0) {
                                Text(
                                    text = count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Text(
            text = selectedDay.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        if (selectedTasks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.calendar_no_tasks),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 16.dp,
                    bottom = 96.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(selectedTasks, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        workspace = workspaces.firstOrNull { it.id == task.workspaceId },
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
                        onOpen = { onOpen(task) }
                    )
                }
            }
        }
    }
}
