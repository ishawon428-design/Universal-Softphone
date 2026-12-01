package com.example.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.billing.BillingManager
import com.example.billing.BusinessCustomerProfile
import com.example.billing.CompanyBrandingConfig
import com.example.billing.DistributionChannel
import com.example.billing.LicenseEntitlement
import com.example.billing.PaymentVerificationResult
import com.example.billing.PlanType
import com.example.core.data.CallQualityRecordEntity
import com.example.core.data.PurchaseHistoryEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.AccentPalette
import com.example.core.model.CallQualitySnapshot
import com.example.core.model.NetworkDiagnosticsSnapshot
import com.example.core.model.RoutingMode
import com.example.core.model.RtpStatsSnapshot
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipConnectivityTestResult
import com.example.core.model.SipLogEntry
import com.example.core.model.SipRegistrationState
import com.example.core.model.SoftphonePreferences
import com.example.core.model.ThemeMode
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.quality.CallQualityCalculator
import com.example.core.reliability.BatteryOptimizationHelper
import com.example.core.reliability.BatteryOptimizationStatus
import com.example.core.security.BackupRestoreSummary
import com.example.core.security.BiometricAuthHelper
import com.example.core.security.CrashGuardManager
import com.example.core.security.EncryptedBackupManager
import com.example.core.security.RedactedCrashEntry
import com.example.core.security.SecureCredentialStore
import com.example.notifications.SipForegroundService
import com.example.sip.SipConnectivityTester
import com.example.sip.SipEngine
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SettingsUiState(
    val preferences: SoftphonePreferences = SoftphonePreferences(),
    val sipConfig: SipAccountConfig = SipAccountConfig(),
    val sipAccounts: List<SipAccountConfig> = emptyList(),
    val sipRegState: SipRegistrationState = SipRegistrationState.Unconfigured,
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val simPermissionRequired: Boolean = false,
    val telephonySupported: Boolean = true,
    val rtpStats: RtpStatsSnapshot = RtpStatsSnapshot(),
    val sipLogs: List<SipLogEntry> = emptyList(),
    val diagnostics: NetworkDiagnosticsSnapshot = NetworkDiagnosticsSnapshot(),
    val callQuality: CallQualitySnapshot = CallQualitySnapshot(),
    val callQualityHistory: List<CallQualityRecordEntity> = emptyList(),
    val connectivityTestResult: SipConnectivityTestResult? = null,
    val isTestingConnectivity: Boolean = false,
    val networkChangeWarning: String? = null,
    val sipEngineName: String = "",
    val biometricStatus: BiometricAuthHelper.BiometricStatus = BiometricAuthHelper.BiometricStatus.NOT_AVAILABLE,
    val batteryStatus: BatteryOptimizationStatus = BatteryOptimizationStatus(
        isIgnoringOptimizations = false,
        androidApiLevel = 0,
        statusLabel = "Unknown",
        guidance = "",
    ),
    val crashLogs: List<RedactedCrashEntry> = emptyList(),
    val entitlement: LicenseEntitlement = LicenseEntitlement(),
    val purchaseHistory: List<PurchaseHistoryEntity> = emptyList(),
    val isVerifyingLicense: Boolean = false,
)

class SettingsViewModel(
    private val appContext: Context,
    private val repository: SoftphoneRepository,
    private val preferencesStore: SettingsPreferencesStore,
    private val credentialStore: SecureCredentialStore,
    private val simDiscoveryManager: SimDiscoveryManager,
    private val sipEngine: SipEngine,
    private val diagnosticsCollector: NetworkDiagnosticsCollector,
    private val encryptedBackupManager: EncryptedBackupManager,
    private val crashGuardManager: CrashGuardManager,
    private val billingManager: BillingManager,
) : ViewModel() {

    private val _diagnostics = MutableStateFlow(diagnosticsCollector.captureSnapshot(null))
    private val _connectivityTestResult = MutableStateFlow<SipConnectivityTestResult?>(null)
    private val _isTestingConnectivity = MutableStateFlow(false)
    private val _batteryStatus = MutableStateFlow(BatteryOptimizationHelper.inspect(appContext))
    private val _biometricStatus = MutableStateFlow(BiometricAuthHelper.checkAvailability(appContext))
    private val _isVerifyingLicense = MutableStateFlow(false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val coreSettingsFlow = combine(
        preferencesStore.preferencesFlow,
        repository.sipAccountFlow,
        repository.sipAccountsFlow,
        sipEngine.registrationState,
        simDiscoveryManager.state,
    ) { prefs, sipCfg, allSips, sipReg, simState ->
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()
        val permReq = simState is SimDiscoveryState.PermissionRequired
        val telSupported = (simState as? SimDiscoveryState.Ready)?.telephonySupported ?: true
        CoreSlice(prefs, sipCfg, allSips, sipReg, sims, permReq, telSupported)
    }

    private val telemetrySliceFlow = combine(
        sipEngine.rtpStats,
        sipEngine.sipLogs,
        sipEngine.activeCall,
        sipEngine.networkChangeWarning,
        _diagnostics,
    ) { rtp, logs, activeCall, netWarning, diag ->
        TelemetrySlice(rtp, logs, activeCall, netWarning, diag)
    }

    private val qualitySliceFlow = combine(
        repository.callQualityHistoryFlow,
        _connectivityTestResult,
        _isTestingConnectivity,
    ) { history, connTest, testing ->
        Triple(history, connTest, testing)
    }

    private val commercialAndSystemFlow = combine(
        billingManager.entitlementFlow,
        billingManager.purchaseHistoryFlow,
        _isVerifyingLicense,
        _batteryStatus,
        crashGuardManager.entries,
    ) { entitlement, purchases, verifying, battery, crashes ->
        CommercialSystemSlice(entitlement, purchases, verifying, battery, crashes)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        coreSettingsFlow,
        telemetrySliceFlow,
        qualitySliceFlow,
        commercialAndSystemFlow,
        _biometricStatus,
    ) { core, telemetry, (qualityHistory, connTest, testing), commercial, biometric ->
        val defaultRoute = when {
            core.sipReg is SipRegistrationState.Registered -> "SIP • ${core.sipCfg.effectiveProfileName}"
            core.sims.isNotEmpty() -> core.sims.first().let { "${it.slotLabel} (${it.carrierName})" }
            else -> "No Active Route"
        }
        val qualitySnapshot = CallQualityCalculator.buildLiveSnapshot(
            activeCall = telemetry.activeCall,
            rtpStats = telemetry.rtp,
            sipRegState = core.sipReg,
            diagnostics = telemetry.diag,
            networkChangeWarning = telemetry.netWarning,
            defaultRouteLabel = defaultRoute,
        )

        SettingsUiState(
            preferences = core.prefs,
            sipConfig = core.sipCfg,
            sipAccounts = core.allSips,
            sipRegState = core.sipReg,
            activeSims = core.sims,
            simPermissionRequired = core.permReq,
            telephonySupported = core.telSupported,
            rtpStats = telemetry.rtp,
            sipLogs = telemetry.logs,
            diagnostics = telemetry.diag,
            callQuality = qualitySnapshot,
            callQualityHistory = qualityHistory,
            connectivityTestResult = connTest,
            isTestingConnectivity = testing,
            networkChangeWarning = telemetry.netWarning,
            sipEngineName = sipEngine.engineName,
            biometricStatus = biometric,
            batteryStatus = commercial.battery,
            crashLogs = commercial.crashes,
            entitlement = commercial.entitlement,
            purchaseHistory = commercial.purchases,
            isVerifyingLicense = commercial.verifying,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(
            sipEngineName = sipEngine.engineName,
            biometricStatus = _biometricStatus.value,
            batteryStatus = _batteryStatus.value,
        ),
    )

    fun refreshDiagnostics() {
        simDiscoveryManager.refresh()
        _diagnostics.value = diagnosticsCollector.captureSnapshot(sipEngine.stunMappedAddress.value)
        _batteryStatus.value = BatteryOptimizationHelper.inspect(appContext)
        _biometricStatus.value = BiometricAuthHelper.checkAvailability(appContext)
        crashGuardManager.refreshFromDisk()
    }

    fun openBatteryOptimizationSettings() {
        val opened = BatteryOptimizationHelper.openBatteryOptimizationSettings(appContext)
        if (!opened) {
            viewModelScope.launch {
                _messages.emit("Unable to open Android Battery Optimization Settings on this device.")
            }
        }
    }

    fun clearCrashLogs() {
        crashGuardManager.clearLogs()
        viewModelScope.launch {
            _messages.emit("Local redacted crash & error logs cleared.")
        }
    }

    fun clearNetworkChangeWarning() {
        sipEngine.clearNetworkChangeWarning()
    }

    fun clearCallQualityHistory() {
        viewModelScope.launch {
            repository.clearCallQualityHistory()
            _messages.emit("Call quality history cleared.")
        }
    }

    fun runSipConnectivityTest(config: SipAccountConfig) {
        viewModelScope.launch {
            _isTestingConnectivity.value = true
            val result = SipConnectivityTester.runTest(config)
            _connectivityTestResult.value = result
            _isTestingConnectivity.value = false
            _diagnostics.value = diagnosticsCollector.captureSnapshot(
                result.stunMappedAddress ?: sipEngine.stunMappedAddress.value
            )
            _messages.emit(result.summary)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesStore.setThemeMode(mode) }
    }

    fun setAccentPalette(palette: AccentPalette) {
        viewModelScope.launch { preferencesStore.setAccentPalette(palette) }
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

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val status = BiometricAuthHelper.checkAvailability(appContext)
            _biometricStatus.value = status
            if (enabled && status != BiometricAuthHelper.BiometricStatus.AVAILABLE) {
                _messages.emit(status.label)
                preferencesStore.setBiometricLockEnabled(false)
            } else {
                preferencesStore.setBiometricLockEnabled(enabled)
                _messages.emit(
                    if (enabled) "Biometric unlock enabled (PIN remains available as fallback)."
                    else "Biometric unlock disabled."
                )
            }
        }
    }

    fun setSessionTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesStore.setSessionTimeoutSeconds(seconds)
            val label = when {
                seconds <= 0 -> "Lock on launch only"
                seconds < 60 -> "${seconds}s"
                else -> "${seconds / 60} min"
            }
            _messages.emit("Session auto-lock timeout set to $label (active calls are never interrupted).")
        }
    }

    fun setMaskSensitiveInfo(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setMaskSensitiveInfo(enabled)
            _messages.emit(
                if (enabled) "Sensitive info masking enabled for SIP URIs, numbers, and IP diagnostics."
                else "Sensitive info masking disabled."
            )
        }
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

    fun saveSipAccount(
        config: SipAccountConfig,
        newPassword: String?,
        registerNow: Boolean,
        makeActive: Boolean = true,
    ) {
        viewModelScope.launch {
            val saved = repository.saveSipAccount(config, newPassword, makeActive = makeActive)
            val (savedCfg, storedPwd) = repository.getSipAccountWithPassword(saved.id)
            if (registerNow && savedCfg.enabled && savedCfg.isConfigured) {
                if (storedPwd.isNullOrEmpty()) {
                    _messages.emit("SIP profile saved. Enter your SIP password to register.")
                } else {
                    sipEngine.register(savedCfg, storedPwd)
                    _messages.emit("Encrypted profile saved. Registering '${savedCfg.effectiveProfileName}'...")
                }
            } else {
                if (savedCfg.isActive && !savedCfg.enabled) {
                    sipEngine.unregister()
                }
                _messages.emit("SIP profile '${savedCfg.effectiveProfileName}' saved securely.")
            }
        }
    }

    fun switchActiveSipAccount(accountId: Int) {
        viewModelScope.launch {
            sipEngine.unregister()
            val pair = repository.setActiveSipAccount(accountId)
            if (pair == null) {
                _messages.emit("SIP profile not found.")
                return@launch
            }
            val (cfg, pwd) = pair
            if (cfg.isConfigured && !pwd.isNullOrEmpty() && cfg.enabled) {
                sipEngine.register(cfg, pwd)
                _messages.emit("Switched active SIP account to '${cfg.effectiveProfileName}' — registering...")
            } else {
                _messages.emit("Switched active SIP account to '${cfg.effectiveProfileName}'.")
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

    fun deleteSipAccount(accountId: Int? = null) {
        viewModelScope.launch {
            val targetId = accountId ?: uiState.value.sipConfig.id.takeIf { it > 0 }
            val wasActive = targetId == null || uiState.value.sipConfig.id == targetId
            if (wasActive) {
                sipEngine.unregister()
            }
            repository.deleteSipAccount(targetId)
            _messages.emit("SIP profile and encrypted credentials removed.")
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
            preferencesStore.setBiometricLockEnabled(false)
            _messages.emit("App Lock disabled.")
        }
    }

    suspend fun verifyPin(pin: String): Boolean = credentialStore.verifyAppLockPin(pin)

    suspend fun createEncryptedBackupPayload(
        passphrase: String,
        includeSipPasswords: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            encryptedBackupManager.createEncryptedBackup(passphrase, includeSipPasswords)
        }.onFailure { err ->
            crashGuardManager.recordHandledError("EncryptedBackup", "Backup creation failed", err)
        }
    }

    suspend fun restoreEncryptedBackupPayload(
        encryptedContent: String,
        passphrase: String,
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            encryptedBackupManager.restoreEncryptedBackup(encryptedContent, passphrase)
        }.onFailure { err ->
            crashGuardManager.recordHandledError("EncryptedBackup", "Backup restore failed", err)
        }
    }

    suspend fun buildCallHistoryCsv(): String = withContext(Dispatchers.IO) {
        val records = repository.getAllCallRecordsSnapshot()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        buildString {
            appendLine("timestamp,display_name,number,direction,status,route_type,route_label,duration_seconds,sip_code,notes")
            records.forEach { rec ->
                fun csvEscape(raw: String?): String {
                    val v = (raw ?: "").replace("\"", "\"\"")
                    return "\"$v\""
                }
                append(csvEscape(fmt.format(Date(rec.timestampMillis)))).append(',')
                append(csvEscape(rec.displayName)).append(',')
                append(csvEscape(rec.number)).append(',')
                append(csvEscape(rec.direction)).append(',')
                append(csvEscape(rec.status)).append(',')
                append(csvEscape(rec.routeType)).append(',')
                append(csvEscape(rec.routeLabel)).append(',')
                append(rec.durationSeconds).append(',')
                append(rec.sipResponseCode?.toString() ?: "").append(',')
                appendLine(csvEscape(rec.note))
            }
        }
    }

    fun emitMessage(text: String) {
        viewModelScope.launch { _messages.emit(text) }
    }

    fun secureWipeAllData() {
        viewModelScope.launch {
            sipEngine.unregister()
            SipForegroundService.stop(appContext)
            repository.secureWipeAllLocalData()
            crashGuardManager.clearLogs()
            _messages.emit("All local contacts, call history, commercial settings, preferences, and Keystore keys securely erased.")
        }
    }

    // --- Commercial Monetization & Licensing ---

    fun activateLicense(licenseKey: String, verificationEndpoint: String, accountEmail: String) {
        viewModelScope.launch {
            _isVerifyingLicense.value = true
            val result = withContext(Dispatchers.IO) {
                billingManager.activateLicense(
                    licenseKey = licenseKey,
                    verificationEndpoint = verificationEndpoint,
                    accountEmail = accountEmail.ifBlank { null },
                )
            }
            _isVerifyingLicense.value = false
            when (result) {
                is PaymentVerificationResult.Verified -> _messages.emit(result.message)
                is PaymentVerificationResult.BackendNotConfigured -> _messages.emit(result.reason)
                is PaymentVerificationResult.Failed -> _messages.emit("${result.code}: ${result.reason}")
            }
        }
    }

    fun attemptPurchasePlan(planType: PlanType, channel: DistributionChannel) {
        viewModelScope.launch {
            _isVerifyingLicense.value = true
            val result = withContext(Dispatchers.IO) {
                billingManager.attemptPurchasePlan(planType, channel)
            }
            _isVerifyingLicense.value = false
            val text = when (result) {
                is PaymentVerificationResult.Verified -> result.message
                is PaymentVerificationResult.BackendNotConfigured -> result.reason
                is PaymentVerificationResult.Failed -> "${result.code}: ${result.reason}"
            }
            _messages.emit(text)
        }
    }

    fun restorePurchases(channel: DistributionChannel) {
        viewModelScope.launch {
            _isVerifyingLicense.value = true
            val result = withContext(Dispatchers.IO) {
                billingManager.restorePurchases(channel)
            }
            _isVerifyingLicense.value = false
            val text = when (result) {
                is PaymentVerificationResult.Verified -> result.message
                is PaymentVerificationResult.BackendNotConfigured -> result.reason
                is PaymentVerificationResult.Failed -> "${result.code}: ${result.reason}"
            }
            _messages.emit(text)
        }
    }

    fun updateBusinessProfile(profile: BusinessCustomerProfile) {
        viewModelScope.launch {
            billingManager.updateBusinessProfile(profile)
            if (profile.defaultMaskSensitiveInfo) {
                preferencesStore.setMaskSensitiveInfo(true)
            }
            _messages.emit("Business customer profile & admin policies saved.")
        }
    }

    fun updateCompanyBranding(branding: CompanyBrandingConfig) {
        viewModelScope.launch {
            billingManager.updateCompanyBranding(branding)
            _messages.emit("Company branding configuration saved.")
        }
    }

    fun updateVerificationEndpoint(endpoint: String, channel: DistributionChannel) {
        viewModelScope.launch {
            billingManager.updateVerificationEndpoint(endpoint, channel)
            _messages.emit("Verification channel settings updated.")
        }
    }

    fun clearBillingError() {
        viewModelScope.launch { billingManager.clearLastError() }
    }

    fun resetToFreeEdition() {
        viewModelScope.launch {
            billingManager.resetToFreeEdition()
            _messages.emit("Switched to Free Edition (all essential SIM & SIP calling stays unlocked).")
        }
    }

    private data class CoreSlice(
        val prefs: SoftphonePreferences,
        val sipCfg: SipAccountConfig,
        val allSips: List<SipAccountConfig>,
        val sipReg: SipRegistrationState,
        val sims: List<SimSubscriptionInfo>,
        val permReq: Boolean,
        val telSupported: Boolean,
    )

    private data class TelemetrySlice(
        val rtp: RtpStatsSnapshot,
        val logs: List<SipLogEntry>,
        val activeCall: com.example.core.model.ActiveCallState,
        val netWarning: String?,
        val diag: NetworkDiagnosticsSnapshot,
    )

    private data class CommercialSystemSlice(
        val entitlement: LicenseEntitlement,
        val purchases: List<PurchaseHistoryEntity>,
        val verifying: Boolean,
        val battery: BatteryOptimizationStatus,
        val crashes: List<RedactedCrashEntry>,
    )
}
