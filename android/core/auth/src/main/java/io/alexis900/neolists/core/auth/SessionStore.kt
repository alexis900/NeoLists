package io.alexis900.neolists.core.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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
    private val keyDeviceId = stringPreferencesKey("device_id_v1")
    private val keyServerUrl = stringPreferencesKey("server_url_v1")

    val sessionFlow: Flow<UserSession?> = context.authDataStore.data.map { prefs ->
        decodeSession(prefs[keySessionCipher])?.toDomain()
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
        val prefs = context.authDataStore.data.first()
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
        val plaintext = json.encodeToString(session).toByteArray(Charsets.UTF_8)
        val ciphertext = aead.encrypt(plaintext, AAD)
        val encoded = Base64.getEncoder().encodeToString(ciphertext)
        context.authDataStore.edit { prefs ->
            prefs[keySessionCipher] = encoded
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

    suspend fun clearSession() {
        context.authDataStore.edit { prefs ->
            prefs.remove(keySessionCipher)
        }
    }

    private fun decodeSession(encoded: String?): StoredSession? {
        if (encoded.isNullOrBlank()) return null
        return runCatching {
            val cipherBytes = Base64.getDecoder().decode(encoded)
            val plain = aead.decrypt(cipherBytes, AAD)
            json.decodeFromString<StoredSession>(String(plain, Charsets.UTF_8))
        }.getOrNull()
    }

    private companion object {
        val AAD = "neolist-session-v1".toByteArray(Charsets.UTF_8)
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
