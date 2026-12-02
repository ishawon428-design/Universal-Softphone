package com.example.core.model

enum class ThemeMode(val label: String) {
    AMOLED("AMOLED Black"),
    DARK("Graphite Dark"),
    LIGHT("Porcelain Light"),
    SYSTEM("Follow System"),
}

enum class AccentPalette(val label: String, val darkPrimaryHex: Long, val lightPrimaryHex: Long) {
    SIGNAL_TEAL("Signal Teal", 0xFF00D4AA, 0xFF00897B),
    COBALT_BLUE("Cobalt Blue", 0xFF3B82F6, 0xFF1D4ED8),
    EMERALD_GREEN("Emerald", 0xFF10B981, 0xFF047857),
    AMBER_GOLD("Amber Gold", 0xFFF59E0B, 0xFFB45309),
    CRIMSON_CORAL("Coral Red", 0xFFF43F5E, 0xFFBE123C),
    INDIGO_VIOLET("Royal Violet", 0xFF8B5CF6, 0xFF6D28D9),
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

data class AudioOutputDeviceInfo(
    val route: AudioRoute,
    val displayName: String,
    val detail: String,
)

enum class CallQualityTier(val label: String) {
    EXCELLENT("Excellent"),
    GOOD("Good"),
    FAIR("Fair"),
    POOR("Poor"),
    UNAVAILABLE("Unavailable"),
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
    val profileLabel: String = "",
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
    val isActive: Boolean = true,
    val hasStoredPassword: Boolean = false,
) {
    val effectiveProfileName: String
        get() = profileLabel.ifBlank {
            displayName.ifBlank {
                if (username.isNotBlank() && domain.isNotBlank()) "$username@$domain" else "SIP Profile #$id"
            }
        }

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
        val measuredRttMs: Long? = null,
        val accountId: Int = 1,
    ) : SipRegistrationState {
        val expiresAtMillis: Long
            get() = registeredAtMillis + (expiresSeconds * 1000L)
    }

    data class Failed(
        val responseCode: Int?,
        val reason: String,
        val timestampMillis: Long = System.currentTimeMillis(),
        val explanation: String? = null,
        val recoveryHint: String? = null,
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
        val accountId: Int = 1,
        val profileName: String = "",
    ) : CallRoute {
        override val label: String = if (profileName.isNotBlank()) {
            "SIP • $profileName"
        } else {
            "SIP • ${sipUri.ifBlank { domain }}"
        }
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

enum class TransferState {
    IDLE,
    IN_PROGRESS,
    ACCEPTED,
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
    val availableAudioDevices: List<AudioOutputDeviceInfo> = emptyList(),
    val codecName: String? = null,
    val sipResponseCode: Int? = null,
    val statusDetail: String? = null,
    val dtmfSent: String = "",
    val transferState: TransferState = TransferState.IDLE,
    val transferStatusDetail: String? = null,
    val signalingRttMs: Long? = null,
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
    val audioQualityMode: String = "NORMAL",
    val plcConcealedFrames: Long = 0,
    val jitterBufferTargetMs: Int? = null,
    val dspProcessingMicros: Long? = null,
    val activeDspSummary: String? = null,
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
    val signalStrengthDbm: Int? = null,
    val signalLevelBars: Int? = null, // 0..4 when available
    val signalSummary: String = "Unavailable",
    val audioModeLabel: String = "Normal",
    val activeAudioDevice: String = "Default",
    val microphonePermissionGranted: Boolean = false,
    val phoneStatePermissionGranted: Boolean = false,
    val callPhonePermissionGranted: Boolean = false,
    val notificationsPermissionGranted: Boolean = false,
    val bluetoothPermissionGranted: Boolean = false,
    val contactsPermissionGranted: Boolean = false,
)

data class SipConnectivityTestResult(
    val testedAtMillis: Long = System.currentTimeMillis(),
    val host: String,
    val port: Int,
    val transport: SipTransport,
    val dnsResolvedIp: String?,
    val transportReachable: Boolean,
    val tlsCertificateValid: Boolean?,
    val sipOptionsStatusCode: Int?,
    val roundTripLatencyMs: Long?,
    val stunMappedAddress: String?,
    val natStatusLabel: String,
    val summary: String,
)

data class CallQualitySnapshot(
    val tier: CallQualityTier = CallQualityTier.UNAVAILABLE,
    val connectionStatus: String = "Idle",
    val networkType: String = "Unavailable",
    val activeRouteLabel: String = "None",
    val sipRegistrationStatus: String = "Not Configured",
    val activeCodec: String? = null,
    val rttMs: Long? = null,
    val jitterMs: Double? = null,
    val packetLossPercent: Double? = null,
    val signalSummary: String = "Unavailable",
    val networkChangeWarning: String? = null,
    val explanation: String = "Waiting for measurable call metrics",
)

data class PostCallQualitySummary(
    val callId: String,
    val remoteDisplay: String,
    val routeLabel: String,
    val durationSeconds: Long,
    val codec: String?,
    val rttMs: Long?,
    val jitterMs: Double?,
    val packetLossPercent: Double?,
    val networkType: String,
    val signalSummary: String,
    val tier: CallQualityTier,
    val hadNetworkChangeWarning: Boolean,
    val sipResponseCode: Int?,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class SoftphonePreferences(
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val accentPalette: AccentPalette = AccentPalette.SIGNAL_TEAL,
    val routingMode: RoutingMode = RoutingMode.ASK_EVERY_TIME,
    val defaultSimSubscriptionId: Int? = null,
    val backgroundSipEnabled: Boolean = false,
    val vibrationEnabled: Boolean = true,
    val ringtoneUri: String? = null,
    val preferBluetoothAudio: Boolean = true,
    val dialPadHapticsEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val hasAppLockPin: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val sessionTimeoutSeconds: Int = 300,
    val maskSensitiveInfo: Boolean = false,
    val callRecordingDisclosureAccepted: Boolean = false,
)
