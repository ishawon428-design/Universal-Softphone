package com.example.core.model

enum class ThemeMode(val label: String) {
    AMOLED("AMOLED Black"),
    DARK("Graphite Dark"),
    LIGHT("Porcelain Light"),
    SYSTEM("Follow System"),
}

enum class SipTransport(val label: String, val defaultPort: Int, val protocolToken: String) {
    UDP("UDP", 5060, "UDP"),
    TCP("TCP", 5060, "TCP"),
    TLS("TLS (Encrypted)", 5061, "TLS"),
    WSS("WSS (WebSocket TLS)", 443, "WSS"),
}

enum class RoutingMode(val label: String, val description: String) {
    ASK_EVERY_TIME("Ask Every Time", "Prompt with available SIM and SIP routes before dialing"),
    SIM_PREFERRED("SIM Preferred", "Use active SIM/eSIM first; SIP for SIP URIs only"),
    SIP_PREFERRED("SIP Preferred", "Route via SIP when registered; confirm before SIM fallback"),
    DEFAULT_SIM("Pinned Default SIM", "Always use selected default SIM subscription"),
    DEFAULT_SIP("SIP Only / Default", "Always dial over SIP; never silently switch to SIM"),
}

enum class RouteType {
    SIM,
    SIP,
}

enum class CallDirection {
    INCOMING,
    OUTGOING,
    MISSED,
}

enum class CallStatus {
    COMPLETED,
    MISSED,
    DECLINED,
    FAILED,
    CANCELLED,
    INITIATED_HANDED_OFF,
}

enum class AudioRoute(val label: String) {
    EARPIECE("Earpiece"),
    SPEAKER("Speaker"),
    BLUETOOTH("Bluetooth"),
    WIRED_HEADSET("Headset"),
}

data class SimSubscriptionInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val phoneNumber: String?,
    val isEmbedded: Boolean,
    val networkTypeLabel: String,
    val mccMnc: String?,
    val isAvailable: Boolean,
    val simStateLabel: String,
    val phoneAccountHandleId: String?,
) {
    val slotLabel: String
        get() = if (isEmbedded) "eSIM • Slot ${slotIndex + 1}" else "SIM ${slotIndex + 1}"

    val shortBadge: String
        get() = if (isEmbedded) "eSIM ${slotIndex + 1}" else "SIM ${slotIndex + 1}"
}

data class SipAccountConfig(
    val id: Int = 1,
    val displayName: String = "",
    val username: String = "",
    val authUsername: String = "",
    val domain: String = "",
    val port: Int = 5061,
    val transport: SipTransport = SipTransport.TLS,
    val stunServer: String = "stun.l.google.com:19302",
    val turnServer: String = "",
    val iceEnabled: Boolean = false,
    val srtpEnabled: Boolean = false,
    val expiresSeconds: Int = 300,
    val autoRegister: Boolean = true,
    val enabled: Boolean = false,
    val hasStoredPassword: Boolean = false,
) {
    val effectiveAuthUsername: String
        get() = authUsername.ifBlank { username }

    val sipUri: String
        get() = if (username.isNotBlank() && domain.isNotBlank()) "sip:$username@$domain" else ""

    val isConfigured: Boolean
        get() = username.isNotBlank() && domain.isNotBlank() && port in 1..65535
}

sealed interface SipRegistrationState {
    data object Unconfigured : SipRegistrationState
    data object Unregistered : SipRegistrationState
    data class Registering(val server: String, val transport: SipTransport) : SipRegistrationState
    data class Registered(
        val uri: String,
        val transport: SipTransport,
        val expiresSeconds: Int,
        val registeredAtMillis: Long,
        val lastResponseCode: Int = 200,
        val publicAddress: String? = null,
    ) : SipRegistrationState
    data class Failed(
        val responseCode: Int?,
        val reason: String,
        val timestampMillis: Long = System.currentTimeMillis(),
    ) : SipRegistrationState
}

sealed interface CallRoute {
    val label: String
    val shortLabel: String

    data class SimRoute(val sim: SimSubscriptionInfo) : CallRoute {
        override val label: String = "${sim.slotLabel} (${sim.carrierName.ifBlank { sim.displayName }})"
        override val shortLabel: String = sim.shortBadge
    }

    data class SipRoute(
        val sipUri: String,
        val domain: String,
        val transport: SipTransport,
        val isRegistered: Boolean,
    ) : CallRoute {
        override val label: String = "SIP • ${sipUri.ifBlank { domain }}"
        override val shortLabel: String = "SIP ${transport.protocolToken}"
    }
}

enum class ActiveCallPhase {
    IDLE,
    DIALING,
    RINGING_OUTGOING,
    RINGING_INCOMING,
    CONNECTING,
    CONNECTED,
    HOLD,
    ENDED,
    FAILED,
}

data class ActiveCallState(
    val callId: String = "",
    val routeType: RouteType = RouteType.SIP,
    val routeLabel: String = "",
    val remoteNumber: String = "",
    val remoteName: String? = null,
    val direction: CallDirection = CallDirection.OUTGOING,
    val phase: ActiveCallPhase = ActiveCallPhase.IDLE,
    val startedAtMillis: Long? = null,
    val connectedAtMillis: Long? = null,
    val isMuted: Boolean = false,
    val isOnHold: Boolean = false,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val availableAudioRoutes: List<AudioRoute> = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
    val codecName: String? = null,
    val sipResponseCode: Int? = null,
    val statusDetail: String? = null,
    val dtmfSent: String = "",
) {
    val isActive: Boolean
        get() = phase != ActiveCallPhase.IDLE && phase != ActiveCallPhase.ENDED && phase != ActiveCallPhase.FAILED
}

data class RtpStatsSnapshot(
    val isMediaActive: Boolean = false,
    val codec: String? = null,
    val sampleRateHz: Int? = null,
    val localRtpPort: Int? = null,
    val remoteEndpoint: String? = null,
    val packetsSent: Long = 0,
    val packetsReceived: Long = 0,
    val packetsLost: Long = 0,
    val jitterMs: Double? = null,
    val srtpActive: Boolean = false,
) {
    val packetLossPercent: Double?
        get() {
            val totalExpected = packetsReceived + packetsLost
            return if (totalExpected > 0) (packetsLost.toDouble() / totalExpected.toDouble()) * 100.0 else null
        }
}

data class SipLogEntry(
    val timestampMillis: Long,
    val direction: String,
    val summary: String,
    val responseCode: Int? = null,
)

data class NetworkDiagnosticsSnapshot(
    val isConnected: Boolean = false,
    val networkType: String = "Unavailable",
    val isMetered: Boolean = false,
    val isVpnActive: Boolean = false,
    val localIpAddress: String? = null,
    val stunMappedAddress: String? = null,
    val audioModeLabel: String = "Normal",
    val activeAudioDevice: String = "Default",
    val microphonePermissionGranted: Boolean = false,
    val phoneStatePermissionGranted: Boolean = false,
    val callPhonePermissionGranted: Boolean = false,
    val notificationsPermissionGranted: Boolean = false,
)

data class SoftphonePreferences(
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val routingMode: RoutingMode = RoutingMode.ASK_EVERY_TIME,
    val defaultSimSubscriptionId: Int? = null,
    val backgroundSipEnabled: Boolean = false,
    val vibrationEnabled: Boolean = true,
    val ringtoneUri: String? = null,
    val preferBluetoothAudio: Boolean = true,
    val dialPadHapticsEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val hasAppLockPin: Boolean = false,
    val callRecordingDisclosureAccepted: Boolean = false,
)
