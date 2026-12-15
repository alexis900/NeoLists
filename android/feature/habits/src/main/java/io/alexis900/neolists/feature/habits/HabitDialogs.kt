package io.alexis900.neolists.feature.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Records progress on any day of the last month, not only today. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitRecordDialog(
    habit: Habit,
    todayAmount: Int,
    initialDate: LocalDate = LocalDate.now(),
    onDismiss: () -> Unit,
    onRecord: (amount: Int, completedOn: LocalDate, note: String?) -> Unit
) {
    val quitHabit = habit.kind == HabitKind.QUIT
    var amount by remember { mutableStateOf(if (todayAmount > 0) todayAmount.toString() else "1") }
    var note by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(initialDate) }
    var pickingDate by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(habit.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = { pickingDate = true }) {
                        Text(
                            date.format(
                                DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
                            )
                        )
                    }
                    Text(
                        stringResource(
                            if (date == initialDate) R.string.habits_today else R.string.habits_date
                        ),
                        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (quitHabit) {
                    Text(stringResource(R.string.habits_relapse_body))
                } else {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { value -> amount = value.filter(Char::isDigit) },
                        label = {
                            Text(
                                habit.unit?.let {
                                    stringResource(R.string.habits_amount_unit, it)
                                } ?: stringResource(R.string.habits_amount)
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(280) },
                    label = { Text(stringResource(R.string.habits_note)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRecord(
                        if (quitHabit) 1 else amount.toIntOrNull() ?: 0,
                        date,
                        note.trim().ifBlank { null }
                    )
                },
                enabled = quitHabit || (amount.toIntOrNull() ?: 0) > 0
            ) {
                Text(stringResource(if (quitHabit) R.string.habits_relapse else R.string.habits_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
        }
    )

    if (pickingDate) {
        // The server validates against the physical date, not the logical day.
        val today = LocalDate.now()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            // The server accepts yesterday to 31 days back.
                            date = picked.coerceIn(today.minusDays(31), today.plusDays(1))
                        }
                        pickingDate = false
                    }
                ) {
                    Text(stringResource(R.string.habits_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        ) {
            DatePicker(state = picker)
        }
    }
}

/** Corrects one of the caller's own records. */
@Composable
internal fun HabitEditCompletionDialog(
    habitName: String,
    completion: HabitCompletion,
    onDismiss: () -> Unit,
    onSave: (amount: Int, note: String?) -> Unit
) {
    var amount by remember { mutableStateOf(completion.amount.toString()) }
    var note by remember { mutableStateOf(completion.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.habits_edit_record, habitName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { value -> amount = value.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.habits_amount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(280) },
                    label = { Text(stringResource(R.string.habits_note)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(amount.toIntOrNull() ?: 0, note.trim().ifBlank { null }) },
                enabled = (amount.toIntOrNull() ?: 0) > 0
            ) {
                Text(stringResource(R.string.habits_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
        }
    )
}
