package io.alexis900.neolists

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * The stored session is wrapped with a Keystore key that requires biometric
 * authentication, so the prompt is biometric-only.
 */
private fun allowedAuthenticators(): Int =
    BiometricManager.Authenticators.BIOMETRIC_STRONG

/** Whether the device has a biometric authenticator usable for the session key. */
fun biometricAvailable(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(allowedAuthenticators()) ==
        BiometricManager.BIOMETRIC_SUCCESS

/**
 * Shows the system biometric prompt. The callbacks run on the main thread.
 * [onError] receives the AndroidX error code and its localized message.
 */
fun promptBiometric(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    negativeButton: String,
    onSuccess: () -> Unit,
    onError: (Int, CharSequence) -> Unit,
    onFailed: () -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errorCode, errString)
            }

            override fun onAuthenticationFailed() {
                onFailed()
            }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setNegativeButtonText(negativeButton)
        .setAllowedAuthenticators(allowedAuthenticators())
        .build()
    prompt.authenticate(info)
}
