package com.example.app

import android.app.Application
import com.example.core.data.CallRecordEntity
import com.example.core.data.SoftphoneDatabase
import com.example.core.data.SoftphoneRepository
import com.example.core.model.CallDirection
import com.example.core.model.CallStatus
import com.example.core.model.RouteType
import com.example.core.preferences.SettingsPreferencesStore
import com.example.core.security.SecureCredentialStore
import com.example.notifications.CallNotificationManager
import com.example.routing.SmartCallRouter
import com.example.settings.NetworkDiagnosticsCollector
import com.example.sip.NativeSipEngine
import com.example.sip.RtpAudioEngine
import com.example.sip.SipEngine
import com.example.sip.SoftphoneConnectionService
import com.example.telephony.AudioRouteController
import com.example.telephony.CellularCallManager
import com.example.telephony.SimDiscoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val database: SoftphoneDatabase = SoftphoneDatabase.build(application)
    val credentialStore: SecureCredentialStore = SecureCredentialStore(application)
    val preferencesStore: SettingsPreferencesStore = SettingsPreferencesStore(application)
    val repository: SoftphoneRepository = SoftphoneRepository(database, credentialStore, preferencesStore)

    val simDiscoveryManager: SimDiscoveryManager = SimDiscoveryManager(application)
    val cellularCallManager: CellularCallManager = CellularCallManager(application)
    val audioRouteController: AudioRouteController = AudioRouteController(application)
    val rtpAudioEngine: RtpAudioEngine = RtpAudioEngine(application)
    val sipEngine: SipEngine = NativeSipEngine(application, audioRouteController, rtpAudioEngine)
    val smartCallRouter: SmartCallRouter = SmartCallRouter()
    val callNotificationManager: CallNotificationManager = CallNotificationManager(application)
    val diagnosticsCollector: NetworkDiagnosticsCollector = NetworkDiagnosticsCollector(
        context = application,
        audioRouteController = audioRouteController,
    )
}

class UniversalSoftphoneApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.callNotificationManager.ensureChannels()
        SoftphoneConnectionService.registerSelfManagedPhoneAccount(this)
        container.simDiscoveryManager.startObserving()

        // Persist completed SIP calls into Room automatically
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
                container.repository.recordCall(
                    CallRecordEntity(
                        number = event.remoteNumber,
                        displayName = matchedContact?.name ?: event.remoteName,
                        timestampMillis = System.currentTimeMillis(),
                        durationSeconds = event.durationSeconds,
                        direction = direction.name,
                        status = status.name,
                        routeType = RouteType.SIP.name,
                        routeLabel = event.routeLabel.ifBlank { "SIP" },
                        sipResponseCode = event.sipResponseCode,
                    )
                )
            }
        }
    }

    override fun onTerminate() {
        container.simDiscoveryManager.stopObserving()
        container.sipEngine.release()
        super.onTerminate()
    }
}
