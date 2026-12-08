package io.alexis900.neolists.feature.workspaces

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
private fun timeoutLabel(seconds: Int): String = when (seconds) {
    0 -> stringResource(R.string.spaces_biometric_immediate)
    30 -> stringResource(R.string.spaces_biometric_30s)
    60 -> stringResource(R.string.spaces_biometric_60s)
    300 -> stringResource(R.string.spaces_biometric_300s)
    else -> "$seconds s"
}

@Composable
internal fun SecuritySection(
    biometricEnabled: Boolean,
    biometricAvailable: Boolean,
    biometricTimeoutSeconds: Int,
    onBiometricTimeoutChange: (Int) -> Unit,
    onEnableBiometric: () -> Unit,
    onDisableBiometric: () -> Unit,
    onLockNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showTimeoutMenu by remember { mutableStateOf(false) }

    fun openBiometricSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        context.startActivity(intent)
    }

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
    }
}
