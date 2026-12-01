package com.example.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.AccentPalette
import com.example.core.model.RoutingMode
import com.example.core.model.SoftphonePreferences
import com.example.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "softphone_settings"
)

class SettingsPreferencesStore(private val context: Context) {

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        private val KEY_ROUTING_MODE = stringPreferencesKey("routing_mode")
        private val KEY_DEFAULT_SIM_SUB_ID = intPreferencesKey("default_sim_sub_id")
        private val KEY_BACKGROUND_SIP = booleanPreferencesKey("background_sip_enabled")
        private val KEY_VIBRATION = booleanPreferencesKey("vibration_enabled")
        private val KEY_RINGTONE_URI = stringPreferencesKey("ringtone_uri")
        private val KEY_PREFER_BT = booleanPreferencesKey("prefer_bt_audio")
        private val KEY_DIAL_HAPTICS = booleanPreferencesKey("dial_pad_haptics")
        private val KEY_APP_LOCK = booleanPreferencesKey("app_lock_enabled")
        private val KEY_HAS_APP_LOCK_PIN = booleanPreferencesKey("has_app_lock_pin")
        private val KEY_BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        private val KEY_SESSION_TIMEOUT_SEC = intPreferencesKey("session_timeout_seconds")
        private val KEY_MASK_SENSITIVE = booleanPreferencesKey("mask_sensitive_info")
        private val KEY_RECORDING_DISCLOSURE = booleanPreferencesKey("recording_disclosure")
        private val KEY_SEARCH_HISTORY = stringPreferencesKey("dialer_search_history")
    }

    val preferencesFlow: Flow<SoftphonePreferences> = context.settingsDataStore.data.map { prefs ->
        SoftphonePreferences(
            themeMode = prefs[KEY_THEME_MODE]?.let { name ->
                ThemeMode.entries.firstOrNull { it.name == name }
            } ?: ThemeMode.AMOLED,
            accentPalette = prefs[KEY_ACCENT_PALETTE]?.let { name ->
                AccentPalette.entries.firstOrNull { it.name == name }
            } ?: AccentPalette.SIGNAL_TEAL,
            routingMode = prefs[KEY_ROUTING_MODE]?.let { name ->
                RoutingMode.entries.firstOrNull { it.name == name }
            } ?: RoutingMode.ASK_EVERY_TIME,
            defaultSimSubscriptionId = prefs[KEY_DEFAULT_SIM_SUB_ID],
            backgroundSipEnabled = prefs[KEY_BACKGROUND_SIP] ?: false,
            vibrationEnabled = prefs[KEY_VIBRATION] ?: true,
            ringtoneUri = prefs[KEY_RINGTONE_URI],
            preferBluetoothAudio = prefs[KEY_PREFER_BT] ?: true,
            dialPadHapticsEnabled = prefs[KEY_DIAL_HAPTICS] ?: true,
            appLockEnabled = prefs[KEY_APP_LOCK] ?: false,
            hasAppLockPin = prefs[KEY_HAS_APP_LOCK_PIN] ?: false,
            biometricLockEnabled = prefs[KEY_BIOMETRIC_LOCK] ?: false,
            sessionTimeoutSeconds = prefs[KEY_SESSION_TIMEOUT_SEC] ?: 300,
            maskSensitiveInfo = prefs[KEY_MASK_SENSITIVE] ?: false,
            callRecordingDisclosureAccepted = prefs[KEY_RECORDING_DISCLOSURE] ?: false,
        )
    }

    val searchHistoryFlow: Flow<List<String>> = context.settingsDataStore.data.map { prefs ->
        prefs[KEY_SEARCH_HISTORY]
            ?.split("\u001F")
            ?.filter { it.isNotBlank() }
            ?: emptyList()
    }

    suspend fun getSnapshot(): SoftphonePreferences = preferencesFlow.first()

    suspend fun restorePreferences(prefs: SoftphonePreferences) {
        context.settingsDataStore.edit { store ->
            store[KEY_THEME_MODE] = prefs.themeMode.name
            store[KEY_ACCENT_PALETTE] = prefs.accentPalette.name
            store[KEY_ROUTING_MODE] = prefs.routingMode.name
            if (prefs.defaultSimSubscriptionId == null) {
                store.remove(KEY_DEFAULT_SIM_SUB_ID)
            } else {
                store[KEY_DEFAULT_SIM_SUB_ID] = prefs.defaultSimSubscriptionId
            }
            store[KEY_BACKGROUND_SIP] = prefs.backgroundSipEnabled
            store[KEY_VIBRATION] = prefs.vibrationEnabled
            if (prefs.ringtoneUri.isNullOrBlank()) {
                store.remove(KEY_RINGTONE_URI)
            } else {
                store[KEY_RINGTONE_URI] = prefs.ringtoneUri
            }
            store[KEY_PREFER_BT] = prefs.preferBluetoothAudio
            store[KEY_DIAL_HAPTICS] = prefs.dialPadHapticsEnabled
            store[KEY_SESSION_TIMEOUT_SEC] = prefs.sessionTimeoutSeconds
            store[KEY_MASK_SENSITIVE] = prefs.maskSensitiveInfo
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setAccentPalette(palette: AccentPalette) {
        context.settingsDataStore.edit { it[KEY_ACCENT_PALETTE] = palette.name }
    }

    suspend fun setRoutingMode(mode: RoutingMode) {
        context.settingsDataStore.edit { it[KEY_ROUTING_MODE] = mode.name }
    }

    suspend fun setDefaultSimSubscriptionId(subId: Int?) {
        context.settingsDataStore.edit { prefs ->
            if (subId == null) prefs.remove(KEY_DEFAULT_SIM_SUB_ID)
            else prefs[KEY_DEFAULT_SIM_SUB_ID] = subId
        }
    }

    suspend fun setBackgroundSipEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_BACKGROUND_SIP] = enabled }
    }

    suspend fun setVibrationEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_VIBRATION] = enabled }
    }

    suspend fun setRingtoneUri(uri: String?) {
        context.settingsDataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(KEY_RINGTONE_URI)
            else prefs[KEY_RINGTONE_URI] = uri
        }
    }

    suspend fun setPreferBluetoothAudio(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_PREFER_BT] = enabled }
    }

    suspend fun setDialPadHapticsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_DIAL_HAPTICS] = enabled }
    }

    suspend fun setAppLockState(enabled: Boolean, hasPin: Boolean) {
        context.settingsDataStore.edit {
            it[KEY_APP_LOCK] = enabled
            it[KEY_HAS_APP_LOCK_PIN] = hasPin
            if (!enabled) {
                it[KEY_BIOMETRIC_LOCK] = false
            }
        }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setSessionTimeoutSeconds(seconds: Int) {
        context.settingsDataStore.edit { it[KEY_SESSION_TIMEOUT_SEC] = seconds.coerceAtLeast(0) }
    }

    suspend fun setMaskSensitiveInfo(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_MASK_SENSITIVE] = enabled }
    }

    suspend fun addSearchHistoryTerm(query: String) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_HISTORY]
                ?.split("\u001F")
                ?.filter { it.isNotBlank() && !it.equals(cleaned, ignoreCase = true) }
                ?: emptyList()
            val updated = (listOf(cleaned) + current).take(12)
            prefs[KEY_SEARCH_HISTORY] = updated.joinToString("\u001F")
        }
    }

    suspend fun clearSearchHistory() {
        context.settingsDataStore.edit { it.remove(KEY_SEARCH_HISTORY) }
    }

    suspend fun clearAll() {
        context.settingsDataStore.edit { it.clear() }
    }
}
