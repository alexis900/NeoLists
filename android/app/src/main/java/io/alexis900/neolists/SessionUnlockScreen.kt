package io.alexis900.neolists

import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import io.alexis900.neolists.core.auth.BiometricSessionKey
import kotlinx.coroutines.launch

/**
 * Startup lock for a session encrypted with the biometric-bound Keystore key.
 * The RSA private key only works inside BiometricPrompt.CryptoObject.
 */
@Composable
fun SessionUnlockScreen(
    viewModel: MainViewModel,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var prompting by remember { mutableStateOf(false) }

    fun requestUnlock() {
        if (activity == null) {
            error = context.getString(R.string.biometric_lock_unavailable)
            return
        }
        prompting = true
        error = null
        scope.launch {
            val payload = viewModel.protectedPayload()
            if (payload == null) {
                prompting = false
                error = context.getString(R.string.biometric_lock_unavailable)
                return@launch
            }
            val cipher = try {
                BiometricSessionKey.createDecryptCipher()
            } catch (_: BiometricSessionKey.Invalidated) {
                prompting = false
                viewModel.clearInvalidatedSession()
                error = context.getString(R.string.biometric_session_invalidated)
                return@launch
            } catch (cause: Exception) {
                prompting = false
                error = cause.message ?: context.getString(R.string.biometric_lock_failed)
                return@launch
            }
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult,
                    ) {
                        viewModel.unlockSession(payload, cipher) { outcome ->
                            prompting = false
                            if (outcome.isFailure) {
                                error = outcome.exceptionOrNull()?.message
                                    ?: context.getString(R.string.biometric_lock_failed)
                            }
                        }
                    }

                    override fun onAuthenticationError(
                        errorCode: Int,
                        errString: CharSequence,
                    ) {
                        prompting = false
                        error = when (errorCode) {
                            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
                            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
                            -> context.getString(R.string.biometric_lock_unavailable)
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_CANCELED,
                            -> null
                            else -> errString.toString()
                        }
                    }

                    override fun onAuthenticationFailed() {
                        error = context.getString(R.string.biometric_lock_failed)
                    }
                },
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(context.getString(R.string.biometric_lock_title))
                    .setSubtitle(context.getString(R.string.biometric_lock_subtitle))
                    .setNegativeButtonText(context.getString(R.string.biometric_lock_cancel))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build(),
                BiometricPrompt.CryptoObject(cipher),
            )
        }
    }

    LaunchedEffect(activity) {
        if (activity != null) requestUnlock()
    }

    // Never leave the activity through BACK while the session is locked.
    BackHandler {}

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Fingerprint,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.biometric_lock_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.biometric_lock_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (error != null) {
                Text(
                    text = error.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
            Button(onClick = ::requestUnlock, enabled = !prompting) {
                Text(
                    stringResource(
                        if (prompting) R.string.biometric_lock_waiting
                        else R.string.biometric_lock_retry
                    )
                )
            }
            TextButton(onClick = onSignOut) {
                Text(stringResource(R.string.biometric_lock_sign_out))
            }
        }
    }
}
