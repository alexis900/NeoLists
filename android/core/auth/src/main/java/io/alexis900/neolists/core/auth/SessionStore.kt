package io.alexis900.neolists.core.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AesGcmKeyManager
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.alexis900.neolists.core.model.UserSession
import io.alexis900.neolists.core.model.UuidV7
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

private val Context.authDataStore: DataStore<Preferences> by preferencesDataStore(name = "neolist_auth")

@Serializable
data class StoredSession(
    val serverUrl: String,
    val userId: String,
    val email: String?,
    val displayName: String,
    val avatarColor: String,
    val avatarUrl: String? = null,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val isExpired: Boolean = false
) {
    fun toDomain(): UserSession = UserSession(
        serverUrl = serverUrl,
        userId = userId,
        email = email,
        displayName = displayName,
        avatarColor = avatarColor,
        avatarUrl = avatarUrl,
        deviceId = deviceId,
        isExpired = isExpired
    )
}

@Singleton
class SessionStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aead: Aead
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val keySessionCipher = stringPreferencesKey("encrypted_session_v1")
    private val keySessionCipherV2 = stringPreferencesKey("encrypted_session_v2")
    private val keyDeviceId = stringPreferencesKey("device_id_v1")
    private val keyServerUrl = stringPreferencesKey("server_url_v1")
    private val keyBiometricLock = booleanPreferencesKey("biometric_lock_v1")
    private val keyBiometricTimeout = intPreferencesKey("biometric_timeout_seconds_v1")
    private val keyReminderRepeat = intPreferencesKey("reminder_repeat_minutes_v1")
    private val keyTheme = stringPreferencesKey("theme_v1")

    /** Session decrypted after BiometricPrompt.CryptoObject in this process. */
    private val unlockedSession = MutableStateFlow<StoredSession?>(null)

    val sessionFlow: Flow<UserSession?> = combine(
        context.authDataStore.data,
        unlockedSession,
    ) { prefs, memory ->
        when {
            memory != null -> memory.toDomain()
            prefs[keySessionCipherV2] != null -> null
            else -> decodeSession(prefs[keySessionCipher])?.toDomain()
        }
    }

    /** Whether a biometric-bound session blob exists and is still locked. */
    val protectedSessionFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keySessionCipherV2] != null
    }

    suspend fun hasProtectedSession(): Boolean =
        context.authDataStore.data.first()[keySessionCipherV2] != null

    /** Whether the app asks for biometrics before showing a stored session. */
    val biometricLockFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyBiometricLock] ?: false
    }

    suspend fun isBiometricLockEnabled(): Boolean =
        context.authDataStore.data.first()[keyBiometricLock] ?: false

    suspend fun setBiometricLock(enabled: Boolean) {
        context.authDataStore.edit { prefs ->
            prefs[keyBiometricLock] = enabled
        }
    }

    /** Seconds in the background before the app locks again. */
    val biometricTimeoutFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        prefs[keyBiometricTimeout] ?: DEFAULT_BIOMETRIC_TIMEOUT_SECONDS
    }

    suspend fun setBiometricTimeout(seconds: Int) {
        context.authDataStore.edit { prefs ->
            prefs[keyBiometricTimeout] = seconds.coerceIn(0, MAX_BIOMETRIC_TIMEOUT_SECONDS)
        }
    }

    /** Minutes between repeated reminders for open due tasks; 0 disables them. */
    val reminderRepeatFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        prefs[keyReminderRepeat] ?: DEFAULT_REMINDER_REPEAT_MINUTES
    }

    suspend fun getReminderRepeatMinutes(): Int =
        context.authDataStore.data.first()[keyReminderRepeat] ?: DEFAULT_REMINDER_REPEAT_MINUTES

    suspend fun setReminderRepeatMinutes(minutes: Int) {
        context.authDataStore.edit { prefs ->
            prefs[keyReminderRepeat] = minutes.coerceIn(0, MAX_REMINDER_REPEAT_MINUTES)
        }
    }

    /** Syncable theme preference: system, light or dark. */
    val themeFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyTheme] ?: "system"
    }

    suspend fun getTheme(): String = context.authDataStore.data.first()[keyTheme] ?: "system"

    suspend fun setTheme(theme: String) {
        val normalized = when (theme) {
            "light", "dark" -> theme
            else -> "system"
        }
        context.authDataStore.edit { prefs ->
            prefs[keyTheme] = normalized
        }
    }



    val serverUrlFlow: Flow<String?> = context.authDataStore.data.map { prefs ->
        prefs[keyServerUrl]?.takeIf { it.isNotBlank() }
    }

    suspend fun getOrCreateDeviceId(): String {
        val current = context.authDataStore.data.first()[keyDeviceId]
        if (!current.isNullOrBlank()) return current
        val created = UuidV7.generate()
        context.authDataStore.edit { prefs ->
            prefs[keyDeviceId] = prefs[keyDeviceId] ?: created
        }
        return context.authDataStore.data.first()[keyDeviceId] ?: created
    }

    suspend fun getStoredSession(): StoredSession? {
        unlockedSession.value?.let { return it }
        val prefs = context.authDataStore.data.first()
        if (prefs[keySessionCipherV2] != null) return null
        return decodeSession(prefs[keySessionCipher])
    }

    suspend fun getServerUrl(): String? =
        context.authDataStore.data.first()[keyServerUrl]?.takeIf { it.isNotBlank() }

    suspend fun saveServerUrl(serverUrl: String) {
        context.authDataStore.edit { prefs ->
            prefs[keyServerUrl] = serverUrl
        }
    }

    suspend fun saveSession(session: StoredSession) {
        unlockedSession.value = session
        val plaintext = json.encodeToString(session).toByteArray(Charsets.UTF_8)
        val biometricLock = context.authDataStore.data.first()[keyBiometricLock] ?: false
        val protected = if (biometricLock) {
            ensureUsableKey()
            runCatching { BiometricSessionKey.encrypt(plaintext) }.getOrNull()
        } else {
            null
        }
        context.authDataStore.edit { prefs ->
            when {
                protected != null -> {
                    prefs[keySessionCipherV2] = protected
                    prefs.remove(keySessionCipher)
                }
                // Keep the previous protected blob instead of downgrading to v1.
                biometricLock -> Unit
                else -> {
                    val ciphertext = aead.encrypt(plaintext, AAD)
                    prefs[keySessionCipher] = Base64.getEncoder().encodeToString(ciphertext)
                    prefs.remove(keySessionCipherV2)
                }
            }
            prefs[keyDeviceId] = session.deviceId
            prefs[keyServerUrl] = session.serverUrl
        }
    }

    suspend fun updateTokens(accessToken: String, refreshToken: String) {
        val existing = getStoredSession() ?: return
        saveSession(
            existing.copy(
                accessToken = accessToken,
                refreshToken = refreshToken,
                isExpired = false
            )
        )
    }

    suspend fun markSessionExpired() {
        val existing = getStoredSession() ?: return
        saveSession(existing.copy(isExpired = true))
    }

    /** Migrates a Tink-encrypted session to the biometric-bound format. */
    suspend fun protectSession() {
        val session = unlockedSession.value ?: getStoredSession() ?: return
        unlockedSession.value = session
        ensureUsableKey()
        val plaintext = json.encodeToString(session).toByteArray(Charsets.UTF_8)
        val protected = BiometricSessionKey.encrypt(plaintext)
        context.authDataStore.edit { prefs ->
            prefs[keySessionCipherV2] = protected
            prefs.remove(keySessionCipher)
        }
    }

    /** Reverts a biometric-bound session to the Tink format. */
    suspend fun disableProtection() {
        val session = unlockedSession.value ?: getStoredSession() ?: return
        unlockedSession.value = session
        val plaintext = json.encodeToString(session).toByteArray(Charsets.UTF_8)
        val ciphertext = aead.encrypt(plaintext, AAD)
        context.authDataStore.edit { prefs ->
            prefs[keySessionCipher] = Base64.getEncoder().encodeToString(ciphertext)
            prefs.remove(keySessionCipherV2)
        }
    }

    suspend fun protectedPayload(): ProtectedSessionPayload? {
        val encoded = context.authDataStore.data.first()[keySessionCipherV2] ?: return null
        return runCatching { BiometricSessionKey.decode(encoded) }.getOrNull()
    }

    /** Decrypts the protected session after a successful CryptoObject prompt. */
    suspend fun unlockProtectedSession(
        payload: ProtectedSessionPayload,
        cipher: javax.crypto.Cipher,
    ): Result<Unit> = runCatching {
        val plaintext = BiometricSessionKey.decrypt(payload, cipher)
        val session = json.decodeFromString<StoredSession>(String(plaintext, Charsets.UTF_8))
        unlockedSession.value = session
    }

    fun lockSession() {
        unlockedSession.value = null
    }

    suspend fun clearSession() {
        unlockedSession.value = null
        context.authDataStore.edit { prefs ->
            prefs.remove(keySessionCipher)
            prefs.remove(keySessionCipherV2)
        }
        BiometricSessionKey.clear()
    }

    private fun ensureUsableKey() {
        // A key invalidated by a biometric enrolment change could wrap a payload
        // nothing can unwrap later, so replace it before writing.
        runCatching { BiometricSessionKey.createDecryptCipher() }
            .onFailure { if (it is BiometricSessionKey.Invalidated) BiometricSessionKey.clear() }
    }

    private fun decodeSession(encoded: String?): StoredSession? {
        if (encoded.isNullOrBlank()) return null
        return runCatching {
            val cipherBytes = Base64.getDecoder().decode(encoded)
            val plain = aead.decrypt(cipherBytes, AAD)
            json.decodeFromString<StoredSession>(String(plain, Charsets.UTF_8))
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_BIOMETRIC_TIMEOUT_SECONDS = 30
        const val MAX_BIOMETRIC_TIMEOUT_SECONDS = 3600
        const val DEFAULT_REMINDER_REPEAT_MINUTES = 120
        const val MAX_REMINDER_REPEAT_MINUTES = 24 * 60

        /** Selectable repeat intervals in minutes; 0 disables repetition. */
        val REMINDER_REPEAT_OPTIONS = listOf(0, 30, 60, 120, 240, 480)

        private val AAD = "neolist-session-v1".toByteArray(Charsets.UTF_8)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AuthModule {
    @Provides
    @Singleton
    fun provideAead(@ApplicationContext context: Context): Aead {
        AeadConfig.register()
        return AndroidKeysetManager.Builder()
            .withSharedPref(context, "neolist_tink_keyset", "neolist_tink_prefs")
            .withKeyTemplate(AesGcmKeyManager.aes256GcmTemplate())
            .withMasterKeyUri("android-keystore://neolist_master_key")
            .build()
            .keysetHandle
            .getPrimitive(Aead::class.java)
    }
}
