package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.alexis900.neolists.core.designsystem.components.NeoHourPickerDialog
import io.alexis900.neolists.core.designsystem.theme.NeoAccents
import io.alexis900.neolists.core.model.AppLanguage
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.WeekStart

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreferencesSection(
    theme: String,
    onThemeChange: (String) -> Unit,
    accentColor: String,
    onAccentColorChange: (String) -> Unit,
    defaultDueHour: Int,
    onDefaultDueHourChange: (Int) -> Unit,
    weekStart: WeekStart,
    onWeekStartChange: (WeekStart) -> Unit,
    defaultTaskView: DefaultTaskView,
    onDefaultTaskViewChange: (DefaultTaskView) -> Unit,
    timeFormat: TimeFormat,
    onTimeFormatChange: (TimeFormat) -> Unit,
    dateFormat: DateFormat,
    onDateFormatChange: (DateFormat) -> Unit,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    wifiOnlySync: Boolean,
    onWifiOnlySyncChange: (Boolean) -> Unit,
    textScale: String,
    onTextScaleChange: (String) -> Unit,
    oledBlack: Boolean,
    onOledBlackChange: (Boolean) -> Unit,
    relativeDates: Boolean,
    onRelativeDatesChange: (Boolean) -> Unit,
    dayStartHour: Int,
    onDayStartHourChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var showHourDialog by remember { mutableStateOf(false) }
    var showDayStartDialog by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_theme),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "system" to R.string.settings_theme_system,
                        "light" to R.string.settings_theme_light,
                        "dark" to R.string.settings_theme_dark
                    ).forEach { (value, label) ->
                        if (theme == value) {
                            Button(onClick = { onThemeChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onThemeChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.settings_text_size),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "small" to R.string.settings_text_size_small,
                        "normal" to R.string.settings_text_size_normal,
                        "large" to R.string.settings_text_size_large
                    ).forEach { (value, label) ->
                        if (textScale == value) {
                            Button(onClick = { onTextScaleChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onTextScaleChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_oled_title),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_oled_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = oledBlack, onCheckedChange = onOledBlackChange)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_relative_dates),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_relative_dates_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = relativeDates, onCheckedChange = onRelativeDatesChange)
                }
                Text(
                    text = stringResource(R.string.settings_sync_section),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_wifi_only),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_wifi_only_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = wifiOnlySync, onCheckedChange = onWifiOnlySyncChange)
                }
                Text(
                    text = stringResource(R.string.settings_accent),
                    style = MaterialTheme.typography.titleSmall
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (NeoAccents.systemAvailable) {
                        val selected = accentColor == NeoAccents.SYSTEM
                        val label = stringResource(R.string.settings_accent_system)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.sweepGradient(
                                        listOf(
                                            Color(0xFFDC4C3E),
                                            Color(0xFFF0B45C),
                                            Color(0xFF058527),
                                            Color(0xFF246FE0),
                                            Color(0xFF7E57C2),
                                            Color(0xFFDC4C3E)
                                        )
                                    )
                                )
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = CircleShape
                                )
                                .semantics { contentDescription = label }
                                .clickable { onAccentColorChange(NeoAccents.SYSTEM) }
                        )
                    }
                    NeoAccents.options.forEach { option ->
                        val selected = option.wire == accentColor
                        val label = accentLabel(option.wire)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(option.light)
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = CircleShape
                                )
                                .semantics { contentDescription = label }
                                .clickable { onAccentColorChange(option.wire) }
                        )
                    }
                }
                Text(
                    text = accentLabel(accentColor),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.settings_day_start),
                    style = MaterialTheme.typography.titleSmall
                )
                OutlinedButton(onClick = { showDayStartDialog = true }) {
                    Text("%02d:00".format(dayStartHour))
                }
                Text(
                    text = stringResource(R.string.settings_default_due_hour),
                    style = MaterialTheme.typography.titleSmall
                )
                OutlinedButton(onClick = { showHourDialog = true }) {
                    Text("%02d:00".format(defaultDueHour))
                }
                Text(
                    text = stringResource(R.string.settings_week_start),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        WeekStart.MONDAY to R.string.settings_week_start_monday,
                        WeekStart.SUNDAY to R.string.settings_week_start_sunday
                    ).forEach { (value, label) ->
                        if (weekStart == value) {
                            Button(onClick = { onWeekStartChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onWeekStartChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.settings_default_view),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DefaultTaskView.TODAY to R.string.settings_default_view_today,
                        DefaultTaskView.ALL to R.string.settings_default_view_all,
                        DefaultTaskView.CALENDAR to R.string.settings_default_view_calendar
                    ).forEach { (value, label) ->
                        if (defaultTaskView == value) {
                            Button(onClick = { onDefaultTaskViewChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onDefaultTaskViewChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.settings_time_format),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        TimeFormat.H24 to R.string.settings_time_format_24h,
                        TimeFormat.H12 to R.string.settings_time_format_12h
                    ).forEach { (value, label) ->
                        if (timeFormat == value) {
                            Button(onClick = { onTimeFormatChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onTimeFormatChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.settings_date_format),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DateFormat.DMY to R.string.settings_date_format_dmy,
                        DateFormat.MDY to R.string.settings_date_format_mdy
                    ).forEach { (value, label) ->
                        if (dateFormat == value) {
                            Button(onClick = { onDateFormatChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onDateFormatChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.settings_language),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppLanguage.SYSTEM to R.string.settings_language_system,
                        AppLanguage.SPANISH to R.string.settings_language_spanish,
                        AppLanguage.ENGLISH to R.string.settings_language_english
                    ).forEach { (value, label) ->
                        if (language == value) {
                            Button(onClick = { onLanguageChange(value) }) {
                                Text(stringResource(label))
                            }
                        } else {
                            OutlinedButton(onClick = { onLanguageChange(value) }) {
                                Text(stringResource(label))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDayStartDialog) {
        NeoHourPickerDialog(
            title = stringResource(R.string.settings_day_start),
            initialHour = dayStartHour,
            dismissLabel = stringResource(R.string.spaces_cancel),
            onDismiss = { showDayStartDialog = false },
            onConfirm = { hour ->
                onDayStartHourChange(hour)
                showDayStartDialog = false
            }
        )
    }

    if (showHourDialog) {
        NeoHourPickerDialog(
            title = stringResource(R.string.settings_default_due_hour),
            initialHour = defaultDueHour,
            dismissLabel = stringResource(R.string.spaces_cancel),
            onDismiss = { showHourDialog = false },
            onConfirm = { hour ->
                onDefaultDueHourChange(hour)
                showHourDialog = false
            }
        )
    }
}

@Composable
internal fun RemindersSection(
    reminderRepeatMinutes: Int,
    onReminderRepeatChange: (Int) -> Unit,
    quietHoursEnabled: Boolean,
    onQuietHoursEnabledChange: (Boolean) -> Unit,
    quietHoursStart: Int,
    quietHoursEnd: Int,
    onQuietHoursChange: (Int, Int) -> Unit,
    notificationSound: Boolean,
    onNotificationSoundChange: (Boolean) -> Unit,
    notificationVibration: Boolean,
    onNotificationVibrationChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showReminderMenu by remember { mutableStateOf(false) }
    var showStartMenu by remember { mutableStateOf(false) }
    var showEndMenu by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_reminders),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(R.string.settings_reminders_repeat),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Box {
                        OutlinedButton(onClick = { showReminderMenu = true }) {
                            Text(reminderRepeatLabel(reminderRepeatMinutes))
                        }
                        DropdownMenu(
                            expanded = showReminderMenu,
                            onDismissRequest = { showReminderMenu = false }
                        ) {
                            listOf(0, 30, 60, 120, 240, 480).forEach { minutes ->
                                DropdownMenuItem(
                                    text = { Text(reminderRepeatLabel(minutes)) },
                                    onClick = {
                                        onReminderRepeatChange(minutes)
                                        showReminderMenu = false
                                    }
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_quiet_hours),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.settings_quiet_hours_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = quietHoursEnabled,
                            onCheckedChange = onQuietHoursEnabledChange
                        )
                    }
                    if (quietHoursEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box {
                                OutlinedButton(onClick = { showStartMenu = true }) {
                                    Text(
                                        stringResource(
                                            R.string.settings_quiet_hours_from,
                                            "%02d:00".format(quietHoursStart)
                                        )
                                    )
                                }
                                DropdownMenu(
                                    expanded = showStartMenu,
                                    onDismissRequest = { showStartMenu = false }
                                ) {
                                    (0..23).forEach { hour ->
                                        DropdownMenuItem(
                                            text = { Text("%02d:00".format(hour)) },
                                            onClick = {
                                                onQuietHoursChange(hour, quietHoursEnd)
                                                showStartMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                            Box {
                                OutlinedButton(onClick = { showEndMenu = true }) {
                                    Text(
                                        stringResource(
                                            R.string.settings_quiet_hours_to,
                                            "%02d:00".format(quietHoursEnd)
                                        )
                                    )
                                }
                                DropdownMenu(
                                    expanded = showEndMenu,
                                    onDismissRequest = { showEndMenu = false }
                                ) {
                                    (0..23).forEach { hour ->
                                        DropdownMenuItem(
                                            text = { Text("%02d:00".format(hour)) },
                                            onClick = {
                                                onQuietHoursChange(quietHoursStart, hour)
                                                showEndMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_notification_sound),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = notificationSound,
                            onCheckedChange = onNotificationSoundChange
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_notification_vibration),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = notificationVibration,
                            onCheckedChange = onNotificationVibrationChange
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_reminders_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

}

@Composable
private fun accentLabel(wire: String): String = stringResource(
    when (wire) {
        "system" -> R.string.settings_accent_system
        "emerald" -> R.string.settings_accent_emerald
        "blue" -> R.string.settings_accent_blue
        "indigo" -> R.string.settings_accent_indigo
        "violet" -> R.string.settings_accent_violet
        "amber" -> R.string.settings_accent_amber
        "rose" -> R.string.settings_accent_rose
        "teal" -> R.string.settings_accent_teal
        else -> R.string.settings_accent_coral
    }
)
