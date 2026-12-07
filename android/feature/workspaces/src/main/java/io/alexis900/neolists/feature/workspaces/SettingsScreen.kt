package io.alexis900.neolists.feature.workspaces

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun timeoutLabel(seconds: Int): String = when (seconds) {
    0 -> stringResource(R.string.spaces_biometric_immediate)
    30 -> stringResource(R.string.spaces_biometric_30s)
    60 -> stringResource(R.string.spaces_biometric_60s)
    300 -> stringResource(R.string.spaces_biometric_300s)
    else -> "$seconds s"
}

@Composable
private fun reminderRepeatLabel(minutes: Int): String = when (minutes) {
    0 -> stringResource(R.string.settings_reminder_repeat_off)
    30 -> stringResource(R.string.settings_reminder_repeat_30m)
    60 -> stringResource(R.string.settings_reminder_repeat_1h)
    120 -> stringResource(R.string.settings_reminder_repeat_2h)
    240 -> stringResource(R.string.settings_reminder_repeat_4h)
    480 -> stringResource(R.string.settings_reminder_repeat_8h)
    else -> "$minutes min"
}

/** Profile, security and application details. */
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
    theme: String,
    onThemeChange: (String) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onLockNow: () -> Unit,
    viewModel: WorkspacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showTimeoutMenu by remember { mutableStateOf(false) }
    var showReminderMenu by remember { mutableStateOf(false) }

    fun openBiometricSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        context.startActivity(intent)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_profile),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            state.session?.let { session ->
                                ProfileAvatar(
                                    bytes = state.avatar,
                                    displayName = session.displayName
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.spaces_account,
                                        state.session?.displayName.orEmpty(),
                                        state.session?.email.orEmpty()
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                val neoidLinked = state.authProviders.contains("oidc_neoid")
                                Text(
                                    text = stringResource(
                                        if (neoidLinked) R.string.spaces_neoid_connected
                                        else R.string.spaces_neoid_not_connected
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (neoidLinked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                        Text(
                            text = stringResource(
                                R.string.spaces_server,
                                state.session?.serverUrl.orEmpty()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_preferences),
                            style = MaterialTheme.typography.titleMedium
                        )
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
                            text = stringResource(R.string.settings_reminders),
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
                        Text(
                            text = stringResource(R.string.settings_reminders_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_security),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.spaces_biometric_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = stringResource(R.string.spaces_biometric_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!biometricAvailable) {
                            Text(
                                text = stringResource(R.string.spaces_biometric_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_local_only),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (biometricEnabled) {
                            Button(onClick = onLockNow) {
                                Text(stringResource(R.string.spaces_biometric_lock_now))
                            }
                            Box {
                                OutlinedButton(onClick = { showTimeoutMenu = true }) {
                                    Text(
                                        stringResource(
                                            R.string.spaces_biometric_timeout,
                                            timeoutLabel(biometricTimeoutSeconds)
                                        )
                                    )
                                }
                                DropdownMenu(
                                    expanded = showTimeoutMenu,
                                    onDismissRequest = { showTimeoutMenu = false }
                                ) {
                                    listOf(0, 30, 60, 300).forEach { seconds ->
                                        DropdownMenuItem(
                                            text = { Text(timeoutLabel(seconds)) },
                                            onClick = {
                                                onBiometricTimeoutChange(seconds)
                                                showTimeoutMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                            OutlinedButton(onClick = onDisableBiometric) {
                                Text(stringResource(R.string.spaces_biometric_disable))
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (biometricAvailable) {
                                        onEnableBiometric()
                                    } else {
                                        openBiometricSettings()
                                    }
                                }
                            ) {
                                Text(
                                    stringResource(
                                        if (biometricAvailable) {
                                            R.string.spaces_biometric_add
                                        } else {
                                            R.string.spaces_biometric_enroll
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_app),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.spaces_app, appVersion, appCommit),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(
                                R.string.spaces_server_version,
                                state.serverInfo?.let { "${it.service} ${it.version}" }
                                    ?: state.serverInfoError
                                    ?: stringResource(R.string.spaces_loading)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = viewModel::syncNow) {
                                Text(stringResource(R.string.spaces_sync_now))
                            }
                            TextButton(onClick = viewModel::logout) {
                                Text(stringResource(R.string.spaces_sign_out))
                            }
                        }
                    }
                }
            }
        }
    }
}
