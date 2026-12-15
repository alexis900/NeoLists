package io.alexis900.neolists

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.LocaleListCompat
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.auth.ProtectedSessionPayload
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.designsystem.LocalUserFormats
import io.alexis900.neolists.core.designsystem.UserFormats
import io.alexis900.neolists.core.designsystem.theme.NeoListTheme
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.PreferencesRepository
import io.alexis900.neolists.core.domain.SettingsRepository
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.model.AppLanguage
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.DefaultTaskView
import io.alexis900.neolists.core.model.QuickAddActionPreference
import io.alexis900.neolists.core.model.TaskStatus
import io.alexis900.neolists.core.model.TimeFormat
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.WeekStart
import io.alexis900.neolists.core.network.SyncEventsClient
import io.alexis900.neolists.feature.auth.AuthScreen
import io.alexis900.neolists.feature.auth.ServerSetupScreen
import io.alexis900.neolists.feature.lists.ListsScreen
import io.alexis900.neolists.feature.tasks.TasksScreen
import io.alexis900.neolists.feature.workspaces.SettingsScreen
import io.alexis900.neolists.feature.workspaces.WorkspacesScreen
import io.alexis900.neolists.widget.TaskWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Pre-filled on first launch; users can change it from the server setup screen. */
private const val DEFAULT_SERVER_URL = "https://neolist.home.arpa"


sealed interface AppRootState {
    data object Loading : AppRootState
    data object NeedsServer : AppRootState
    data object Locked : AppRootState
    data class SignedOut(val serverUrl: String) : AppRootState
    data class SignedIn(val session: UserSession) : AppRootState
}

@HiltViewModel
class MainViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesRepository: PreferencesRepository,
    private val settingsRepository: SettingsRepository,
    private val syncRepository: SyncRepository,
    private val taskRepository: TaskRepository,
    private val syncEvents: SyncEventsClient
) : ViewModel() {
    val rootState: StateFlow<AppRootState> = combine(
        authRepository.sessionFlow,
        authRepository.configuredServerUrlFlow,
        sessionStore.protectedSessionFlow,
    ) { session, serverUrl, protected ->
        when {
            session != null && !session.isExpired -> AppRootState.SignedIn(session)
            protected -> AppRootState.Locked
            session != null -> AppRootState.SignedOut(session.serverUrl)
            serverUrl.isNullOrBlank() -> AppRootState.NeedsServer
            else -> AppRootState.SignedOut(serverUrl)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppRootState.Loading)

    val biometricLockEnabled: StateFlow<Boolean> = sessionStore.biometricLockFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val biometricTimeoutSeconds: StateFlow<Int> = sessionStore.biometricTimeoutFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SessionStore.DEFAULT_BIOMETRIC_TIMEOUT_SECONDS
        )

    val reminderRepeatMinutes: StateFlow<Int> = sessionStore.reminderRepeatFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SessionStore.DEFAULT_REMINDER_REPEAT_MINUTES
        )

    /**
     * Keeps a server-sent events connection while the app is in the foreground.
     * If the event channel is unavailable it falls back to polling every 5 s.
     */
    suspend fun runRealtimeSync() {
        while (true) {
            val session = sessionStore.getStoredSession()
            if (session == null || session.isExpired) return
            syncRepository.triggerSyncNow()
            try {
                syncEvents.events().collect { syncRepository.triggerSyncNow() }
            } catch (_: Throwable) {
                // Reconnect below.
            }
            kotlinx.coroutines.delay(2_000)
        }
    }

    /** Pushes local outbox operations as soon as the app is in the foreground. */
    suspend fun pushPendingChanges() {
        while (true) {
            val pending = syncRepository.pendingCountFlow.first()
            if (pending > 0) {
                syncRepository.triggerSyncNow()
                if (syncRepository.pendingCountFlow.first() > 0) {
                    kotlinx.coroutines.delay(1_000)
                }
            } else {
                syncRepository.pendingCountFlow.first { it > 0 }
            }
        }
    }

    fun setReminderRepeat(minutes: Int) {
        viewModelScope.launch { sessionStore.setReminderRepeatMinutes(minutes) }
    }

    val defaultDueHour: StateFlow<Int> = settingsRepository.defaultDueHourFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SessionStore.DEFAULT_DUE_HOUR)

    val weekStart: StateFlow<WeekStart> = settingsRepository.weekStartFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeekStart.MONDAY)

    val defaultTaskView: StateFlow<DefaultTaskView> = settingsRepository.defaultTaskViewFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DefaultTaskView.ALL)

    val quietHoursEnabled: StateFlow<Boolean> = settingsRepository.quietHoursEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val quietHoursStart: StateFlow<Int> = settingsRepository.quietHoursStartFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 23)

    val quietHoursEnd: StateFlow<Int> = settingsRepository.quietHoursEndFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 8)

    val notificationSound: StateFlow<Boolean> = settingsRepository.notificationSoundFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val notificationVibration: StateFlow<Boolean> = settingsRepository.notificationVibrationFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val timeFormat: StateFlow<TimeFormat> = settingsRepository.timeFormatFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimeFormat.H24)

    val dateFormat: StateFlow<DateFormat> = settingsRepository.dateFormatFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DateFormat.DMY)

    val language: StateFlow<AppLanguage> = settingsRepository.languageFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppLanguage.SYSTEM)

    val wifiOnlySync: StateFlow<Boolean> = settingsRepository.wifiOnlySyncFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val textScale: StateFlow<String> = settingsRepository.textScaleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "normal")

    val oledBlack: StateFlow<Boolean> = settingsRepository.oledBlackFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val hiddenNavTabs: StateFlow<Set<String>> = settingsRepository.hiddenNavTabsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val navTaskBadge: StateFlow<Boolean> = settingsRepository.navTaskBadgeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val navTabOrder: StateFlow<List<String>> = settingsRepository.navTabOrderFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            listOf("tasks", "habits", "lists", "spaces")
        )

    val fabPosition: StateFlow<String> = settingsRepository.fabPositionFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "right")

    val quickAddActions: StateFlow<List<QuickAddActionPreference>> =
        settingsRepository.quickAddActionsFlow
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                io.alexis900.neolists.core.model.QuickAddConfig.defaults
            )

    val openTaskCount: StateFlow<Int> = taskRepository.observeOpenTasks(null)
        .map { tasks -> tasks.count { it.status == TaskStatus.OPEN && it.parentTaskId == null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val relativeDates: StateFlow<Boolean> = preferencesRepository.relativeDatesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val dayStartHour: StateFlow<Int> = settingsRepository.dayStartHourFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val trustUserCa: StateFlow<Boolean> = authRepository.trustUserCaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setDefaultDueHour(hour: Int) {
        viewModelScope.launch { settingsRepository.setDefaultDueHour(hour) }
    }

    fun setWifiOnlySync(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWifiOnlySync(enabled) }
    }

    fun setTextScale(scale: String) {
        viewModelScope.launch { settingsRepository.setTextScale(scale) }
    }

    fun setOledBlack(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setOledBlack(enabled) }
    }

    fun setHiddenNavTab(tab: String, hidden: Boolean) {
        viewModelScope.launch { settingsRepository.setHiddenNavTab(tab, hidden) }
    }

    fun setAllNavTabsHidden(hidden: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHiddenNavTabs(
                if (hidden) setOf("tasks", "habits", "lists", "spaces") else emptySet()
            )
        }
    }

    fun setNavTaskBadge(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNavTaskBadge(enabled) }
    }

    fun setNavTabOrder(order: List<String>) {
        viewModelScope.launch { settingsRepository.setNavTabOrder(order) }
    }

    fun setFabPosition(position: String) {
        viewModelScope.launch { settingsRepository.setFabPosition(position) }
    }

    fun resetNavigationPreferences() {
        viewModelScope.launch { settingsRepository.resetNavigationPreferences() }
    }

    fun setQuickAddActions(actions: List<QuickAddActionPreference>) {
        viewModelScope.launch { settingsRepository.setQuickAddActions(actions) }
    }

    fun resetQuickAddActions() {
        viewModelScope.launch { settingsRepository.resetQuickAddActions() }
    }

    fun setRelativeDates(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setRelativeDates(enabled) }
    }

    fun setDayStartHour(hour: Int) {
        viewModelScope.launch { settingsRepository.setDayStartHour(hour) }
    }

    fun setTrustUserCa(enabled: Boolean) {
        viewModelScope.launch { authRepository.setTrustUserCa(enabled) }
    }

    fun setWeekStart(value: WeekStart) {
        viewModelScope.launch { settingsRepository.setWeekStart(value) }
    }

    fun setDefaultTaskView(value: DefaultTaskView) {
        viewModelScope.launch { settingsRepository.setDefaultTaskView(value) }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setQuietHoursEnabled(enabled) }
    }

    fun setQuietHours(start: Int, end: Int) {
        viewModelScope.launch { settingsRepository.setQuietHours(start, end) }
    }

    fun setNotificationSound(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNotificationSound(enabled) }
    }

    fun setNotificationVibration(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setNotificationVibration(enabled) }
    }

    fun setTimeFormat(value: TimeFormat) {
        viewModelScope.launch { settingsRepository.setTimeFormat(value) }
    }

    fun setDateFormat(value: DateFormat) {
        viewModelScope.launch { settingsRepository.setDateFormat(value) }
    }

    fun setLanguage(value: AppLanguage) {
        viewModelScope.launch { settingsRepository.setLanguage(value) }
    }

    fun setBiometricLock(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                sessionStore.setBiometricLock(true)
                runCatching { sessionStore.protectSession() }
                    .onFailure { sessionStore.setBiometricLock(false) }
            } else {
                sessionStore.disableProtection()
                sessionStore.setBiometricLock(false)
            }
        }
    }

    fun lockSession() {
        sessionStore.lockSession()
    }

    fun protectSessionIfNeeded() {
        viewModelScope.launch {
            if (
                sessionStore.isBiometricLockEnabled() &&
                sessionStore.getStoredSession() != null &&
                !sessionStore.hasProtectedSession()
            ) {
                runCatching { sessionStore.protectSession() }
            }
        }
    }

    suspend fun protectedPayload(): ProtectedSessionPayload? = sessionStore.protectedPayload()

    fun unlockSession(
        payload: ProtectedSessionPayload,
        cipher: javax.crypto.Cipher,
        onResult: (Result<Unit>) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(sessionStore.unlockProtectedSession(payload, cipher))
        }
    }

    fun clearInvalidatedSession() {
        // The biometric key is gone, so nothing can decrypt the old session:
        // wipe its local data, caches and notifications as on sign-out.
        viewModelScope.launch { authRepository.logout() }
    }

    fun setBiometricTimeout(seconds: Int) {
        viewModelScope.launch { sessionStore.setBiometricTimeout(seconds) }
    }

    val theme: StateFlow<String> = preferencesRepository.themeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "system")

    fun setTheme(theme: String) {
        viewModelScope.launch { preferencesRepository.setTheme(theme) }
    }

    val accentColor: StateFlow<String> = preferencesRepository.accentColorFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "coral")

    fun setAccentColor(accent: String) {
        viewModelScope.launch { preferencesRepository.setAccentColor(accent) }
    }

    fun refreshPreferences() {
        viewModelScope.launch {
            preferencesRepository.refresh()
            settingsRepository.refresh()
        }
    }

    fun signOut() {
        viewModelScope.launch { authRepository.logout() }
    }
}

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val quickAddRequests = MutableStateFlow(0)
    private val networkPermissionResolved = MutableStateFlow(false)
    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show()
            }
            networkPermissionResolved.value = true
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        handleIntent(intent)
        requestLocalNetworkPermissionIfNeeded()
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = hiltViewModel()
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            val accent by viewModel.accentColor.collectAsStateWithLifecycle()
            val textScale by viewModel.textScale.collectAsStateWithLifecycle()
            val oledBlack by viewModel.oledBlack.collectAsStateWithLifecycle()
            val relativeDates by viewModel.relativeDates.collectAsStateWithLifecycle()
            val dayStartHour by viewModel.dayStartHour.collectAsStateWithLifecycle()
            val timeFormat by viewModel.timeFormat.collectAsStateWithLifecycle()
            val dateFormat by viewModel.dateFormat.collectAsStateWithLifecycle()
            val language by viewModel.language.collectAsStateWithLifecycle()
            LaunchedEffect(language) {
                val locales = if (language == AppLanguage.SYSTEM) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(language.wire)
                }
                AppCompatDelegate.setApplicationLocales(locales)
            }
            val quickAddRequest by quickAddRequests.collectAsStateWithLifecycle()
            val networkReady by networkPermissionResolved.collectAsStateWithLifecycle()
            val darkTheme = when (theme) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
            CompositionLocalProvider(
                LocalUserFormats provides UserFormats(timeFormat, dateFormat, relativeDates, dayStartHour)
            ) {
                NeoListTheme(
                    darkTheme = darkTheme,
                    accent = accent,
                    textScale = textScale,
                    oledBlack = oledBlack
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        if (!networkReady) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            NeoListRoot(
                                viewModel = viewModel,
                                quickAddRequest = quickAddRequest
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        TaskWidgetProvider.refresh(this)
    }

    private fun requestLocalNetworkPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            networkPermissionResolved.value = true
            return
        }
        localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(TaskWidgetProvider.EXTRA_QUICK_ADD, false) == true) {
            quickAddRequests.value += 1
        }
    }
}

@Composable
private fun NeoListRoot(
    quickAddRequest: Int,
    viewModel: MainViewModel = hiltViewModel()
) {
    val rootState by viewModel.rootState.collectAsStateWithLifecycle()
    val biometricEnabled by viewModel.biometricLockEnabled.collectAsStateWithLifecycle()
    val biometricTimeoutSeconds by viewModel.biometricTimeoutSeconds.collectAsStateWithLifecycle()
    val reminderRepeatMinutes by viewModel.reminderRepeatMinutes.collectAsStateWithLifecycle()
    val defaultDueHour by viewModel.defaultDueHour.collectAsStateWithLifecycle()
    val weekStart by viewModel.weekStart.collectAsStateWithLifecycle()
    val defaultTaskView by viewModel.defaultTaskView.collectAsStateWithLifecycle()
    val quietHoursEnabled by viewModel.quietHoursEnabled.collectAsStateWithLifecycle()
    val quietHoursStart by viewModel.quietHoursStart.collectAsStateWithLifecycle()
    val quietHoursEnd by viewModel.quietHoursEnd.collectAsStateWithLifecycle()
    val notificationSound by viewModel.notificationSound.collectAsStateWithLifecycle()
    val notificationVibration by viewModel.notificationVibration.collectAsStateWithLifecycle()
    val timeFormat by viewModel.timeFormat.collectAsStateWithLifecycle()
    val dateFormat by viewModel.dateFormat.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val foregroundLifecycleOwner = LocalLifecycleOwner.current
    val signedInNow = rootState is AppRootState.SignedIn
    LaunchedEffect(foregroundLifecycleOwner, signedInNow) {
        if (!signedInNow) return@LaunchedEffect
        foregroundLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.runRealtimeSync()
            }
        }
    }
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val accent by viewModel.accentColor.collectAsStateWithLifecycle()
    val wifiOnlySync by viewModel.wifiOnlySync.collectAsStateWithLifecycle()
    val textScale by viewModel.textScale.collectAsStateWithLifecycle()
    val oledBlack by viewModel.oledBlack.collectAsStateWithLifecycle()
    val hiddenNavTabs by viewModel.hiddenNavTabs.collectAsStateWithLifecycle()
    val navTaskBadge by viewModel.navTaskBadge.collectAsStateWithLifecycle()
    val navTabOrder by viewModel.navTabOrder.collectAsStateWithLifecycle()
    val fabPosition by viewModel.fabPosition.collectAsStateWithLifecycle()
    val quickAddActions by viewModel.quickAddActions.collectAsStateWithLifecycle()
    val openTaskCount by viewModel.openTaskCount.collectAsStateWithLifecycle()
    val relativeDates by viewModel.relativeDates.collectAsStateWithLifecycle()
    val dayStartHour by viewModel.dayStartHour.collectAsStateWithLifecycle()
    val trustUserCa by viewModel.trustUserCa.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val biometricReady = remember(context) { biometricAvailable(context) }
    LaunchedEffect(signedInNow) {
        if (!signedInNow) TaskWidgetProvider.refresh(context)
    }
    var editingServer by rememberSaveable { mutableStateOf(false) }
    val sessionUserId = (rootState as? AppRootState.SignedIn)?.session?.userId
    LaunchedEffect(foregroundLifecycleOwner, sessionUserId) {
        if (sessionUserId != null) {
            foregroundLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.pushPendingChanges()
            }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var backgroundedAt by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(sessionUserId) {
        if (sessionUserId != null) {
            viewModel.refreshPreferences()
            viewModel.protectSessionIfNeeded()
        }
    }

    DisposableEffect(lifecycleOwner, biometricEnabled, biometricReady, biometricTimeoutSeconds) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    // Only an unlocked session can be re-locked by the timeout;
                    // the lock screen itself must not restart the timer.
                    if (viewModel.rootState.value is AppRootState.SignedIn) {
                        backgroundedAt = System.currentTimeMillis()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    val stoppedAt = backgroundedAt
                    if (
                        stoppedAt != null &&
                        biometricEnabled &&
                        biometricReady &&
                        viewModel.rootState.value is AppRootState.SignedIn &&
                        System.currentTimeMillis() - stoppedAt >=
                        biometricTimeoutSeconds * 1000L
                    ) {
                        viewModel.lockSession()
                        TaskWidgetProvider.refresh(context)
                    }
                    backgroundedAt = null
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when (val state = rootState) {
        AppRootState.Loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        AppRootState.NeedsServer -> {
            ServerSetupScreen(
                initialUrl = DEFAULT_SERVER_URL,
                canCancel = false,
                onDone = {},
                onCancel = {}
            )
        }
        AppRootState.Locked -> {
            SessionUnlockScreen(
                viewModel = viewModel,
                onSignOut = viewModel::signOut
            )
        }
        is AppRootState.SignedOut -> {
            if (editingServer) {
                ServerSetupScreen(
                    initialUrl = state.serverUrl,
                    canCancel = true,
                    onDone = { editingServer = false },
                    onCancel = { editingServer = false }
                )
            } else {
                AuthScreen(
                    serverUrl = state.serverUrl,
                    onChangeServer = { editingServer = true }
                )
            }
        }
        is AppRootState.SignedIn -> {
            HomeScaffold(
                quickAddRequest = quickAddRequest,
                biometricEnabled = biometricEnabled,
                biometricAvailable = biometricReady,
                biometricTimeoutSeconds = biometricTimeoutSeconds,
                onBiometricTimeoutChange = viewModel::setBiometricTimeout,
                reminderRepeatMinutes = reminderRepeatMinutes,
                onReminderRepeatChange = viewModel::setReminderRepeat,
                defaultDueHour = defaultDueHour,
                onDefaultDueHourChange = viewModel::setDefaultDueHour,
                weekStart = weekStart,
                onWeekStartChange = viewModel::setWeekStart,
                defaultTaskView = defaultTaskView,
                onDefaultTaskViewChange = viewModel::setDefaultTaskView,
                quietHoursEnabled = quietHoursEnabled,
                onQuietHoursEnabledChange = viewModel::setQuietHoursEnabled,
                quietHoursStart = quietHoursStart,
                quietHoursEnd = quietHoursEnd,
                onQuietHoursChange = viewModel::setQuietHours,
                notificationSound = notificationSound,
                onNotificationSoundChange = viewModel::setNotificationSound,
                notificationVibration = notificationVibration,
                onNotificationVibrationChange = viewModel::setNotificationVibration,
                wifiOnlySync = wifiOnlySync,
                onWifiOnlySyncChange = viewModel::setWifiOnlySync,
                textScale = textScale,
                onTextScaleChange = viewModel::setTextScale,
                oledBlack = oledBlack,
                onOledBlackChange = viewModel::setOledBlack,
                hiddenNavTabs = hiddenNavTabs,
                onNavTabHiddenChange = viewModel::setHiddenNavTab,
                onAllNavTabsHiddenChange = viewModel::setAllNavTabsHidden,
                navTaskBadge = navTaskBadge,
                onNavTaskBadgeChange = viewModel::setNavTaskBadge,
                navTabOrder = navTabOrder,
                onNavTabOrderChange = viewModel::setNavTabOrder,
                fabPosition = fabPosition,
                onFabPositionChange = viewModel::setFabPosition,
                onResetNavigation = viewModel::resetNavigationPreferences,
                quickAddActions = quickAddActions,
                onQuickAddActionsChange = viewModel::setQuickAddActions,
                onResetQuickAddActions = viewModel::resetQuickAddActions,
                openTaskCount = openTaskCount,
                relativeDates = relativeDates,
                onRelativeDatesChange = viewModel::setRelativeDates,
                dayStartHour = dayStartHour,
                onDayStartHourChange = viewModel::setDayStartHour,
                trustUserCa = trustUserCa,
                onTrustUserCaChange = viewModel::setTrustUserCa,
                timeFormat = timeFormat,
                onTimeFormatChange = viewModel::setTimeFormat,
                dateFormat = dateFormat,
                onDateFormatChange = viewModel::setDateFormat,
                language = language,
                onLanguageChange = viewModel::setLanguage,
                theme = theme,
                onThemeChange = viewModel::setTheme,
                accentColor = accent,
                onAccentColorChange = viewModel::setAccentColor,
                onEnableBiometric = {
                    if (activity == null) {
                        Toast.makeText(
                            context,
                            R.string.biometric_enable_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        promptBiometric(
                            activity = activity,
                            title = context.getString(R.string.biometric_enable_title),
                            subtitle = context.getString(R.string.biometric_enable_subtitle),
                            negativeButton = context.getString(R.string.biometric_lock_cancel),
                            onSuccess = { viewModel.setBiometricLock(true) },
                            onError = { _, _ ->
                                Toast.makeText(
                                    context,
                                    R.string.biometric_enable_failed,
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onFailed = {}
                        )
                    }
                },
                onDisableBiometric = { viewModel.setBiometricLock(false) },
                onLockNow = viewModel::lockSession
            )
        }
    }
}

private enum class HomeTab(
    val key: String,
    val labelRes: Int,
    val icon: ImageVector
) {
    TASKS("tasks", R.string.tab_tasks, Icons.Rounded.Checklist),
    HABITS("habits", R.string.tab_habits, Icons.Rounded.Repeat),
    LISTS("lists", R.string.tab_lists, Icons.Rounded.FormatListBulleted),
    SPACES("spaces", R.string.tab_spaces, Icons.Rounded.GroupWork),
    SETTINGS("settings", R.string.tab_settings, Icons.Rounded.Settings)
}

@Composable
private fun HomeScaffold(
    quickAddRequest: Int,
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
    openTaskCount: Int,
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
) {
    var selectedTabKey by rememberSaveable { mutableStateOf(HomeTab.TASKS.key) }
    val orderedTabs = navTabOrder.mapNotNull { key ->
        HomeTab.entries.firstOrNull { it.key == key && it != HomeTab.SETTINGS }
    }.let { present ->
        present + HomeTab.entries.filter {
            it != HomeTab.SETTINGS && present.none { tab -> tab.key == it.key }
        }
    } + HomeTab.SETTINGS
    val visibleTabs = orderedTabs.filter {
        it == HomeTab.SETTINGS || it.key !in hiddenNavTabs
    }
    val selectedTab = visibleTabs.firstOrNull { it.key == selectedTabKey } ?: visibleTabs.first()

    LaunchedEffect(quickAddRequest) {
        if (quickAddRequest > 0 && HomeTab.TASKS.key !in hiddenNavTabs) {
            selectedTabKey = HomeTab.TASKS.key
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                visibleTabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTabKey = tab.key },
                        icon = {
                            if (tab == HomeTab.TASKS && navTaskBadge && openTaskCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(
                                                if (openTaskCount > 99) "99+" else openTaskCount.toString()
                                            )
                                        }
                                    }
                                ) {
                                    Icon(
                                        tab.icon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                }
                            } else {
                                Icon(
                                    tab.icon,
                                    contentDescription = stringResource(tab.labelRes)
                                )
                            }
                        },
                        label = { Text(stringResource(tab.labelRes)) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                HomeTab.TASKS -> TasksScreen(
                    quickAddRequest = quickAddRequest,
                    fabPosition = fabPosition
                )
                HomeTab.HABITS -> io.alexis900.neolists.feature.habits.HabitsScreen(
                    fabPosition = fabPosition
                )
                HomeTab.LISTS -> ListsScreen(fabPosition = fabPosition)
                HomeTab.SPACES -> WorkspacesScreen()
                HomeTab.SETTINGS -> SettingsScreen(
                    appVersion = BuildConfig.VERSION_NAME,
                    appCommit = BuildConfig.GIT_COMMIT,
                    biometricEnabled = biometricEnabled,
                    biometricAvailable = biometricAvailable,
                    biometricTimeoutSeconds = biometricTimeoutSeconds,
                    onBiometricTimeoutChange = onBiometricTimeoutChange,
                    reminderRepeatMinutes = reminderRepeatMinutes,
                    onReminderRepeatChange = onReminderRepeatChange,
                    defaultDueHour = defaultDueHour,
                    onDefaultDueHourChange = onDefaultDueHourChange,
                    weekStart = weekStart,
                    onWeekStartChange = onWeekStartChange,
                    defaultTaskView = defaultTaskView,
                    onDefaultTaskViewChange = onDefaultTaskViewChange,
                    quietHoursEnabled = quietHoursEnabled,
                    onQuietHoursEnabledChange = onQuietHoursEnabledChange,
                    quietHoursStart = quietHoursStart,
                    quietHoursEnd = quietHoursEnd,
                    onQuietHoursChange = onQuietHoursChange,
                    notificationSound = notificationSound,
                    onNotificationSoundChange = onNotificationSoundChange,
                    notificationVibration = notificationVibration,
                    onNotificationVibrationChange = onNotificationVibrationChange,
                    wifiOnlySync = wifiOnlySync,
                    onWifiOnlySyncChange = onWifiOnlySyncChange,
                    textScale = textScale,
                    onTextScaleChange = onTextScaleChange,
                    oledBlack = oledBlack,
                    onOledBlackChange = onOledBlackChange,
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
                    quickAddActions = quickAddActions,
                    onQuickAddActionsChange = onQuickAddActionsChange,
                    onResetQuickAddActions = onResetQuickAddActions,
                    relativeDates = relativeDates,
                    onRelativeDatesChange = onRelativeDatesChange,
                    dayStartHour = dayStartHour,
                    onDayStartHourChange = onDayStartHourChange,
                    trustUserCa = trustUserCa,
                    onTrustUserCaChange = onTrustUserCaChange,
                    timeFormat = timeFormat,
                    onTimeFormatChange = onTimeFormatChange,
                    dateFormat = dateFormat,
                    onDateFormatChange = onDateFormatChange,
                    language = language,
                    onLanguageChange = onLanguageChange,
                    theme = theme,
                    onThemeChange = onThemeChange,
                    accentColor = accentColor,
                    onAccentColorChange = onAccentColorChange,
                    onEnableBiometric = onEnableBiometric,
                    onDisableBiometric = onDisableBiometric,
                    onLockNow = onLockNow
                )
            }
        }
    }
}
