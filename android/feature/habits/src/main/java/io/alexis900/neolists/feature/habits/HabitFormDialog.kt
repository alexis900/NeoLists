package io.alexis900.neolists.feature.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitDraft
import io.alexis900.neolists.core.model.HabitFrequency
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitStatus
import io.alexis900.neolists.core.model.HabitVisibility
import io.alexis900.neolists.core.model.Workspace
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Create and edit share the same form; [initial] prefills it for an edit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HabitFormDialog(
    workspaces: List<Workspace>,
    categories: List<HabitCategory>,
    myUserId: String?,
    initial: Habit? = null,
    onDismiss: () -> Unit,
    onCreateCategory: (String, String, (String) -> Unit) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onSubmit: (HabitDraft) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var target by remember { mutableStateOf(initial?.target?.toString().orEmpty()) }
    var unit by remember { mutableStateOf(initial?.unit.orEmpty()) }
    var description by remember { mutableStateOf(initial?.description.orEmpty()) }
    var quit by remember { mutableStateOf(initial?.kind == HabitKind.QUIT) }
    var collective by remember { mutableStateOf(initial?.goalScope == GoalScope.COLLECTIVE) }
    var privateHabit by remember { mutableStateOf(initial?.visibility == HabitVisibility.PRIVATE) }
    var frequency by remember { mutableStateOf(initial?.frequency ?: HabitFrequency.DAILY) }
    var days by remember { mutableStateOf(initial?.daysOfWeek?.toSet() ?: emptySet()) }
    var interval by remember { mutableStateOf(initial?.intervalDays?.toString().orEmpty()) }
    var categoryId by remember { mutableStateOf(initial?.categoryId) }
    var workspace by remember {
        mutableStateOf(
            workspaces.firstOrNull { it.id == initial?.workspaceId } ?: workspaces.firstOrNull()
        )
    }
    var newCategory by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }
    var managingCategories by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.habits_new else R.string.habits_edit
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(120) },
                    label = { Text(stringResource(R.string.habits_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(280) },
                    label = { Text(stringResource(R.string.habits_description)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = target,
                        onValueChange = { value -> target = value.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.habits_target)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = unit,
                        onValueChange = { unit = it.take(24) },
                        label = { Text(stringResource(R.string.habits_unit)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                SectionLabel(stringResource(R.string.habits_type))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !quit,
                        onClick = { quit = false },
                        label = { Text(stringResource(R.string.habits_kind_build)) }
                    )
                    FilterChip(
                        selected = quit,
                        onClick = { quit = true },
                        label = { Text(stringResource(R.string.habits_kind_quit)) }
                    )
                }
                SectionLabel(stringResource(R.string.habits_scope))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !collective,
                        onClick = { collective = false },
                        label = { Text(stringResource(R.string.habits_scope_individual)) }
                    )
                    FilterChip(
                        selected = collective,
                        onClick = { collective = true },
                        label = { Text(stringResource(R.string.habits_scope_collective)) }
                    )
                }
                SectionLabel(stringResource(R.string.habits_visibility))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = !privateHabit,
                        onClick = { privateHabit = false },
                        label = { Text(stringResource(R.string.habits_shared)) }
                    )
                    FilterChip(
                        selected = privateHabit,
                        onClick = { privateHabit = true },
                        label = { Text(stringResource(R.string.habits_private)) }
                    )
                }
                SectionLabel(stringResource(R.string.habits_frequency))
                FrequencyChips(value = frequency, onChange = { frequency = it })
                if (frequency == HabitFrequency.WEEKLY) {
                    WeekdayChips(selected = days, onChange = { days = it })
                }
                if (frequency == HabitFrequency.CUSTOM) {
                    OutlinedTextField(
                        value = interval,
                        onValueChange = { value -> interval = value.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.habits_interval)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel(stringResource(R.string.habits_category))
                    TextButton(
                        onClick = { managingCategories = true },
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Text(stringResource(R.string.habits_manage_categories))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = categoryId == null,
                        onClick = { categoryId = null },
                        label = { Text(stringResource(R.string.habits_category_none)) }
                    )
                    categories.forEach { category ->
                        FilterChip(
                            selected = categoryId == category.id,
                            onClick = { categoryId = category.id },
                            label = { Text(category.name) }
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { newCategory = true },
                        label = { Text(stringResource(R.string.habits_new_category)) }
                    )
                }
                if (workspaces.size > 1) {
                    SectionLabel(stringResource(R.string.habits_workspace))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        workspaces.forEach { option ->
                            FilterChip(
                                selected = workspace?.id == option.id,
                                onClick = { workspace = option },
                                enabled = initial == null || option.id == initial.workspaceId,
                                label = { Text(option.name) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val selected = workspace ?: return@TextButton
                    onSubmit(
                        HabitDraft(
                            workspaceId = selected.id,
                            name = name.trim(),
                            description = description.trim(),
                            kind = if (quit) HabitKind.QUIT else HabitKind.BUILD,
                            unit = unit.trim().ifBlank { null },
                            target = target.toIntOrNull(),
                            goalScope = if (collective) GoalScope.COLLECTIVE else GoalScope.INDIVIDUAL,
                            frequency = frequency,
                            daysOfWeek = days.toList(),
                            intervalDays = interval.toIntOrNull(),
                            categoryId = categoryId,
                            startsOn = initial?.startsOn ?: LocalDate.now(),
                            endsOn = initial?.endsOn,
                            status = initial?.status ?: HabitStatus.ACTIVE,
                            visibility = if (privateHabit) {
                                HabitVisibility.PRIVATE
                            } else {
                                HabitVisibility.SHARED
                            }
                        )
                    )
                },
                enabled = name.isNotBlank() && workspace != null
            ) {
                Text(
                    stringResource(
                        if (initial == null) R.string.habits_create else R.string.habits_save
                    )
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
        }
    )

    if (newCategory) {
        AlertDialog(
            onDismissRequest = { newCategory = false },
            title = { Text(stringResource(R.string.habits_new_category)) },
            text = {
                OutlinedTextField(
                    value = newCategoryName,
                    onValueChange = { newCategoryName = it.take(40) },
                    label = { Text(stringResource(R.string.habits_category_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = workspace ?: return@TextButton
                        onCreateCategory(target.id, newCategoryName.trim()) { created ->
                            categoryId = created
                        }
                        newCategoryName = ""
                        newCategory = false
                    },
                    enabled = newCategoryName.isNotBlank() && workspace != null
                ) {
                    Text(stringResource(R.string.habits_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { newCategory = false }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }

    if (managingCategories) {
        CategoriesDialog(
            categories = categories,
            myUserId = myUserId,
            onDismiss = { managingCategories = false },
            onRename = onRenameCategory,
            onDelete = { id ->
                if (categoryId == id) categoryId = null
                onDeleteCategory(id)
            }
        )
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FrequencyChips(value: HabitFrequency, onChange: (HabitFrequency) -> Unit) {
    val options = listOf(
        HabitFrequency.DAILY to R.string.habits_freq_daily,
        HabitFrequency.WEEKLY to R.string.habits_freq_weekly,
        HabitFrequency.MONTHLY to R.string.habits_freq_monthly,
        HabitFrequency.CUSTOM to R.string.habits_freq_custom
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (freq, label) ->
            FilterChip(
                selected = value == freq,
                onClick = { onChange(freq) },
                label = { Text(stringResource(label)) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeekdayChips(selected: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val labels = (1..7).map { day ->
        DayOfWeek.of(day).getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val day = index + 1
            FilterChip(
                selected = day in selected,
                onClick = {
                    onChange(if (day in selected) selected - day else selected + day)
                },
                label = { Text(label) }
            )
        }
    }
}

@Composable
private fun CategoriesDialog(
    categories: List<HabitCategory>,
    myUserId: String?,
    onDismiss: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    var renaming by remember { mutableStateOf<HabitCategory?>(null) }
    var renamingName by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<HabitCategory?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.habits_manage_categories)) },
        text = {
            if (categories.isEmpty()) {
                Text(stringResource(R.string.habits_no_categories))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { category ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(category.name)
                            if (category.ownerUserId == myUserId) {
                                Row {
                                    IconButton(
                                        onClick = {
                                            renaming = category
                                            renamingName = category.name
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.Edit,
                                            contentDescription = stringResource(R.string.habits_rename)
                                        )
                                    }
                                    IconButton(onClick = { deleting = category }) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = stringResource(R.string.habits_delete_category)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.habits_close))
            }
        }
    )

    renaming?.let { category ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.habits_rename)) },
            text = {
                OutlinedTextField(
                    value = renamingName,
                    onValueChange = { renamingName = it.take(40) },
                    label = { Text(stringResource(R.string.habits_category_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRename(category.id, renamingName.trim())
                        renaming = null
                    },
                    enabled = renamingName.isNotBlank()
                ) {
                    Text(stringResource(R.string.habits_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }

    deleting?.let { category ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.habits_delete_category)) },
            text = { Text(stringResource(R.string.habits_delete_category_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(category.id)
                        deleting = null
                    }
                ) {
                    Text(stringResource(R.string.habits_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.habits_close))
                }
            }
        )
    }
}
