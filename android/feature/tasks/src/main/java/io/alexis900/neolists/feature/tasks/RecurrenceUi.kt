package io.alexis900.neolists.feature.tasks

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.TaskRecurrence

@Composable
fun recurrenceLabel(recurrence: TaskRecurrence?): String = when (recurrence) {
    null -> stringResource(R.string.recurrence_none)
    TaskRecurrence.DAILY -> stringResource(R.string.recurrence_daily)
    TaskRecurrence.WEEKDAYS -> stringResource(R.string.recurrence_weekdays)
    TaskRecurrence.WEEKLY -> stringResource(R.string.recurrence_weekly)
    TaskRecurrence.MONTHLY -> stringResource(R.string.recurrence_monthly)
    TaskRecurrence.YEARLY -> stringResource(R.string.recurrence_yearly)
}

@Composable
fun RecurrenceBadge(recurrence: TaskRecurrence) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.Repeat,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = recurrenceLabel(recurrence),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun RecurrenceSelectorRow(
    selected: TaskRecurrence?,
    onSelect: (TaskRecurrence?) -> Unit
) {
    val options = listOf<Pair<TaskRecurrence?, Int>>(
        null to R.string.recurrence_none,
        TaskRecurrence.DAILY to R.string.recurrence_daily,
        TaskRecurrence.WEEKDAYS to R.string.recurrence_weekdays,
        TaskRecurrence.WEEKLY to R.string.recurrence_weekly,
        TaskRecurrence.MONTHLY to R.string.recurrence_monthly,
        TaskRecurrence.YEARLY to R.string.recurrence_yearly
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { onSelect(value) },
                label = { Text(stringResource(label)) }
            )
        }
    }
}
