package com.example.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.SoftphoneRepository
import com.example.core.model.NetworkDiagnosticsSnapshot
import com.example.core.model.RoutingMode
import com.example.core.model.RtpStatsSnapshot
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipLogEntry
import com.example.core.model.SipRegistrationState
import com.example.core.model.SoftphonePreferences
import com.example.core.model.ThemeMode
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.security.SecureCredentialStore
import com.example.notifications.SipForegroundService
import com.example.sip.SipEngine
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: SoftphonePreferences = SoftphonePreferences(),
    val sipConfig: SipAccountConfig = SipAccountConfig(),
    val sipRegState: SipRegistrationState = SipRegistrationState.Unconfigured,
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val simPermissionRequired: Boolean = false,
    val telephonySupported: Boolean = true,
    val rtpStats: RtpStatsSnapshot = RtpStatsSnapshot(),
    val sipLogs: List<SipLogEntry> = emptyList(),
    val diagnostics: NetworkDiagnosticsSnapshot = NetworkDiagnosticsSnapshot(),
    val sipEngineName: String = "",
)

class SettingsViewModel(
    private val appContext: Context,
    private val repository: SoftphoneRepository,
    private val preferencesStore: SettingsPreferencesStore,
    private val credentialStore: SecureCredentialStore,
    private val simDiscoveryManager: SimDiscoveryManager,
    private val sipEngine: SipEngine,
    private val diagnosticsCollector: NetworkDiagnosticsCollector,
) : ViewModel() {

    private val _diagnostics = MutableStateFlow(diagnosticsCollector.captureSnapshot(null))
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val coreSettingsFlow = combine(
        preferencesStore.preferencesFlow,
        repository.sipAccountFlow,
        sipEngine.registrationState,
        simDiscoveryManager.state,
    ) { prefs, sipCfg, sipReg, simState ->
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()
        val permReq = simState is SimDiscoveryState.PermissionRequired
        val telSupported = (simState as? SimDiscoveryState.Ready)?.telephonySupported ?: true
        CoreSlice(prefs, sipCfg, sipReg, sims, permReq, telSupported)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        coreSettingsFlow,
        sipEngine.rtpStats,
        sipEngine.sipLogs,
        _diagnostics,
    ) { core, rtp, logs, diag ->
        SettingsUiState(
            preferences = core.prefs,
            sipConfig = core.sipCfg,
            sipRegState = core.sipReg,
            activeSims = core.sims,
            simPermissionRequired = core.permReq,
            telephonySupported = core.telSupported,
            rtpStats = rtp,
            sipLogs = logs,
            diagnostics = diag,
            sipEngineName = sipEngine.engineName,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(sipEngineName = sipEngine.engineName),
    )

    fun refreshDiagnostics() {
        simDiscoveryManager.refresh()
        _diagnostics.value = diagnosticsCollector.captureSnapshot(sipEngine.stunMappedAddress.value)
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesStore.setThemeMode(mode) }
    }

    fun setRoutingMode(mode: RoutingMode) {
        viewModelScope.launch { preferencesStore.setRoutingMode(mode) }
    }

    fun setDefaultSimSubscriptionId(subId: Int?) {
        viewModelScope.launch { preferencesStore.setDefaultSimSubscriptionId(subId) }
    }

    fun setVibrationEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setVibrationEnabled(enabled) }
    }

    fun setPreferBluetoothAudio(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setPreferBluetoothAudio(enabled) }
    }

    fun setDialPadHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setDialPadHapticsEnabled(enabled) }
    }

    fun setRingtoneUri(uri: String?) {
        viewModelScope.launch { preferencesStore.setRingtoneUri(uri) }
    }

    fun setBackgroundSipEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setBackgroundSipEnabled(enabled)
            if (enabled) {
                SipForegroundService.start(appContext)
                _messages.emit("Background SIP foreground service started.")
            } else {
                SipForegroundService.stop(appContext)
                _messages.emit("Background SIP foreground service stopped.")
            }
        }
    }

    fun saveSipAccount(config: SipAccountConfig, newPassword: String?, registerNow: Boolean) {
        viewModelScope.launch {
            repository.saveSipAccount(config, newPassword)
            val (savedCfg, storedPwd) = repository.getSipAccountWithPassword()
            if (registerNow && savedCfg.enabled && savedCfg.isConfigured) {
                if (storedPwd.isNullOrEmpty()) {
                    _messages.emit("SIP settings saved. Enter your SIP password to register.")
                } else {
                    sipEngine.register(savedCfg, storedPwd)
                    _messages.emit("Encrypted credentials saved. Registering with ${savedCfg.domain}...")
                }
            } else {
                if (!savedCfg.enabled) sipEngine.unregister()
                _messages.emit("SIP account configuration saved securely.")
            }
        }
    }

    fun registerSipNow() {
        viewModelScope.launch {
            val (cfg, pwd) = repository.getSipAccountWithPassword()
            if (!cfg.isConfigured) {
                _messages.emit("Complete SIP username, domain, and port first.")
                return@launch
            }
            if (pwd.isNullOrEmpty()) {
                _messages.emit("Enter and save your SIP password first.")
                return@launch
            }
            sipEngine.register(cfg.copy(enabled = true), pwd)
        }
    }

    fun unregisterSipNow() {
        sipEngine.unregister()
    }

    fun deleteSipAccount() {
        viewModelScope.launch {
            sipEngine.unregister()
            repository.deleteSipAccount()
            _messages.emit("SIP account and encrypted credentials removed.")
        }
    }

    fun enableAppLockWithPin(pin: String) {
        viewModelScope.launch {
            runCatching {
                credentialStore.setAppLockPin(pin)
                preferencesStore.setAppLockState(enabled = true, hasPin = true)
            }.onSuccess {
                _messages.emit("App Lock PIN enabled.")
            }.onFailure { err ->
                _messages.emit(err.localizedMessage ?: "Invalid PIN (use 4-8 digits).")
            }
        }
    }

    fun disableAppLock() {
        viewModelScope.launch {
            credentialStore.clearAppLockPin()
            preferencesStore.setAppLockState(enabled = false, hasPin = false)
            _messages.emit("App Lock disabled.")
        }
    }

    suspend fun verifyPin(pin: String): Boolean = credentialStore.verifyAppLockPin(pin)

    fun secureWipeAllData() {
        viewModelScope.launch {
            sipEngine.unregister()
            SipForegroundService.stop(appContext)
            repository.secureWipeAllLocalData()
            _messages.emit("All local contacts, call history, preferences, and Keystore keys securely erased.")
        }
    }

    private data class CoreSlice(
        val prefs: SoftphonePreferences,
        val sipCfg: SipAccountConfig,
        val sipReg: SipRegistrationState,
        val sims: List<SimSubscriptionInfo>,
        val permReq: Boolean,
        val telSupported: Boolean,
    )
}
