package io.alexis900.neolists.core.domain

import io.alexis900.neolists.core.model.CreatedInvite
import io.alexis900.neolists.core.model.AppLanguage
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.Label
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.PendingInvitation
import io.alexis900.neolists.core.model.ServerInfo
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Habit
import io.alexis900.neolists.core.model.HabitCategory
import io.alexis900.neolists.core.model.HabitCompletion
import io.alexis900.neolists.core.model.HabitDraft
import io.alexis900.neolists.core.model.HabitKind
import io.alexis900.neolists.core.model.HabitReminder
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskCompletionSummary
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.TaskRecurrence
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.WeekStart
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

interface AuthRepository {
    val sessionFlow: Flow<UserSession?>

    /** Last server URL chosen on the setup screen, or null on first launch. */
    val configuredServerUrlFlow: Flow<String?>

    /** Device-local: trust user-installed CA certificates for the server TLS connection. */
    val trustUserCaFlow: Flow<Boolean>

    suspend fun setTrustUserCa(enabled: Boolean)

    suspend fun setConfiguredServerUrl(raw: String): Result<String>

    suspend fun register(
        serverUrl: String,
        email: String,
        password: String,
        displayName: String
    ): Result<UserSession>

    suspend fun login(
        serverUrl: String,
        email: String,
        password: String
    ): Result<UserSession>

    /** Providers the server advertises (`local_password`, `oidc_neoid`). */
    suspend fun availableAuthProviders(serverUrl: String): Result<List<String>>

    suspend fun linkedAuthProviders(): Result<List<String>>

    /**
     * Switches to another server URL. Existing credentials and local data are
     * never sent to the new host; the user must sign in again.
     */
    suspend fun changeServer(raw: String): Result<Unit>

    /** NeoID profile image proxied by the server, or null when there is none. */
    suspend fun loadAvatar(): Result<ByteArray?>

    /**
     * Runs the OIDC Authorization Code + PKCE flow. [launchBrowser] receives the
     * authorization URL and must open it in a Custom Tab/External browser.
     */
    suspend fun loginWithNeoId(
        serverUrl: String,
        launchBrowser: (String) -> Unit
    ): Result<UserSession>

    suspend fun logout()
}

interface PreferencesRepository {
    val themeFlow: Flow<String>
    val accentColorFlow: Flow<String>
    val relativeDatesFlow: Flow<Boolean>

    suspend fun setTheme(theme: String): Result<Unit>

    suspend fun setAccentColor(accent: String): Result<Unit>

    suspend fun setRelativeDates(enabled: Boolean): Result<Unit>

    suspend fun setDayStartHour(hour: Int): Result<Unit>

    /** Pulls the account preferences from the server. */
    suspend fun refresh(): Result<Unit>
}

/** Device-local task preferences (default due hour, week start, initial view). */
interface SettingsRepository {
    val defaultDueHourFlow: Flow<Int>
    val weekStartFlow: Flow<WeekStart>
    val defaultTaskViewFlow: Flow<DefaultTaskView>
    val quietHoursEnabledFlow: Flow<Boolean>
    val quietHoursStartFlow: Flow<Int>
    val quietHoursEndFlow: Flow<Int>
    val notificationSoundFlow: Flow<Boolean>
    val notificationVibrationFlow: Flow<Boolean>
    val timeFormatFlow: Flow<TimeFormat>
    val dateFormatFlow: Flow<DateFormat>
    val languageFlow: Flow<AppLanguage>
    val wifiOnlySyncFlow: Flow<Boolean>
    val textScaleFlow: Flow<String>
    val oledBlackFlow: Flow<Boolean>
    val hiddenNavTabsFlow: Flow<Set<String>>
    val navTaskBadgeFlow: Flow<Boolean>
    val navTabOrderFlow: Flow<List<String>>
    val fabPositionFlow: Flow<String>
    val quickAddActionsFlow: Flow<List<io.alexis900.neolists.core.model.QuickAddActionPreference>>
    val dayStartHourFlow: Flow<Int>

    suspend fun setDefaultDueHour(hour: Int)
    suspend fun setWeekStart(value: WeekStart)
    suspend fun setDefaultTaskView(value: DefaultTaskView)
    suspend fun setQuietHoursEnabled(enabled: Boolean)
    suspend fun setQuietHours(start: Int, end: Int)
    suspend fun setNotificationSound(enabled: Boolean)
    suspend fun setNotificationVibration(enabled: Boolean)
    suspend fun setTimeFormat(value: TimeFormat)
    suspend fun setDateFormat(value: DateFormat)
    suspend fun setLanguage(value: AppLanguage)
    suspend fun setWifiOnlySync(enabled: Boolean)
    suspend fun setTextScale(scale: String)
    suspend fun setOledBlack(enabled: Boolean)
    suspend fun setHiddenNavTab(tab: String, hidden: Boolean)
    suspend fun setHiddenNavTabs(tabs: Set<String>)
    suspend fun setNavTaskBadge(enabled: Boolean)
    suspend fun setNavTabOrder(order: List<String>)
    suspend fun setFabPosition(position: String)
    suspend fun resetNavigationPreferences()
    suspend fun setQuickAddActions(actions: List<io.alexis900.neolists.core.model.QuickAddActionPreference>)
    suspend fun resetQuickAddActions()
    suspend fun setDayStartHour(hour: Int)

    /** Pulls the server preferences into the local cache. */
    suspend fun refresh(): Result<Unit>
}

interface WorkspaceRepository {
    fun observeWorkspaces(): Flow<List<Workspace>>
    fun observeMembers(workspaceId: String): Flow<List<WorkspaceMember>>
    fun observeAllMembers(): Flow<List<WorkspaceMember>>

    /** Bytes of another member's profile image, or null when there is none. */
    suspend fun loadMemberAvatar(workspaceId: String, userId: String): Result<ByteArray?>

    /** Refreshes the member rows (including avatar availability) from the server. */
    suspend fun refreshMembers(workspaceId: String): Result<Unit>

    suspend fun createSharedWorkspace(name: String, iconKey: String = "home"): Result<Workspace>
    suspend fun createInvitation(
        workspaceId: String,
        invitedEmail: String?,
        role: WorkspaceRole = WorkspaceRole.MEMBER
    ): Result<CreatedInvite>

    suspend fun acceptInvitation(inviteCode: String): Result<Workspace>
    /** Renames a shared workspace (owner/admin). */
    suspend fun renameWorkspace(workspaceId: String, name: String): Result<Workspace>
    /** Lists pending invitations (owner/admin). */
    suspend fun listInvitations(workspaceId: String): Result<List<PendingInvitation>>
    /** Revokes a pending invitation (owner/admin). */
    suspend fun revokeInvitation(workspaceId: String, invitationId: String): Result<Unit>
    /** Hands the workspace over to another member (owner only). */
    suspend fun transferOwnership(workspaceId: String, targetUserId: String): Result<Workspace>
    /** Soft-deletes a shared workspace owned by the caller and purges it locally. */
    suspend fun deleteWorkspace(workspaceId: String): Result<Unit>
    suspend fun removeMember(workspaceId: String, targetUserId: String): Result<Unit>
    suspend fun refreshWorkspacesFromServer(): Result<Unit>

    /** Wipes a whole data category of a space; owners and admins only. */
    suspend fun purge(workspaceId: String, scope: io.alexis900.neolists.core.model.PurgeScope): Result<Int>
}

interface TaskRepository {
    fun observeOpenTasks(workspaceId: String?): Flow<List<Task>>

    /** Completed tasks, newest first, capped at [limit]. */
    fun observeCompletedTasks(
        workspaceId: String?,
        limit: Int
    ): Flow<List<Task>>

    /** All subtasks (open and completed) for progress and detail. */
    fun observeSubtasks(workspaceId: String?): Flow<List<Task>>

    /** Every live task for local statistics. */
    fun observeAllTasks(): Flow<List<Task>>

    /** How many tasks were completed today, this week and this month. */
    fun observeCompletionSummary(): Flow<TaskCompletionSummary>

    /** Soft-deleted tasks, newest first, for the trash view. */
    fun observeDeletedTasks(workspaceId: String?): Flow<List<Task>>

    /** Top-level tasks with a due date in [startMillis, endMillis), for the calendar. */
    fun observeTasksDueBetween(
        workspaceId: String?,
        startMillis: Long,
        endMillis: Long
    ): Flow<List<Task>>

    suspend fun createTask(
        workspaceId: String,
        title: String,
        notes: String = "",
        priority: TaskPriority = TaskPriority.NONE,
        dueAtMillis: Long? = null,
        assignedToUserId: String? = null,
        labelIds: List<String> = emptyList(),
        parentTaskId: String? = null,
        recurrence: TaskRecurrence? = null,
        deadlineAtMillis: Long? = null,
        reminderAtMillis: Long? = null,
        locationName: String? = null,
        attachmentUrl: String? = null
    ): Result<String>

    suspend fun toggleTaskCompleted(taskId: String): Result<Unit>

    /** Restores a soft-deleted task and queues the sync operation. */
    suspend fun restoreTask(taskId: String): Result<Unit>

    suspend fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?,
        labelIds: List<String> = emptyList(),
        recurrence: TaskRecurrence? = null,
        deadlineAtMillis: Long? = null,
        reminderAtMillis: Long? = null,
        locationName: String? = null,
        attachmentUrl: String? = null
    ): Result<Unit>

    suspend fun deleteTask(taskId: String): Result<Unit>

    /** Persists the given visible order as the tasks' positions. */
    suspend fun reorderTasks(orderedIds: List<String>): Result<Unit>
}

interface HabitTrackerRepository {
    fun observeHabits(workspaceId: String): Flow<List<Habit>>

    /** Every live habit across the caller's workspaces. */
    fun observeAllHabits(): Flow<List<Habit>>

    fun observeCompletions(workspaceId: String, from: LocalDate, to: LocalDate): Flow<List<HabitCompletion>>

    /** Progress of every workspace in the window, for the aggregated screen. */
    fun observeCompletionsBetween(from: LocalDate, to: LocalDate): Flow<List<HabitCompletion>>

    fun observeCompletionsForHabit(habitId: String): Flow<List<HabitCompletion>>

    fun observeCategories(workspaceId: String): Flow<List<HabitCategory>>

    fun observeAllCategories(): Flow<List<HabitCategory>>

    suspend fun createHabit(draft: HabitDraft): Result<String>

    suspend fun updateHabit(habitId: String, draft: HabitDraft): Result<Unit>

    suspend fun deleteHabit(habitId: String): Result<Unit>

    /**
     * Records [amount] for the habit on [completedOn]. Records are additive, so
     * calling it twice on the same day sums up; only the author can undo it.
     */
    suspend fun recordCompletion(
        habitId: String,
        amount: Int,
        completedOn: LocalDate = LocalDate.now(),
        note: String? = null
    ): Result<String>

    /** Corrects the amount or note of one of the caller's own records. */
    suspend fun updateCompletion(
        completionId: String,
        amount: Int,
        note: String?
    ): Result<Unit>

    suspend fun deleteCompletion(completionId: String): Result<Unit>

    suspend fun createCategory(
        workspaceId: String,
        name: String,
        colorKey: String = "emerald"
    ): Result<String>

    suspend fun updateCategory(
        categoryId: String,
        name: String,
        colorKey: String = "emerald"
    ): Result<Unit>

    suspend fun deleteCategory(categoryId: String): Result<Unit>

    /** Local reminder of one habit; each device keeps its own. */
    fun observeReminder(habitId: String): Flow<HabitReminder?>

    /** Saves the reminder and reschedules its alarm (or cancels it when disabled). */
    suspend fun setReminder(
        habitId: String,
        hour: Int,
        minute: Int,
        days: Set<Int>,
        enabled: Boolean
    ): Result<Unit>

    suspend fun clearReminder(habitId: String): Result<Unit>
}

interface LabelRepository {
    fun observeLabels(workspaceId: String?): Flow<List<Label>>

    suspend fun createLabel(
        workspaceId: String,
        name: String,
        colorKey: String
    ): Result<String>

    suspend fun updateLabel(
        labelId: String,
        name: String,
        colorKey: String
    ): Result<Unit>

    suspend fun deleteLabel(labelId: String): Result<Unit>
}

interface ListRepository {
    fun observeLists(workspaceId: String?): Flow<List<TaskList>>
    fun observeList(listId: String): Flow<TaskList?>
    fun observeListItems(listId: String): Flow<List<ListItem>>

    suspend fun createList(
        workspaceId: String,
        title: String,
        kind: ListKind
    ): Result<String>

    suspend fun deleteList(listId: String): Result<Unit>

    suspend fun addListItem(
        listId: String,
        workspaceId: String,
        label: String,
        quantityText: String? = null,
        category: String? = null
    ): Result<String>

    suspend fun toggleListItemChecked(itemId: String): Result<Unit>
    suspend fun deleteListItem(itemId: String): Result<Unit>
}

interface ServerInfoRepository {
    suspend fun fetchServerInfo(): Result<ServerInfo>
}

interface HelpRepository {
    /** Last successfully downloaded help Markdown for [lang], if any. */
    suspend fun cachedHelp(lang: String): String?

    /** Downloads the current help Markdown for [lang] from `GET /v1/help` and caches it. */
    suspend fun refreshHelp(lang: String): Result<String>
}

interface SyncRepository {
    val syncSummaryFlow: Flow<SyncSummary>
    val pendingCountFlow: Flow<Int>
    fun observeConflicts(): Flow<List<SyncConflictNotice>>
    suspend fun dismissConflict(conflictId: String)

    /** Epoch millis of the last completed pull, or null before the first one. */
    fun observeLastSyncedAtMillis(): Flow<Long?>
    suspend fun triggerSyncNow(): Result<Unit>

    /** Wipes the synced local copy and pulls everything again from the server. */
    suspend fun resyncFromScratch(): Result<Unit>
    fun scheduleBackgroundSync()
}
