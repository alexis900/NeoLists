package io.alexis900.neolists

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.auth.ProtectedSessionPayload
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.designsystem.theme.NeoListTheme
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.domain.PreferencesRepository
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.feature.auth.AuthScreen
import io.alexis900.neolists.feature.auth.ServerSetupScreen
import io.alexis900.neolists.feature.lists.ListsScreen
import io.alexis900.neolists.feature.tasks.TasksScreen
import io.alexis900.neolists.feature.workspaces.SettingsScreen
import io.alexis900.neolists.feature.workspaces.WorkspacesScreen
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
    private val preferencesRepository: PreferencesRepository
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

    fun setReminderRepeat(minutes: Int) {
        viewModelScope.launch { sessionStore.setReminderRepeatMinutes(minutes) }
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
        viewModelScope.launch { sessionStore.clearSession() }
    }

    fun setBiometricTimeout(seconds: Int) {
        viewModelScope.launch { sessionStore.setBiometricTimeout(seconds) }
    }

    val theme: StateFlow<String> = preferencesRepository.themeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "system")

    fun setTheme(theme: String) {
        viewModelScope.launch { preferencesRepository.setTheme(theme) }
    }

    fun refreshPreferences() {
        viewModelScope.launch { preferencesRepository.refresh() }
    }

    fun signOut() {
        viewModelScope.launch { authRepository.logout() }
    }
}

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep task snapshots and screenshots out of the recents screen.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = hiltViewModel()
            val theme by viewModel.theme.collectAsStateWithLifecycle()
            val darkTheme = when (theme) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
            NeoListTheme(darkTheme = darkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NeoListRoot(viewModel = viewModel)
                }
            }
        }
    }
}

@Composable
private fun NeoListRoot(
    viewModel: MainViewModel = hiltViewModel()
) {
    val rootState by viewModel.rootState.collectAsStateWithLifecycle()
    val biometricEnabled by viewModel.biometricLockEnabled.collectAsStateWithLifecycle()
    val biometricTimeoutSeconds by viewModel.biometricTimeoutSeconds.collectAsStateWithLifecycle()
    val reminderRepeatMinutes by viewModel.reminderRepeatMinutes.collectAsStateWithLifecycle()
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val biometricReady = remember(context) { biometricAvailable(context) }
    var editingServer by rememberSaveable { mutableStateOf(false) }
    val sessionUserId = (rootState as? AppRootState.SignedIn)?.session?.userId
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
                biometricEnabled = biometricEnabled,
                biometricAvailable = biometricReady,
                biometricTimeoutSeconds = biometricTimeoutSeconds,
                onBiometricTimeoutChange = viewModel::setBiometricTimeout,
                reminderRepeatMinutes = reminderRepeatMinutes,
                onReminderRepeatChange = viewModel::setReminderRepeat,
                theme = theme,
                onThemeChange = viewModel::setTheme,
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

@Composable
private fun HomeScaffold(
    biometricEnabled: Boolean,
    biometricAvailable: Boolean,
    biometricTimeoutSeconds: Int,
    onBiometricTimeoutChange: (Int) -> Unit,
    reminderRepeatMinutes: Int,
    onReminderRepeatChange: (Int) -> Unit,
    theme: String,
    onThemeChange: (String) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onLockNow: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = {
                        Icon(
                            Icons.Rounded.Checklist,
                            contentDescription = stringResource(R.string.tab_tasks)
                        )
                    },
                    label = { Text(stringResource(R.string.tab_tasks)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        Icon(
                            Icons.Rounded.FormatListBulleted,
                            contentDescription = stringResource(R.string.tab_lists)
                        )
                    },
                    label = { Text(stringResource(R.string.tab_lists)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = {
                        Icon(
                            Icons.Rounded.GroupWork,
                            contentDescription = stringResource(R.string.tab_spaces)
                        )
                    },
                    label = { Text(stringResource(R.string.tab_spaces)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.tab_settings)
                        )
                    },
                    label = { Text(stringResource(R.string.tab_settings)) }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> TasksScreen()
                1 -> ListsScreen()
                2 -> WorkspacesScreen()
                else -> SettingsScreen(
                    appVersion = BuildConfig.VERSION_NAME,
                    appCommit = BuildConfig.GIT_COMMIT,
                    biometricEnabled = biometricEnabled,
                    biometricAvailable = biometricAvailable,
                    biometricTimeoutSeconds = biometricTimeoutSeconds,
                    onBiometricTimeoutChange = onBiometricTimeoutChange,
                    reminderRepeatMinutes = reminderRepeatMinutes,
                    onReminderRepeatChange = onReminderRepeatChange,
                    theme = theme,
                    onThemeChange = onThemeChange,
                    onEnableBiometric = onEnableBiometric,
                    onDisableBiometric = onDisableBiometric,
                    onLockNow = onLockNow
                )
            }
        }
    }
}
