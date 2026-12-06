package io.alexis900.neolists

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GroupWork
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.designsystem.theme.NeoListTheme
import io.alexis900.neolists.core.domain.AuthRepository
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.feature.auth.AuthScreen
import io.alexis900.neolists.feature.auth.ServerSetupScreen
import io.alexis900.neolists.feature.lists.ListsScreen
import io.alexis900.neolists.feature.tasks.TasksScreen
import io.alexis900.neolists.feature.workspaces.WorkspacesScreen
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Pre-filled on first launch; users can change it from the server setup screen. */
private const val DEFAULT_SERVER_URL = "http://10.0.1.10:8082"

sealed interface AppRootState {
    data object Loading : AppRootState
    data object NeedsServer : AppRootState
    data class SignedOut(val serverUrl: String) : AppRootState
    data class SignedIn(val session: UserSession) : AppRootState
}

@HiltViewModel
class MainViewModel @Inject constructor(
    authRepository: AuthRepository
) : ViewModel() {
    val rootState: StateFlow<AppRootState> = combine(
        authRepository.sessionFlow,
        authRepository.configuredServerUrlFlow
    ) { session, serverUrl ->
        when {
            session != null && !session.isExpired -> AppRootState.SignedIn(session)
            session != null -> AppRootState.SignedOut(session.serverUrl)
            serverUrl.isNullOrBlank() -> AppRootState.NeedsServer
            else -> AppRootState.SignedOut(serverUrl)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppRootState.Loading)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NeoListTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NeoListRoot()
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
    var editingServer by rememberSaveable { mutableStateOf(false) }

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
            HomeScaffold()
        }
    }
}

@Composable
private fun HomeScaffold() {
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
                else -> WorkspacesScreen(
                    appVersion = BuildConfig.VERSION_NAME,
                    appCommit = BuildConfig.GIT_COMMIT
                )
            }
        }
    }
}
