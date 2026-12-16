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
    private val keyAccentColor = stringPreferencesKey("accent_color_v1")
    private val keyDefaultDueHour = intPreferencesKey("default_due_hour_v1")
    private val keyWeekStart = stringPreferencesKey("week_start_v1")
    private val keyDefaultTaskView = stringPreferencesKey("default_task_view_v1")
    private val keyQuietHoursEnabled = booleanPreferencesKey("quiet_hours_enabled_v1")
    private val keyQuietHoursStart = intPreferencesKey("quiet_hours_start_v1")
    private val keyQuietHoursEnd = intPreferencesKey("quiet_hours_end_v1")
    private val keyNotificationSound = booleanPreferencesKey("notification_sound_v1")
    private val keyNotificationVibration = booleanPreferencesKey("notification_vibration_v1")
    private val keyTimeFormat = stringPreferencesKey("time_format_v1")
    private val keyDateFormat = stringPreferencesKey("date_format_v1")
    private val keyLanguage = stringPreferencesKey("language_v1")
    private val keyWifiOnlySync = booleanPreferencesKey("wifi_only_sync_v1")
    private val keyTextScale = stringPreferencesKey("text_scale_v1")
    private val keyRelativeDates = booleanPreferencesKey("relative_dates_v1")
    private val keyDayStartHour = intPreferencesKey("day_start_hour_v1")
    private val keyTrustUserCas = booleanPreferencesKey("trust_user_cas_v1")
    private val keyOledBlack = booleanPreferencesKey("oled_black_v1")
    private val keyHiddenNavTabs = stringPreferencesKey("hidden_nav_tabs_v1")
    private val keyNavTaskBadge = booleanPreferencesKey("nav_task_badge_v1")
    private val keyNavTabOrder = stringPreferencesKey("nav_tab_order_v1")
    private val keyFabPosition = stringPreferencesKey("fab_position_v1")
    private val keyQuickAddActions = stringPreferencesKey("quick_add_actions_v1")
    private val keyHelpMarkdownEs = stringPreferencesKey("help_markdown_es_v1")
    private val keyHelpMarkdownEn = stringPreferencesKey("help_markdown_en_v1")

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

    /** Syncable accent colour: one of the known palette names. */
    val accentColorFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyAccentColor] ?: DEFAULT_ACCENT
    }

    suspend fun getAccentColor(): String = context.authDataStore.data.first()[keyAccentColor] ?: DEFAULT_ACCENT

    suspend fun setAccentColor(accent: String) {
        val normalized = if (accent in ACCENTS) accent else DEFAULT_ACCENT
        context.authDataStore.edit { prefs ->
            prefs[keyAccentColor] = normalized
        }
    }

    /** Default hour (0-23) used when a due date is chosen without a time. */
    val defaultDueHourFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        (prefs[keyDefaultDueHour] ?: DEFAULT_DUE_HOUR).coerceIn(0, 23)
    }

    suspend fun setDefaultDueHour(hour: Int) {
        context.authDataStore.edit { prefs ->
            prefs[keyDefaultDueHour] = hour.coerceIn(0, 23)
        }
    }

    suspend fun getDefaultDueHour(): Int =
        (context.authDataStore.data.first()[keyDefaultDueHour] ?: DEFAULT_DUE_HOUR).coerceIn(0, 23)

    /** First day of the week for the calendar: monday or sunday. */
    val weekStartFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyWeekStart] ?: "monday"
    }

    suspend fun setWeekStart(value: String) {
        context.authDataStore.edit { prefs ->
            prefs[keyWeekStart] = if (value == "sunday") "sunday" else "monday"
        }
    }

    suspend fun getWeekStart(): String =
        context.authDataStore.data.first()[keyWeekStart] ?: "monday"

    /** View selected when the Tasks screen is first opened: today, all or calendar. */
    val defaultTaskViewFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyDefaultTaskView] ?: "all"
    }

    suspend fun setDefaultTaskView(value: String) {
        val normalized = when (value) {
            "today", "calendar" -> value
            else -> "all"
        }
        context.authDataStore.edit { prefs ->
            prefs[keyDefaultTaskView] = normalized
        }
    }

    suspend fun getDefaultTaskView(): String =
        context.authDataStore.data.first()[keyDefaultTaskView] ?: "all"

    /** Silence reminders inside the quiet-hours window. */
    val quietHoursEnabledFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyQuietHoursEnabled] ?: false
    }

    val quietHoursStartFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        (prefs[keyQuietHoursStart] ?: 23).coerceIn(0, 23)
    }

    val quietHoursEndFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        (prefs[keyQuietHoursEnd] ?: 8).coerceIn(0, 23)
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyQuietHoursEnabled] = enabled }
    }

    suspend fun setQuietHours(start: Int, end: Int) {
        context.authDataStore.edit { prefs ->
            prefs[keyQuietHoursStart] = start.coerceIn(0, 23)
            prefs[keyQuietHoursEnd] = end.coerceIn(0, 23)
        }
    }

    suspend fun getQuietHoursEnabled(): Boolean =
        context.authDataStore.data.first()[keyQuietHoursEnabled] ?: false

    suspend fun getQuietHoursStart(): Int =
        (context.authDataStore.data.first()[keyQuietHoursStart] ?: 23).coerceIn(0, 23)

    suspend fun getQuietHoursEnd(): Int =
        (context.authDataStore.data.first()[keyQuietHoursEnd] ?: 8).coerceIn(0, 23)

    val notificationSoundFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyNotificationSound] ?: true
    }

    val notificationVibrationFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyNotificationVibration] ?: true
    }

    suspend fun setNotificationSound(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyNotificationSound] = enabled }
    }

    suspend fun setNotificationVibration(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyNotificationVibration] = enabled }
    }

    /** Device-local: only sync when the active network is unmetered. */
    val wifiOnlySyncFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyWifiOnlySync] ?: false
    }

    suspend fun getWifiOnlySync(): Boolean =
        context.authDataStore.data.first()[keyWifiOnlySync] ?: false

    suspend fun setWifiOnlySync(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyWifiOnlySync] = enabled }
    }

    /** Device-local hidden bottom navigation tabs ("tasks", "habits", "lists", "spaces"). */
    val hiddenNavTabsFlow: Flow<Set<String>> = context.authDataStore.data.map { prefs ->
        prefs[keyHiddenNavTabs]
            ?.split(',')
            ?.filter { it in NAV_TABS }
            ?.toSet()
            ?: emptySet()
    }

    suspend fun getHiddenNavTabs(): Set<String> =
        context.authDataStore.data.first()[keyHiddenNavTabs]
            ?.split(',')
            ?.filter { it in NAV_TABS }
            ?.toSet()
            ?: emptySet()

    suspend fun getNavTabOrder(): List<String> =
        normalizeNavOrder(context.authDataStore.data.first()[keyNavTabOrder])

    suspend fun setHiddenNavTabs(tabs: Set<String>) {
        context.authDataStore.edit { prefs ->
            prefs[keyHiddenNavTabs] = tabs.filter { it in NAV_TABS }.toSet().joinToString(",")
        }
    }

    suspend fun setHiddenNavTab(tab: String, hidden: Boolean) {
        if (tab !in NAV_TABS) return
        context.authDataStore.edit { prefs ->
            val current = prefs[keyHiddenNavTabs]
                ?.split(',')
                ?.filter { it in NAV_TABS }
                ?.toSet()
                ?: emptySet()
            val updated = if (hidden) current + tab else current - tab
            prefs[keyHiddenNavTabs] = updated.joinToString(",")
        }
    }

    val navTaskBadgeFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyNavTaskBadge] ?: true
    }

    /** Device-local order of the optional bottom navigation tabs. */
    val navTabOrderFlow: Flow<List<String>> = context.authDataStore.data.map { prefs ->
        normalizeNavOrder(prefs[keyNavTabOrder])
    }

    val fabPositionFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        normalizeFabPosition(prefs[keyFabPosition])
    }

    val quickAddActionsFlow: Flow<List<io.alexis900.neolists.core.model.QuickAddActionPreference>> =
        context.authDataStore.data.map { prefs ->
            io.alexis900.neolists.core.model.QuickAddConfig.parse(prefs[keyQuickAddActions])
        }

    suspend fun getQuickAddActionsRaw(): String =
        context.authDataStore.data.first()[keyQuickAddActions]
            ?.takeIf { it.isNotBlank() }
            ?: io.alexis900.neolists.core.model.QuickAddConfig.DEFAULT_WIRE

    suspend fun setQuickAddActionsRaw(raw: String) {
        context.authDataStore.edit { prefs -> prefs[keyQuickAddActions] = raw }
    }

    private fun helpKey(lang: String) =
        if (lang == "es") keyHelpMarkdownEs else keyHelpMarkdownEn

    suspend fun getHelpMarkdown(lang: String): String? =
        context.authDataStore.data.first()[helpKey(lang)]?.takeIf { it.isNotBlank() }

    suspend fun setHelpMarkdown(lang: String, markdown: String) {
        context.authDataStore.edit { prefs -> prefs[helpKey(lang)] = markdown }
    }

    suspend fun getFabPosition(): String =
        normalizeFabPosition(context.authDataStore.data.first()[keyFabPosition])

    suspend fun setFabPosition(position: String) {
        context.authDataStore.edit { prefs ->
            prefs[keyFabPosition] = normalizeFabPosition(position)
        }
    }

    private fun normalizeFabPosition(raw: String?): String =
        if (raw == "left" || raw == "center") raw else "right"

    suspend fun setNavTabOrder(order: List<String>) {
        context.authDataStore.edit { prefs ->
            prefs[keyNavTabOrder] = normalizeNavOrder(order.joinToString(",")).joinToString(",")
        }
    }

    private fun normalizeNavOrder(raw: String?): List<String> {
        val parsed = raw?.split(',')?.filter { it in NAV_TABS }?.distinct().orEmpty()
        return parsed + NAV_TAB_DEFAULT_ORDER.filterNot { it in parsed }
    }

    suspend fun getNavTaskBadge(): Boolean =
        context.authDataStore.data.first()[keyNavTaskBadge] ?: true

    suspend fun setNavTaskBadge(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyNavTaskBadge] = enabled }
    }

    /** Device-local pure black background when using the dark theme. */
    val oledBlackFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyOledBlack] ?: false
    }

    suspend fun getOledBlack(): Boolean =
        context.authDataStore.data.first()[keyOledBlack] ?: false

    suspend fun setOledBlack(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyOledBlack] = enabled }
    }

    /** Device-local text size: small, normal or large. */
    val textScaleFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyTextScale] ?: "normal"
    }

    suspend fun setTextScale(scale: String) {
        val normalized = if (scale in setOf("small", "normal", "large")) scale else "normal"
        context.authDataStore.edit { prefs -> prefs[keyTextScale] = normalized }
    }

    /** Syncable preference: say today/tomorrow/yesterday instead of the date. */
    val relativeDatesFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyRelativeDates] ?: true
    }

    suspend fun getRelativeDates(): Boolean =
        context.authDataStore.data.first()[keyRelativeDates] ?: true

    suspend fun setRelativeDates(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyRelativeDates] = enabled }
    }

    /** Device-local: trust CAs installed by the user (internal CA / self-hosted). */
    val trustUserCaFlow: Flow<Boolean> = context.authDataStore.data.map { prefs ->
        prefs[keyTrustUserCas] ?: false
    }

    suspend fun getTrustUserCAs(): Boolean =
        context.authDataStore.data.first()[keyTrustUserCas] ?: false

    suspend fun setTrustUserCAs(enabled: Boolean) {
        context.authDataStore.edit { prefs -> prefs[keyTrustUserCas] = enabled }
    }

    /** Syncable preference: hour at which the logical day starts (0 = midnight). */
    val dayStartHourFlow: Flow<Int> = context.authDataStore.data.map { prefs ->
        (prefs[keyDayStartHour] ?: 0).coerceIn(0, 23)
    }

    suspend fun getDayStartHour(): Int =
        (context.authDataStore.data.first()[keyDayStartHour] ?: 0).coerceIn(0, 23)

    suspend fun setDayStartHour(hour: Int) {
        context.authDataStore.edit { prefs ->
            prefs[keyDayStartHour] = hour.coerceIn(0, 23)
        }
    }

    suspend fun getNotificationSound(): Boolean =
        context.authDataStore.data.first()[keyNotificationSound] ?: true

    suspend fun getNotificationVibration(): Boolean =
        context.authDataStore.data.first()[keyNotificationVibration] ?: true

    val timeFormatFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyTimeFormat] ?: "24h"
    }

    val dateFormatFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyDateFormat] ?: "dmy"
    }

    val languageFlow: Flow<String> = context.authDataStore.data.map { prefs ->
        prefs[keyLanguage] ?: "system"
    }

    suspend fun setTimeFormat(value: String) {
        context.authDataStore.edit { prefs ->
            prefs[keyTimeFormat] = if (value == "12h") "12h" else "24h"
        }
    }

    suspend fun setDateFormat(value: String) {
        context.authDataStore.edit { prefs ->
            prefs[keyDateFormat] = if (value == "mdy") "mdy" else "dmy"
        }
    }

    suspend fun setLanguage(value: String) {
        val normalized = when (value) {
            "es", "en" -> value
            else -> "system"
        }
        context.authDataStore.edit { prefs -> prefs[keyLanguage] = normalized }
    }

    suspend fun getTimeFormat(): String = context.authDataStore.data.first()[keyTimeFormat] ?: "24h"

    suspend fun getDateFormat(): String = context.authDataStore.data.first()[keyDateFormat] ?: "dmy"

    suspend fun getLanguage(): String = context.authDataStore.data.first()[keyLanguage] ?: "system"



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
        // The refresh token is no longer usable; do not keep stale credentials.
        saveSession(
            existing.copy(
                accessToken = "",
                refreshToken = "",
                isExpired = true
            )
        )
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
        const val DEFAULT_DUE_HOUR = 9

        /** Selectable repeat intervals in minutes; 0 disables repetition. */
        val REMINDER_REPEAT_OPTIONS = listOf(0, 30, 60, 120, 240, 480)

        private val AAD = "neolist-session-v1".toByteArray(Charsets.UTF_8)
        private val NAV_TABS = setOf("tasks", "habits", "lists", "spaces")
        private val NAV_TAB_DEFAULT_ORDER = listOf("tasks", "habits", "lists", "spaces")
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

private const val DEFAULT_ACCENT = "coral"
private val ACCENTS = setOf("system", "coral", "emerald", "blue", "indigo", "violet", "amber", "rose", "teal")
