package io.alexis900.neolists.core.data

import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.domain.SettingsRepository
import io.alexis900.neolists.core.model.AppLanguage
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.WeekStart
import io.alexis900.neolists.core.network.NeoListApi
import io.alexis900.neolists.core.network.UpdatePreferencesRequestDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val sessionStore: SessionStore,
    private val api: NeoListApi
) : SettingsRepository {
    override val defaultDueHourFlow: Flow<Int> = sessionStore.defaultDueHourFlow

    override val weekStartFlow: Flow<WeekStart> =
        sessionStore.weekStartFlow.map(WeekStart::fromWire)

    override val defaultTaskViewFlow: Flow<DefaultTaskView> =
        sessionStore.defaultTaskViewFlow.map(DefaultTaskView::fromWire)

    override val quietHoursEnabledFlow: Flow<Boolean> = sessionStore.quietHoursEnabledFlow
    override val quietHoursStartFlow: Flow<Int> = sessionStore.quietHoursStartFlow
    override val quietHoursEndFlow: Flow<Int> = sessionStore.quietHoursEndFlow
    override val notificationSoundFlow: Flow<Boolean> = sessionStore.notificationSoundFlow
    override val notificationVibrationFlow: Flow<Boolean> = sessionStore.notificationVibrationFlow
    override val timeFormatFlow: Flow<TimeFormat> =
        sessionStore.timeFormatFlow.map(TimeFormat::fromWire)
    override val dateFormatFlow: Flow<DateFormat> =
        sessionStore.dateFormatFlow.map(DateFormat::fromWire)
    override val languageFlow: Flow<AppLanguage> =
        sessionStore.languageFlow.map(AppLanguage::fromWire)

    override val wifiOnlySyncFlow: Flow<Boolean> = sessionStore.wifiOnlySyncFlow
    override val textScaleFlow: Flow<String> = sessionStore.textScaleFlow
    override val oledBlackFlow: Flow<Boolean> = sessionStore.oledBlackFlow
    override val hiddenNavTabsFlow: Flow<Set<String>> = sessionStore.hiddenNavTabsFlow
    override val navTaskBadgeFlow: Flow<Boolean> = sessionStore.navTaskBadgeFlow
    override val navTabOrderFlow: Flow<List<String>> = sessionStore.navTabOrderFlow
    override val fabPositionFlow: Flow<String> = sessionStore.fabPositionFlow
    override val quickAddActionsFlow: Flow<List<io.alexis900.neolists.core.model.QuickAddActionPreference>> =
        sessionStore.quickAddActionsFlow
    override val dayStartHourFlow: Flow<Int> = sessionStore.dayStartHourFlow

    override suspend fun setDefaultDueHour(hour: Int) {
        sessionStore.setDefaultDueHour(hour)
        pushBestEffort()
    }

    override suspend fun setWeekStart(value: WeekStart) {
        sessionStore.setWeekStart(value.wire)
        pushBestEffort()
    }

    override suspend fun setDefaultTaskView(value: DefaultTaskView) {
        sessionStore.setDefaultTaskView(value.wire)
        pushBestEffort()
    }

    override suspend fun setQuietHoursEnabled(enabled: Boolean) {
        sessionStore.setQuietHoursEnabled(enabled)
        pushBestEffort()
    }

    override suspend fun setQuietHours(start: Int, end: Int) {
        sessionStore.setQuietHours(start, end)
        pushBestEffort()
    }

    override suspend fun setNotificationSound(enabled: Boolean) {
        sessionStore.setNotificationSound(enabled)
        pushBestEffort()
    }

    override suspend fun setNotificationVibration(enabled: Boolean) {
        sessionStore.setNotificationVibration(enabled)
        pushBestEffort()
    }

    override suspend fun setTimeFormat(value: TimeFormat) {
        sessionStore.setTimeFormat(value.wire)
        pushBestEffort()
    }

    override suspend fun setDateFormat(value: DateFormat) {
        sessionStore.setDateFormat(value.wire)
        pushBestEffort()
    }

    override suspend fun setWifiOnlySync(enabled: Boolean) {
        sessionStore.setWifiOnlySync(enabled)
    }

    override suspend fun setTextScale(scale: String) {
        sessionStore.setTextScale(scale)
    }

    override suspend fun setOledBlack(enabled: Boolean) {
        sessionStore.setOledBlack(enabled)
    }

    override suspend fun setHiddenNavTab(tab: String, hidden: Boolean) {
        sessionStore.setHiddenNavTab(tab, hidden)
        pushBestEffort()
    }

    override suspend fun setHiddenNavTabs(tabs: Set<String>) {
        sessionStore.setHiddenNavTabs(tabs)
        pushBestEffort()
    }

    override suspend fun setNavTaskBadge(enabled: Boolean) {
        sessionStore.setNavTaskBadge(enabled)
        pushBestEffort()
    }

    override suspend fun setNavTabOrder(order: List<String>) {
        sessionStore.setNavTabOrder(order)
        pushBestEffort()
    }

    override suspend fun setFabPosition(position: String) {
        sessionStore.setFabPosition(position)
        pushBestEffort()
    }

    override suspend fun setQuickAddActions(
        actions: List<io.alexis900.neolists.core.model.QuickAddActionPreference>
    ) {
        sessionStore.setQuickAddActionsRaw(io.alexis900.neolists.core.model.QuickAddConfig.format(actions))
        pushBestEffort()
    }

    override suspend fun resetQuickAddActions() {
        sessionStore.setQuickAddActionsRaw(io.alexis900.neolists.core.model.QuickAddConfig.DEFAULT_WIRE)
        pushBestEffort()
    }

    override suspend fun resetNavigationPreferences() {
        sessionStore.setNavTabOrder(listOf("tasks", "habits", "lists", "spaces"))
        sessionStore.setHiddenNavTabs(emptySet())
        sessionStore.setNavTaskBadge(true)
        sessionStore.setFabPosition("right")
        pushBestEffort()
    }

    override suspend fun setDayStartHour(hour: Int) {
        sessionStore.setDayStartHour(hour)
        pushBestEffort()
    }

    override suspend fun setLanguage(value: AppLanguage) {
        sessionStore.setLanguage(value.wire)
        pushBestEffort()
    }

    override suspend fun refresh(): Result<Unit> = runCatching {
        val remote = api.preferences()
        sessionStore.setDefaultDueHour(remote.defaultDueHour)
        sessionStore.setWeekStart(remote.weekStart)
        sessionStore.setDefaultTaskView(remote.defaultTaskView)
        sessionStore.setQuietHoursEnabled(remote.quietHoursEnabled)
        sessionStore.setQuietHours(remote.quietHoursStart, remote.quietHoursEnd)
        sessionStore.setNotificationSound(remote.notificationSound)
        sessionStore.setNotificationVibration(remote.notificationVibration)
        sessionStore.setTimeFormat(remote.timeFormat)
        sessionStore.setDateFormat(remote.dateFormat)
        sessionStore.setLanguage(remote.language)
        sessionStore.setNavTabOrder(remote.navTabOrder.split(',').map { it.trim() })
        sessionStore.setHiddenNavTabs(remote.hiddenNavTabs.split(',').map { it.trim() }.toSet())
        sessionStore.setNavTaskBadge(remote.navTaskBadge)
        sessionStore.setFabPosition(remote.fabPosition)
        sessionStore.setQuickAddActionsRaw(
            io.alexis900.neolists.core.model.QuickAddConfig.format(
                io.alexis900.neolists.core.model.QuickAddConfig.parse(remote.quickAddActions)
            )
        )
    }

    private suspend fun pushBestEffort() {
        runCatching {
            api.updatePreferences(
                UpdatePreferencesRequestDto(
                    theme = sessionStore.getTheme(),
                    defaultDueHour = sessionStore.getDefaultDueHour(),
                    weekStart = sessionStore.getWeekStart(),
                    defaultTaskView = sessionStore.getDefaultTaskView(),
                    quietHoursEnabled = sessionStore.getQuietHoursEnabled(),
                    quietHoursStart = sessionStore.getQuietHoursStart(),
                    quietHoursEnd = sessionStore.getQuietHoursEnd(),
                    notificationSound = sessionStore.getNotificationSound(),
                    notificationVibration = sessionStore.getNotificationVibration(),
                    timeFormat = sessionStore.getTimeFormat(),
                    dateFormat = sessionStore.getDateFormat(),
                    language = sessionStore.getLanguage(),
                    accentColor = sessionStore.getAccentColor(),
                    relativeDates = sessionStore.getRelativeDates(),
                    dayStartHour = sessionStore.getDayStartHour(),
                    navTabOrder = sessionStore.getNavTabOrder().joinToString(","),
                    hiddenNavTabs = sessionStore.getHiddenNavTabs().joinToString(","),
                    navTaskBadge = sessionStore.getNavTaskBadge(),
                    fabPosition = sessionStore.getFabPosition(),
                    quickAddActions = io.alexis900.neolists.core.model.QuickAddConfig.format(
                        io.alexis900.neolists.core.model.QuickAddConfig.parse(
                            sessionStore.getQuickAddActionsRaw()
                        )
                    )
                )
            )
        }
    }
}
