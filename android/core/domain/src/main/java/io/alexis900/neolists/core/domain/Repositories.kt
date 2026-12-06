package io.alexis900.neolists.core.domain

import io.alexis900.neolists.core.model.CreatedInvite
import io.alexis900.neolists.core.model.ListItem
import io.alexis900.neolists.core.model.ListKind
import io.alexis900.neolists.core.model.ServerInfo
import io.alexis900.neolists.core.model.SyncConflictNotice
import io.alexis900.neolists.core.model.SyncSummary
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskList
import io.alexis900.neolists.core.model.TaskPriority
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.Workspace
import io.alexis900.neolists.core.model.WorkspaceMember
import io.alexis900.neolists.core.model.WorkspaceRole
import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    val sessionFlow: Flow<UserSession?>

    /** Last server URL chosen on the setup screen, or null on first launch. */
    val configuredServerUrlFlow: Flow<String?>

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

    suspend fun isNeoIdEnabled(serverUrl: String): Result<Boolean>

    suspend fun linkedAuthProviders(): Result<List<String>>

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

    suspend fun setTheme(theme: String): Result<Unit>

    /** Pulls the account preferences from the server. */
    suspend fun refresh(): Result<Unit>
}

interface WorkspaceRepository {
    fun observeWorkspaces(): Flow<List<Workspace>>
    fun observeMembers(workspaceId: String): Flow<List<WorkspaceMember>>

    suspend fun createSharedWorkspace(name: String, iconKey: String = "home"): Result<Workspace>
    suspend fun createInvitation(
        workspaceId: String,
        invitedEmail: String?,
        role: WorkspaceRole = WorkspaceRole.MEMBER
    ): Result<CreatedInvite>

    suspend fun acceptInvitation(inviteCode: String): Result<Workspace>
    suspend fun removeMember(workspaceId: String, targetUserId: String): Result<Unit>
    suspend fun refreshWorkspacesFromServer(): Result<Unit>
}

interface TaskRepository {
    fun observeTasks(workspaceId: String?): Flow<List<Task>>

    suspend fun createTask(
        workspaceId: String,
        title: String,
        notes: String = "",
        priority: TaskPriority = TaskPriority.NONE,
        dueAtMillis: Long? = null,
        assignedToUserId: String? = null
    ): Result<String>

    suspend fun toggleTaskCompleted(taskId: String): Result<Unit>

    suspend fun updateTask(
        taskId: String,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAtMillis: Long?,
        assignedToUserId: String?
    ): Result<Unit>

    suspend fun deleteTask(taskId: String): Result<Unit>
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

interface SyncRepository {
    val syncSummaryFlow: Flow<SyncSummary>
    fun observeConflicts(): Flow<List<SyncConflictNotice>>
    suspend fun dismissConflict(conflictId: String)
    suspend fun triggerSyncNow(): Result<Unit>
    fun scheduleBackgroundSync()
}
