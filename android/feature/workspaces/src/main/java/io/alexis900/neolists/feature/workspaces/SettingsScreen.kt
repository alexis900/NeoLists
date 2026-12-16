package io.alexis900.neolists.feature.workspaces

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.domain.ExportDocument
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.alexis900.neolists.core.model.AppLanguage
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.QuickAddActionPreference
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.WeekStart

internal enum class SettingsSection(@StringRes val titleRes: Int) {
    ACCOUNT(R.string.settings_account),
    PREFERENCES(R.string.settings_preferences),
    NAVIGATION(R.string.settings_navigation),
    QUICK_ADD(R.string.settings_quick_add_title),
    REMINDERS(R.string.settings_reminders),
    SECURITY(R.string.settings_security),
    STATISTICS(R.string.settings_statistics),
    HELP(R.string.settings_help),
    ABOUT(R.string.settings_about),
    ADMIN(R.string.settings_admin)
}

@Composable
internal fun reminderRepeatLabel(minutes: Int): String = when (minutes) {
    0 -> stringResource(R.string.settings_reminder_repeat_off)
    30 -> stringResource(R.string.settings_reminder_repeat_30m)
    60 -> stringResource(R.string.settings_reminder_repeat_1h)
    120 -> stringResource(R.string.settings_reminder_repeat_2h)
    240 -> stringResource(R.string.settings_reminder_repeat_4h)
    480 -> stringResource(R.string.settings_reminder_repeat_8h)
    else -> "$minutes min"
}

/** Account, preferences, reminders, security and app details, split into sections. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    appVersion: String,
    appCommit: String,
    biometricEnabled: Boolean,
    biometricAvailable: Boolean,
    biometricTimeoutSeconds: Int,
    onBiometricTimeoutChange: (Int) -> Unit,
    reminderRepeatMinutes: Int,
    onReminderRepeatChange: (Int) -> Unit,
    defaultDueHour: Int,
    onDefaultDueHourChange: (Int) -> Unit,
    weekStart: WeekStart,
    onWeekStartChange: (WeekStart) -> Unit,
    defaultTaskView: DefaultTaskView,
    onDefaultTaskViewChange: (DefaultTaskView) -> Unit,
    quietHoursEnabled: Boolean,
    onQuietHoursEnabledChange: (Boolean) -> Unit,
    quietHoursStart: Int,
    quietHoursEnd: Int,
    onQuietHoursChange: (Int, Int) -> Unit,
    notificationSound: Boolean,
    onNotificationSoundChange: (Boolean) -> Unit,
    notificationVibration: Boolean,
    onNotificationVibrationChange: (Boolean) -> Unit,
    wifiOnlySync: Boolean,
    onWifiOnlySyncChange: (Boolean) -> Unit,
    textScale: String,
    onTextScaleChange: (String) -> Unit,
    oledBlack: Boolean,
    onOledBlackChange: (Boolean) -> Unit,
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
    quickAddActions: List<QuickAddActionPreference>,
    onQuickAddActionsChange: (List<QuickAddActionPreference>) -> Unit,
    onResetQuickAddActions: () -> Unit,
    relativeDates: Boolean,
    onRelativeDatesChange: (Boolean) -> Unit,
    dayStartHour: Int,
    onDayStartHourChange: (Int) -> Unit,
    trustUserCa: Boolean,
    onTrustUserCaChange: (Boolean) -> Unit,
    timeFormat: TimeFormat,
    onTimeFormatChange: (TimeFormat) -> Unit,
    dateFormat: DateFormat,
    onDateFormatChange: (DateFormat) -> Unit,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    theme: String,
    onThemeChange: (String) -> Unit,
    accentColor: String,
    onAccentColorChange: (String) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onLockNow: () -> Unit,
    viewModel: WorkspacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var section by remember { mutableStateOf<SettingsSection?>(null) }

    LaunchedEffect(state.exportDocument) {
        state.exportDocument?.let { document ->
            shareExport(context, document)
            viewModel.clearExport()
        }
    }

    LaunchedEffect(state.purgeMessage) {
        state.purgeMessage?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            viewModel.clearPurgeMessage()
        }
    }

    LaunchedEffect(state.restoreMessage) {
        state.restoreMessage?.let { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            viewModel.clearRestoreMessage()
        }
    }

    BackHandler(enabled = section != null) { section = null }

    Scaffold(
        // The home Scaffold already applies the bottom navigation insets.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(section?.titleRes ?: R.string.settings_title))
                },
                navigationIcon = {
                    if (section != null) {
                        IconButton(onClick = { section = null }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.settings_back)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        when (section) {
            null -> SettingsMenu(
                state = state,
                theme = theme,
                defaultDueHour = defaultDueHour,
                weekStart = weekStart,
                defaultTaskView = defaultTaskView,
                reminderRepeatMinutes = reminderRepeatMinutes,
                biometricEnabled = biometricEnabled,
                appVersion = appVersion,
                onOpen = { section = it },
                modifier = modifier
            )
            SettingsSection.ACCOUNT -> AccountSection(
                state = state,
                trustUserCa = trustUserCa,
                onTrustUserCaChange = onTrustUserCaChange,
                onChangeServer = viewModel::changeServer,
                onSignOut = viewModel::logout,
                modifier = modifier
            )
            SettingsSection.PREFERENCES -> PreferencesSection(
                theme = theme,
                onThemeChange = onThemeChange,
                accentColor = accentColor,
                onAccentColorChange = onAccentColorChange,
                defaultDueHour = defaultDueHour,
                onDefaultDueHourChange = onDefaultDueHourChange,
                weekStart = weekStart,
                onWeekStartChange = onWeekStartChange,
                defaultTaskView = defaultTaskView,
                onDefaultTaskViewChange = onDefaultTaskViewChange,
                timeFormat = timeFormat,
                onTimeFormatChange = onTimeFormatChange,
                dateFormat = dateFormat,
                onDateFormatChange = onDateFormatChange,
                language = language,
                onLanguageChange = onLanguageChange,
                wifiOnlySync = wifiOnlySync,
                onWifiOnlySyncChange = onWifiOnlySyncChange,
                textScale = textScale,
                onTextScaleChange = onTextScaleChange,
                oledBlack = oledBlack,
                onOledBlackChange = onOledBlackChange,
                relativeDates = relativeDates,
                onRelativeDatesChange = onRelativeDatesChange,
                dayStartHour = dayStartHour,
                onDayStartHourChange = onDayStartHourChange,
                modifier = modifier
            )
            SettingsSection.NAVIGATION -> NavigationSection(
                hiddenNavTabs = hiddenNavTabs,
                onNavTabHiddenChange = onNavTabHiddenChange,
                onAllNavTabsHiddenChange = onAllNavTabsHiddenChange,
                navTaskBadge = navTaskBadge,
                onNavTaskBadgeChange = onNavTaskBadgeChange,
                navTabOrder = navTabOrder,
                onNavTabOrderChange = onNavTabOrderChange,
                fabPosition = fabPosition,
                onFabPositionChange = onFabPositionChange,
                onResetNavigation = onResetNavigation,
                modifier = modifier
            )
            SettingsSection.QUICK_ADD -> QuickAddSection(
                quickAddActions = quickAddActions,
                onQuickAddActionsChange = onQuickAddActionsChange,
                onResetQuickAddActions = onResetQuickAddActions,
                modifier = modifier
            )
            SettingsSection.REMINDERS -> RemindersSection(
                reminderRepeatMinutes = reminderRepeatMinutes,
                onReminderRepeatChange = onReminderRepeatChange,
                quietHoursEnabled = quietHoursEnabled,
                onQuietHoursEnabledChange = onQuietHoursEnabledChange,
                quietHoursStart = quietHoursStart,
                quietHoursEnd = quietHoursEnd,
                onQuietHoursChange = onQuietHoursChange,
                notificationSound = notificationSound,
                onNotificationSoundChange = onNotificationSoundChange,
                notificationVibration = notificationVibration,
                onNotificationVibrationChange = onNotificationVibrationChange,
                modifier = modifier
            )
            SettingsSection.SECURITY -> SecuritySection(
                biometricEnabled = biometricEnabled,
                biometricAvailable = biometricAvailable,
                biometricTimeoutSeconds = biometricTimeoutSeconds,
                onBiometricTimeoutChange = onBiometricTimeoutChange,
                onEnableBiometric = onEnableBiometric,
                onDisableBiometric = onDisableBiometric,
                onLockNow = onLockNow,
                modifier = modifier
            )
            SettingsSection.STATISTICS -> StatisticsSection(modifier = modifier)
            SettingsSection.HELP -> HelpSection(language = language, modifier = modifier)
            SettingsSection.ADMIN -> AdminSection(
                workspaces = state.workspaces,
                onPurge = viewModel::purge,
                modifier = modifier
            )
            SettingsSection.ABOUT -> AboutSection(
                appVersion = appVersion,
                appCommit = appCommit,
                state = state,
                completion = state.completion,
                onExport = viewModel::export,
                onRestore = viewModel::restoreBackup,
                onSyncNow = viewModel::syncNow,
                onResync = viewModel::resyncFromScratch,
                onDismissConflict = viewModel::dismissConflict,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun SettingsMenu(
    state: WorkspacesUiState,
    theme: String,
    defaultDueHour: Int,
    weekStart: WeekStart,
    defaultTaskView: DefaultTaskView,
    reminderRepeatMinutes: Int,
    biometricEnabled: Boolean,
    appVersion: String,
    onOpen: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val session = state.session
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            SettingsRow(
                icon = Icons.Rounded.Person,
                title = stringResource(R.string.settings_account),
                subtitle = if (session != null) {
                    listOfNotNull(
                        session.displayName.takeIf { it.isNotBlank() },
                        session.email
                    ).joinToString(" · ")
                } else {
                    stringResource(R.string.settings_account)
                },
                onClick = { onOpen(SettingsSection.ACCOUNT) }
            )
        }
        item { SettingsSectionHeader(stringResource(R.string.settings_section_personalization)) }
        item {
            SettingsRow(
                icon = Icons.Rounded.Palette,
                title = stringResource(R.string.settings_preferences),
                subtitle = stringResource(
                    R.string.settings_preferences_summary,
                    themeLabel(theme),
                    "%02d:00".format(defaultDueHour),
                    weekStartLabel(weekStart),
                    defaultTaskViewLabel(defaultTaskView)
                ),
                onClick = { onOpen(SettingsSection.PREFERENCES) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Menu,
                title = stringResource(R.string.settings_navigation),
                subtitle = stringResource(R.string.settings_navigation_summary),
                onClick = { onOpen(SettingsSection.NAVIGATION) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Add,
                title = stringResource(R.string.settings_quick_add_title),
                subtitle = stringResource(R.string.settings_quick_add_summary),
                onClick = { onOpen(SettingsSection.QUICK_ADD) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.TaskAlt,
                title = stringResource(R.string.settings_statistics),
                subtitle = stringResource(R.string.settings_statistics_summary),
                onClick = { onOpen(SettingsSection.STATISTICS) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Notifications,
                title = stringResource(R.string.settings_reminders),
                subtitle = reminderRepeatLabel(reminderRepeatMinutes),
                onClick = { onOpen(SettingsSection.REMINDERS) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Lock,
                title = stringResource(R.string.settings_security),
                subtitle = stringResource(
                    if (biometricEnabled) {
                        R.string.settings_security_summary_on
                    } else {
                        R.string.settings_security_summary_off
                    }
                ),
                onClick = { onOpen(SettingsSection.SECURITY) }
            )
        }
        item { SettingsSectionHeader(stringResource(R.string.settings_section_system)) }
        item {
            SettingsRow(
                icon = Icons.Rounded.AdminPanelSettings,
                title = stringResource(R.string.settings_admin),
                subtitle = stringResource(R.string.settings_admin_summary),
                onClick = { onOpen(SettingsSection.ADMIN) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Info,
                title = stringResource(R.string.settings_help),
                subtitle = stringResource(R.string.settings_help_summary),
                onClick = { onOpen(SettingsSection.HELP) }
            )
        }
        item {
            SettingsRow(
                icon = Icons.Rounded.Info,
                title = stringResource(R.string.settings_about),
                subtitle = stringResource(R.string.settings_about_summary, appVersion),
                onClick = { onOpen(SettingsSection.ABOUT) }
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 0.dp)
    )
}

@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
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
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun themeLabel(theme: String): String = when (theme) {
    "light" -> stringResource(R.string.settings_theme_light)
    "dark" -> stringResource(R.string.settings_theme_dark)
    else -> stringResource(R.string.settings_theme_system)
}

@Composable
internal fun weekStartLabel(value: WeekStart): String = when (value) {
    WeekStart.MONDAY -> stringResource(R.string.settings_week_start_monday)
    WeekStart.SUNDAY -> stringResource(R.string.settings_week_start_sunday)
}

@Composable
internal fun defaultTaskViewLabel(value: DefaultTaskView): String = when (value) {
    DefaultTaskView.TODAY -> stringResource(R.string.settings_default_view_today)
    DefaultTaskView.ALL -> stringResource(R.string.settings_default_view_all)
    DefaultTaskView.CALENDAR -> stringResource(R.string.settings_default_view_calendar)
}
