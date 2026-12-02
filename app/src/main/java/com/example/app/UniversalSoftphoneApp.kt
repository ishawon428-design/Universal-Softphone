package com.example.app

import android.app.Application
import com.example.audio.AudioQualityManager
import com.example.billing.BillingManager
import com.example.firebase.FirebasePremiumRepository
import com.example.core.data.CallQualityRecordEntity
import com.example.core.data.CallRecordEntity
import com.example.core.data.SoftphoneDatabase
import com.example.core.data.SoftphoneRepository
import com.example.core.model.CallDirection
import com.example.core.model.CallStatus
import com.example.core.model.PostCallQualitySummary
import com.example.core.model.RouteType
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.quality.CallQualityCalculator
import com.example.core.security.CrashGuardManager
import com.example.core.security.EncryptedBackupManager
import com.example.core.security.SecureCredentialStore
import com.example.notifications.CallNotificationManager
import com.example.notifications.CallReminderScheduler
import com.example.routing.SmartCallRouter
import com.example.settings.NetworkDiagnosticsCollector
import com.example.sip.NativeSipEngine
import com.example.sip.RtpAudioEngine
import com.example.sip.SipEngine
import com.example.sip.SoftphoneConnectionService
import com.example.telephony.AudioRouteController
import com.example.telephony.CellularCallManager
import com.example.telephony.SimDiscoveryManager
import com.example.widget.SoftphoneQuickWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val crashGuardManager: CrashGuardManager = CrashGuardManager(application)
    val database: SoftphoneDatabase = SoftphoneDatabase.build(application)
    val credentialStore: SecureCredentialStore = SecureCredentialStore(application)
    val preferencesStore: SettingsPreferencesStore = SettingsPreferencesStore(application)
    val repository: SoftphoneRepository = SoftphoneRepository(database, credentialStore, preferencesStore)
    val encryptedBackupManager: EncryptedBackupManager = EncryptedBackupManager(repository, preferencesStore)
    val billingManager: BillingManager = BillingManager(
        commercialDao = database.commercialAccountDao(),
        purchaseHistoryDao = database.purchaseHistoryDao(),
    )
    val firebasePremiumRepository: FirebasePremiumRepository = FirebasePremiumRepository(application)

    val simDiscoveryManager: SimDiscoveryManager = SimDiscoveryManager(application)
    val cellularCallManager: CellularCallManager = CellularCallManager(application)
    val audioRouteController: AudioRouteController = AudioRouteController(application)
    val audioQualityManager: AudioQualityManager = AudioQualityManager(
        entitlementFlow = billingManager.entitlementFlow,
    )
    val rtpAudioEngine: RtpAudioEngine = RtpAudioEngine(application, audioQualityManager)
    val sipEngine: SipEngine = NativeSipEngine(
        context = application,
        audioRouteController = audioRouteController,
        rtpAudioEngine = rtpAudioEngine,
        audioQualityManager = audioQualityManager,
    )
    val smartCallRouter: SmartCallRouter = SmartCallRouter()
    val callNotificationManager: CallNotificationManager = CallNotificationManager(application)
    val callReminderScheduler: CallReminderScheduler = CallReminderScheduler(application)
    val diagnosticsCollector: NetworkDiagnosticsCollector = NetworkDiagnosticsCollector(
        context = application,
        audioRouteController = audioRouteController,
    )

    private val _lastPostCallSummary = MutableStateFlow<PostCallQualitySummary?>(null)
    val lastPostCallSummary: StateFlow<PostCallQualitySummary?> = _lastPostCallSummary.asStateFlow()

    fun publishPostCallSummary(summary: PostCallQualitySummary) {
        _lastPostCallSummary.value = summary
    }

    fun dismissPostCallSummary() {
        _lastPostCallSummary.value = null
    }
}

class UniversalSoftphoneApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Install local redacted crash guard immediately (<1ms) before any async work
        container.crashGuardManager.install()
        container.simDiscoveryManager.startObserving()

        // Defer non-critical platform registrations onto IO for faster cold startup
        appScope.launch {
            runCatching { container.callNotificationManager.ensureChannels() }
                .onFailure { container.crashGuardManager.recordHandledError("Startup", "Notification channel init failed", it) }
            runCatching { SoftphoneConnectionService.registerSelfManagedPhoneAccount(this@UniversalSoftphoneApp) }
                .onFailure { container.crashGuardManager.recordHandledError("Startup", "PhoneAccount registration failed", it) }
            SoftphoneQuickWidgetProvider.requestUpdate(this@UniversalSoftphoneApp)
        }

        // Refresh optional home screen widget when SIP or SIM readiness changes
        appScope.launch {
            container.sipEngine.registrationState.collect {
                SoftphoneQuickWidgetProvider.requestUpdate(this@UniversalSoftphoneApp)
            }
        }
        appScope.launch {
            container.simDiscoveryManager.state.collect {
                SoftphoneQuickWidgetProvider.requestUpdate(this@UniversalSoftphoneApp)
            }
        }

        // Persist completed SIP calls AND real post-call quality metrics into Room automatically
        appScope.launch {
            container.sipEngine.completedCalls.collect { event ->
                val matchedContact = container.repository.findContactForAddress(event.remoteNumber)
                val status = when {
                    event.wasAnswered -> CallStatus.COMPLETED
                    event.wasDeclined -> CallStatus.DECLINED
                    event.direction == CallDirection.INCOMING -> CallStatus.MISSED
                    event.sipResponseCode != null && event.sipResponseCode >= 400 && event.sipResponseCode != 487 -> CallStatus.FAILED
                    else -> CallStatus.CANCELLED
                }
                val direction = if (event.direction == CallDirection.INCOMING && !event.wasAnswered && !event.wasDeclined) {
                    CallDirection.MISSED
                } else {
                    event.direction
                }
                val displayName = matchedContact?.name ?: event.remoteName
                container.repository.recordCall(
                    CallRecordEntity(
                        number = event.remoteNumber,
                        displayName = displayName,
                        timestampMillis = System.currentTimeMillis(),
                        durationSeconds = event.durationSeconds,
                        direction = direction.name,
                        status = status.name,
                        routeType = RouteType.SIP.name,
                        routeLabel = event.routeLabel.ifBlank { "SIP" },
                        sipResponseCode = event.sipResponseCode,
                    )
                )

                val diagSnapshot = container.diagnosticsCollector.captureSnapshot(container.sipEngine.stunMappedAddress.value)
                val summary = CallQualityCalculator.buildPostCallSummary(
                    callId = event.callId,
                    remoteDisplay = displayName?.ifBlank { event.remoteNumber } ?: event.remoteNumber,
                    routeLabel = event.routeLabel.ifBlank { "SIP" },
                    durationSeconds = event.durationSeconds,
                    codec = event.codec,
                    rttMs = event.rttMs,
                    jitterMs = event.jitterMs,
                    packetLossPercent = event.packetLossPercent,
                    diagnostics = diagSnapshot,
                    hadNetworkChangeWarning = event.hadNetworkChangeWarning,
                    sipResponseCode = event.sipResponseCode,
                )
                container.repository.recordCallQuality(
                    CallQualityRecordEntity(
                        callId = summary.callId,
                        remoteDisplay = summary.remoteDisplay,
                        routeLabel = summary.routeLabel,
                        timestampMillis = summary.timestampMillis,
                        durationSeconds = summary.durationSeconds,
                        qualityTier = summary.tier.name,
                        codec = summary.codec,
                        rttMs = summary.rttMs,
                        jitterMs = summary.jitterMs,
                        packetLossPercent = summary.packetLossPercent,
                        networkType = summary.networkType,
                        signalSummary = summary.signalSummary,
                        hadNetworkChangeWarning = summary.hadNetworkChangeWarning,
                        sipResponseCode = summary.sipResponseCode,
                    )
                )
                if (event.wasAnswered || event.durationSeconds > 0L) {
                    container.publishPostCallSummary(summary)
                }
            }
        }
    }

    override fun onTerminate() {
        container.simDiscoveryManager.stopObserving()
        container.sipEngine.release()
        super.onTerminate()
    }
}
