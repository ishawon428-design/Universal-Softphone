package com.example.sip

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.audio.AudioQualityManager
import com.example.audio.SupportedSipCodec
import com.example.core.model.ActiveCallPhase
import com.example.core.model.ActiveCallState
import com.example.core.model.AudioRoute
import com.example.core.model.CallDirection
import com.example.core.model.RouteType
import com.example.core.model.RtpStatsSnapshot
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipLogEntry
import com.example.core.model.SipRegistrationState
import com.example.core.model.SipTransport
import com.example.core.security.LogRedactor
import com.example.telephony.AudioRouteController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

import com.example.core.model.AudioOutputDeviceInfo
import com.example.core.model.TransferState

data class CompletedSipCallEvent(
    val callId: String = "",
    val remoteNumber: String,
    val remoteName: String?,
    val direction: CallDirection,
    val durationSeconds: Long,
    val wasAnswered: Boolean,
    val wasDeclined: Boolean,
    val sipResponseCode: Int?,
    val routeLabel: String,
    val codec: String? = null,
    val rttMs: Long? = null,
    val jitterMs: Double? = null,
    val packetLossPercent: Double? = null,
    val hadNetworkChangeWarning: Boolean = false,
)

/**
 * Engine interface designed to allow plugging in a native NDK PJSIP (org.pjsip.pjsua2)
 * backend alongside the built-in pure-Kotlin RFC 3261 + RTP NativeSipEngine.
 */
interface SipEngine {
    val engineName: String
    val registrationState: StateFlow<SipRegistrationState>
    val activeCall: StateFlow<ActiveCallState>
    val rtpStats: StateFlow<RtpStatsSnapshot>
    val sipLogs: StateFlow<List<SipLogEntry>>
    val stunMappedAddress: StateFlow<String?>
    val networkChangeWarning: StateFlow<String?>
    val completedCalls: SharedFlow<CompletedSipCallEvent>

    fun register(config: SipAccountConfig, password: String)
    fun unregister()
    fun placeCall(destinationSipUri: String, displayName: String? = null)
    fun answerIncomingCall()
    fun rejectIncomingCall()
    fun endActiveCall()
    fun toggleMute()
    fun toggleHold()
    fun setAudioRoute(route: AudioRoute)
    fun sendDtmf(digit: Char)
    fun transferCall(targetNumberOrUri: String)
    fun clearNetworkChangeWarning()
    fun release()
}

private data class SipCallSession(
    val callId: String,
    val remoteUri: String,
    val remoteDisplayName: String?,
    val localTag: String,
    var remoteTag: String? = null,
    val direction: CallDirection,
    var cseq: Int = 1,
    var lastInviteBranch: String = "",
    var remoteContactUri: String? = null,
    var remoteSdp: SdpMediaEndpoint? = null,
    var localRtpPort: Int = 0,
    var incomingInviteMessage: SipMessage? = null,
    var connectedAtMillis: Long? = null,
    var authRetried: Boolean = false,
    var inviteSentNs: Long? = null,
    var measuredRttMs: Long? = null,
    var hadNetworkWarning: Boolean = false,
)

/**
 * Genuine RFC 3261 SIP Signaling + RFC 2617/7616 Digest Auth + RFC 5389 STUN + RFC 3550 RTP engine.
 *
 * Supports real UDP, TCP, TLS (with strict Android system X.509 certificate & hostname validation),
 * and WSS (RFC 7118 WebSocket SIP subprotocol via OkHttp).
 * Never fakes registration, never fakes calls, and never logs credentials.
 */
class NativeSipEngine(
    private val context: Context,
    private val audioRouteController: AudioRouteController,
    private val rtpAudioEngine: RtpAudioEngine,
    private val audioQualityManager: AudioQualityManager? = null,
) : SipEngine {

    override val engineName: String = "RFC 3261 Native Kotlin SIP + G.722/G.711 Dual Audio RTP Engine"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _registrationState = MutableStateFlow<SipRegistrationState>(SipRegistrationState.Unconfigured)
    override val registrationState: StateFlow<SipRegistrationState> = _registrationState.asStateFlow()

    private val _activeCall = MutableStateFlow(ActiveCallState())
    override val activeCall: StateFlow<ActiveCallState> = _activeCall.asStateFlow()

    override val rtpStats: StateFlow<RtpStatsSnapshot> = rtpAudioEngine.stats

    private val _sipLogs = MutableStateFlow<List<SipLogEntry>>(emptyList())
    override val sipLogs: StateFlow<List<SipLogEntry>> = _sipLogs.asStateFlow()

    private val _stunMappedAddress = MutableStateFlow<String?>(null)
    override val stunMappedAddress: StateFlow<String?> = _stunMappedAddress.asStateFlow()

    private val _networkChangeWarning = MutableStateFlow<String?>(null)
    override val networkChangeWarning: StateFlow<String?> = _networkChangeWarning.asStateFlow()

    private val _completedCalls = MutableSharedFlow<CompletedSipCallEvent>(extraBufferCapacity = 8)
    override val completedCalls: SharedFlow<CompletedSipCallEvent> = _completedCalls.asSharedFlow()

    private var currentConfig: SipAccountConfig? = null
    private var currentPassword: String = ""

    private var udpSocket: DatagramSocket? = null
    private var tcpSocket: Socket? = null
    private var tcpOut: OutputStream? = null
    private var webSocket: WebSocket? = null
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private var readerJob: Job? = null
    private var refreshJob: Job? = null
    private var retryJob: Job? = null
    private var registrationJob: Job? = null
    private var retryAttemptCount: Int = 0
    private var networkCallbackRegistered = false
    private var lastObservedNetworkKind: String? = null
    private val registrationDeduplicator = EventDeduplicator(windowMillis = 2_500L)
    private val networkSwitchDebouncer = NetworkSwitchDebouncer(debounceWindowMs = 1_500L)

    private var regCallId: String = ""
    private var regFromTag: String = ""
    private var regCseq: Int = 1
    private var regAuthRetried: Boolean = false
    private var lastRegisterSentNs: Long? = null
    private var localSignalingIp: String = "127.0.0.1"
    private var localSignalingPort: Int = 5060

    private var callSession: SipCallSession? = null

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = connectivityManager?.getNetworkCapabilities(network)
            val newKind = when {
                caps == null -> "Network"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Network"
            }
            val signature = "$newKind:${network.networkHandle}"
            if (!networkSwitchDebouncer.onNetworkEvent(signature)) {
                return
            }

            val prevKind = lastObservedNetworkKind
            lastObservedNetworkKind = newKind
            if (prevKind != null && prevKind != newKind) {
                val warn = "Network switched ($prevKind → $newKind). Re-registering SIP automatically."
                _networkChangeWarning.value = warn
                callSession?.hadNetworkWarning = true
                appendLog("NET", warn)
            }

            val cfg = currentConfig ?: return
            if (cfg.enabled && cfg.autoRegister && cfg.isConfigured && currentPassword.isNotEmpty()) {
                appendLog("NET", "Network available ($newKind) — recovering SIP registration")
                registrationDeduplicator.clear()
                register(cfg, currentPassword)
            }
        }

        override fun onLost(network: Network) {
            val warn = "Network connection lost — waiting to recover SIP session."
            _networkChangeWarning.value = warn
            callSession?.hadNetworkWarning = true
            if (_registrationState.value is SipRegistrationState.Registered) {
                appendLog("NET", warn)
                val info = SipErrorExplainer.explain(null, "Network connection lost")
                _registrationState.value = SipRegistrationState.Failed(
                    responseCode = null,
                    reason = "Network connection lost",
                    explanation = info.explanation,
                    recoveryHint = info.recoveryHint,
                )
            }
        }
    }

    init {
        audioRouteController.setOnAudioFocusLostListener {
            val current = _activeCall.value
            if (current.phase == ActiveCallPhase.CONNECTED && !current.isOnHold) {
                appendLog("AUDIO", "Audio focus lost (e.g. cellular call) — placing SIP call on hold")
                toggleHold()
            }
        }
        scope.launch {
            audioRouteController.currentRoute.collect { route ->
                if (_activeCall.value.isActive) {
                    _activeCall.value = _activeCall.value.copy(audioRoute = route)
                }
            }
        }
        scope.launch {
            audioRouteController.availableRoutes.collect { routes ->
                if (_activeCall.value.isActive) {
                    _activeCall.value = _activeCall.value.copy(availableAudioRoutes = routes)
                }
            }
        }
        scope.launch {
            audioRouteController.availableDevices.collect { devices ->
                if (_activeCall.value.isActive) {
                    _activeCall.value = _activeCall.value.copy(availableAudioDevices = devices)
                }
            }
        }
    }

    override fun register(config: SipAccountConfig, password: String) {
        if (!config.isConfigured) {
            _registrationState.value = SipRegistrationState.Unconfigured
            return
        }
        // Prevent duplicate concurrent SIP registrations for the exact same profile & transport
        val regSignature = "${config.id}|${config.sipUri}|${config.domain}:${config.port}|${config.transport.name}"
        val currentState = _registrationState.value
        val alreadyActiveSameProfile = currentState is SipRegistrationState.Registering ||
            (currentState is SipRegistrationState.Registered && currentState.accountId == config.id)
        if (alreadyActiveSameProfile && !registrationDeduplicator.shouldProcess(regSignature)) {
            appendLog("SIP", "Skipped duplicate REGISTER request for ${config.sipUri}")
            return
        }

        currentConfig = config
        currentPassword = password
        retryJob?.cancel()
        retryJob = null
        registrationJob?.cancel()
        registerNetworkObserver()

        registrationJob = scope.launch {
            closeTransport()
            _registrationState.value = SipRegistrationState.Registering(
                server = "${config.domain}:${config.port}",
                transport = config.transport,
            )

            localSignalingIp = findLocalIpv4Address() ?: "127.0.0.1"
            regCallId = SipProtocol.newCallId(config.domain)
            regFromTag = SipProtocol.newTag()
            regCseq = 1
            regAuthRetried = false

            val transportReady = openTransport(config)
            if (!transportReady) {
                scheduleAutoRecovery(config)
                return@launch
            }

            if (config.stunServer.isNotBlank() && config.transport == SipTransport.UDP) {
                val mapped = StunClient.discoverMappedAddress(config.stunServer, socket = null)
                if (mapped != null) {
                    _stunMappedAddress.value = "${mapped.publicIp}:${mapped.publicPort}"
                    appendLog("STUN", "Mapped reflexive address ${mapped.publicIp}:${mapped.publicPort}")
                }
            }

            lastRegisterSentNs = System.nanoTime()
            sendRegisterRequest(config, authHeader = null, expires = config.expiresSeconds)
        }
    }

    override fun unregister() {
        val cfg = currentConfig
        retryJob?.cancel()
        retryJob = null
        retryAttemptCount = 0
        scope.launch {
            refreshJob?.cancel()
            refreshJob = null
            if (cfg != null && _registrationState.value is SipRegistrationState.Registered) {
                regCseq++
                sendRegisterRequest(cfg, authHeader = null, expires = 0)
                delay(250)
            }
            closeTransport()
            _registrationState.value = if (cfg?.isConfigured == true) {
                SipRegistrationState.Unregistered
            } else {
                SipRegistrationState.Unconfigured
            }
            appendLog("SIP", "Unregistered from SIP server")
        }
    }

    override fun placeCall(destinationSipUri: String, displayName: String?) {
        val cfg = currentConfig
        if (cfg == null || _registrationState.value !is SipRegistrationState.Registered) {
            _activeCall.value = ActiveCallState(
                routeType = RouteType.SIP,
                remoteNumber = destinationSipUri,
                remoteName = displayName,
                phase = ActiveCallPhase.FAILED,
                statusDetail = "SIP account is not registered.",
            )
            return
        }

        scope.launch {
            val normalizedTarget = if (destinationSipUri.startsWith("sip:", true) ||
                destinationSipUri.startsWith("sips:", true)
            ) {
                destinationSipUri
            } else {
                "sip:$destinationSipUri@${cfg.domain}"
            }

            val localRtpPort = rtpAudioEngine.openLocalRtpSocket()
            val callId = SipProtocol.newCallId(cfg.domain)
            val localTag = SipProtocol.newTag()
            val session = SipCallSession(
                callId = callId,
                remoteUri = normalizedTarget,
                remoteDisplayName = displayName,
                localTag = localTag,
                direction = CallDirection.OUTGOING,
                cseq = 1,
                localRtpPort = localRtpPort,
                inviteSentNs = System.nanoTime(),
            )
            callSession = session

            audioRouteController.acquireVoiceCallAudioFocus()

            _activeCall.value = ActiveCallState(
                callId = callId,
                routeType = RouteType.SIP,
                routeLabel = "SIP ${cfg.transport.protocolToken} • ${cfg.effectiveProfileName}",
                remoteNumber = normalizedTarget,
                remoteName = displayName,
                direction = CallDirection.OUTGOING,
                phase = ActiveCallPhase.DIALING,
                startedAtMillis = System.currentTimeMillis(),
                audioRoute = audioRouteController.currentRoute.value,
                availableAudioRoutes = audioRouteController.availableRoutes.value,
                availableAudioDevices = audioRouteController.availableDevices.value,
                statusDetail = "Sending SIP INVITE...",
            )

            sendInviteRequest(cfg, session, authHeader = null, sdpDirection = "sendrecv")
        }
    }

    override fun answerIncomingCall() {
        val cfg = currentConfig ?: return
        val session = callSession ?: return
        val invite = session.incomingInviteMessage ?: return

        scope.launch {
            val localRtpPort = rtpAudioEngine.openLocalRtpSocket()
            session.localRtpPort = localRtpPort
            audioRouteController.acquireVoiceCallAudioFocus()

            val sdpIp = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
            val preferredCodecs = audioQualityManager?.preferredCodecsForNewCall()
                ?: SupportedSipCodec.NORMAL_PREFERENCE
            val sdpAnswer = SipProtocol.buildSdpOffer(sdpIp, localRtpPort, "sendrecv", preferredCodecs)
            val toWithTag = if (invite.toHeader.contains("tag=", ignoreCase = true)) {
                invite.toHeader
            } else {
                "${invite.toHeader};tag=${session.localTag}"
            }

            val response = buildString {
                append("SIP/2.0 200 OK\r\n")
                invite.headerValues("Via").forEach { append("Via: $it\r\n") }
                append("From: ${invite.fromHeader}\r\n")
                append("To: $toWithTag\r\n")
                append("Call-ID: ${invite.callId}\r\n")
                append("CSeq: ${invite.cseq}\r\n")
                append("Contact: <sip:${cfg.username}@$sdpIp:$localSignalingPort;transport=${cfg.transport.protocolToken.lowercase()}>\r\n")
                append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
                append("Content-Type: application/sdp\r\n")
                append("Content-Length: ${sdpAnswer.toByteArray().size}\r\n\r\n")
                append(sdpAnswer)
            }
            sendRawMessage(response, "200 OK (INVITE Answer)")

            session.connectedAtMillis = System.currentTimeMillis()
            session.remoteSdp?.let { rtpAudioEngine.startSession(it) }

            _activeCall.value = _activeCall.value.copy(
                phase = ActiveCallPhase.CONNECTED,
                connectedAtMillis = session.connectedAtMillis,
                codecName = session.remoteSdp?.codecName ?: "PCMU/8000",
                statusDetail = "Connected",
            )
        }
    }

    override fun rejectIncomingCall() {
        val session = callSession ?: return
        val invite = session.incomingInviteMessage ?: return

        scope.launch {
            val toWithTag = if (invite.toHeader.contains("tag=", ignoreCase = true)) {
                invite.toHeader
            } else {
                "${invite.toHeader};tag=${session.localTag}"
            }
            val response = buildString {
                append("SIP/2.0 486 Busy Here\r\n")
                invite.headerValues("Via").forEach { append("Via: $it\r\n") }
                append("From: ${invite.fromHeader}\r\n")
                append("To: $toWithTag\r\n")
                append("Call-ID: ${invite.callId}\r\n")
                append("CSeq: ${invite.cseq}\r\n")
                append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
                append("Content-Length: 0\r\n\r\n")
            }
            sendRawMessage(response, "486 Busy Here")
            finalizeCall(wasDeclined = true, sipCode = 486, detail = "Declined")
        }
    }

    override fun endActiveCall() {
        val cfg = currentConfig
        val session = callSession
        val phase = _activeCall.value.phase

        if (session == null || cfg == null) {
            finalizeCall(wasDeclined = false, sipCode = null, detail = "Ended")
            return
        }

        scope.launch {
            when (phase) {
                ActiveCallPhase.RINGING_INCOMING -> rejectIncomingCall()
                ActiveCallPhase.DIALING, ActiveCallPhase.RINGING_OUTGOING -> {
                    val cancel = buildCancelRequest(cfg, session)
                    sendRawMessage(cancel, "CANCEL ${session.remoteUri}")
                    finalizeCall(wasDeclined = false, sipCode = 487, detail = "Cancelled")
                }
                else -> {
                    session.cseq++
                    val bye = buildInDialogRequest(cfg, session, "BYE")
                    sendRawMessage(bye, "BYE ${session.remoteUri}")
                    finalizeCall(wasDeclined = false, sipCode = 200, detail = "Call ended")
                }
            }
        }
    }

    override fun toggleMute() {
        val current = _activeCall.value
        if (!current.isActive) return
        val nextMuted = !current.isMuted
        rtpAudioEngine.setMuted(nextMuted)
        audioRouteController.setMicrophoneMute(nextMuted)
        _activeCall.value = current.copy(isMuted = nextMuted)
    }

    override fun toggleHold() {
        val cfg = currentConfig ?: return
        val session = callSession ?: return
        val current = _activeCall.value
        if (current.phase != ActiveCallPhase.CONNECTED && current.phase != ActiveCallPhase.HOLD) return

        val nextHold = !current.isOnHold
        rtpAudioEngine.setOnHold(nextHold)
        _activeCall.value = current.copy(
            isOnHold = nextHold,
            phase = if (nextHold) ActiveCallPhase.HOLD else ActiveCallPhase.CONNECTED,
            statusDetail = if (nextHold) "On Hold (re-INVITE sendonly)" else "Resumed (re-INVITE sendrecv)",
        )

        scope.launch {
            session.cseq++
            sendInviteRequest(
                config = cfg,
                session = session,
                authHeader = null,
                sdpDirection = if (nextHold) "sendonly" else "sendrecv",
            )
        }
    }

    override fun setAudioRoute(route: AudioRoute) {
        audioRouteController.setAudioRoute(route)
    }

    override fun sendDtmf(digit: Char) {
        val cfg = currentConfig ?: return
        val session = callSession ?: return
        if (!_activeCall.value.isActive) return

        // Send both RFC 4733 RTP telephone-event and SIP INFO (RFC 2976) for broad PBX compatibility
        rtpAudioEngine.sendRfc4733Dtmf(digit)
        _activeCall.value = _activeCall.value.copy(dtmfSent = _activeCall.value.dtmfSent + digit)

        scope.launch {
            session.cseq++
            val body = "Signal=$digit\r\nDuration=160\r\n"
            val infoReq = buildInDialogRequest(
                config = cfg,
                session = session,
                method = "INFO",
                contentType = "application/dtmf-relay",
                body = body,
            )
            sendRawMessage(infoReq, "INFO DTMF ($digit)")
        }
    }

    override fun transferCall(targetNumberOrUri: String) {
        val cfg = currentConfig ?: return
        val session = callSession ?: return
        val trimmed = targetNumberOrUri.trim()
        if (trimmed.isEmpty()) return
        val current = _activeCall.value
        if (current.phase != ActiveCallPhase.CONNECTED && current.phase != ActiveCallPhase.HOLD) {
            _activeCall.value = current.copy(
                transferState = TransferState.FAILED,
                transferStatusDetail = "Blind transfer requires an active connected SIP call.",
            )
            return
        }

        val referToUri = if (trimmed.startsWith("sip:", true) || trimmed.startsWith("sips:", true)) {
            trimmed
        } else if (trimmed.contains("@")) {
            "sip:$trimmed"
        } else {
            "sip:$trimmed@${cfg.domain}"
        }

        _activeCall.value = current.copy(
            transferState = TransferState.IN_PROGRESS,
            transferStatusDetail = "Sending SIP REFER to $referToUri...",
        )

        scope.launch {
            session.cseq++
            val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
            val referReq = SipProtocol.buildReferRequest(
                requestUri = session.remoteContactUri ?: session.remoteUri,
                transportToken = cfg.transport.protocolToken,
                contactHost = contactHost,
                contactPort = localSignalingPort,
                localAor = "sip:${cfg.username}@${cfg.domain}",
                localTag = session.localTag,
                remoteUri = session.remoteUri,
                remoteTag = session.remoteTag,
                callId = session.callId,
                cseq = session.cseq,
                referToUri = referToUri,
            )
            sendRawMessage(referReq, "REFER $referToUri")
        }
    }

    override fun clearNetworkChangeWarning() {
        _networkChangeWarning.value = null
    }

    override fun release() {
        unregisterNetworkObserver()
        audioRouteController.setOnAudioFocusLostListener(null)
        rtpAudioEngine.stopSession()
        audioRouteController.releaseVoiceCallAudioFocus()
        refreshJob?.cancel()
        retryJob?.cancel()
        closeTransport()
    }

    private suspend fun openTransport(config: SipAccountConfig): Boolean {
        return try {
            when (config.transport) {
                SipTransport.UDP -> {
                    val socket = DatagramSocket(0).apply { soTimeout = 0 }
                    udpSocket = socket
                    localSignalingPort = socket.localPort
                    startUdpReader(socket)
                    true
                }

                SipTransport.TCP -> {
                    val socket = Socket()
                    socket.connect(InetSocketAddress(config.domain, config.port), 10_000)
                    socket.keepAlive = true
                    tcpSocket = socket
                    tcpOut = socket.getOutputStream()
                    localSignalingPort = socket.localPort
                    startStreamReader(socket.getInputStream())
                    true
                }

                SipTransport.TLS -> {
                    // Uses Android's default system TrustManager and strict X.509 HostnameVerifier
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    val sslSocket = factory.createSocket() as SSLSocket
                    sslSocket.connect(InetSocketAddress(config.domain, config.port), 10_000)
                    sslSocket.enabledProtocols = sslSocket.supportedProtocols.filter {
                        it == "TLSv1.3" || it == "TLSv1.2"
                    }.toTypedArray().ifEmpty { sslSocket.enabledProtocols }
                    sslSocket.startHandshake()

                    val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
                    if (!verifier.verify(config.domain, sslSocket.session)) {
                        sslSocket.close()
                        throw javax.net.ssl.SSLPeerUnverifiedException(
                            "TLS certificate hostname verification failed for ${config.domain}"
                        )
                    }

                    tcpSocket = sslSocket
                    tcpOut = sslSocket.getOutputStream()
                    localSignalingPort = sslSocket.localPort
                    appendLog("TLS", "Verified TLS ${sslSocket.session.protocol} (${sslSocket.session.cipherSuite})")
                    startStreamReader(sslSocket.getInputStream())
                    true
                }

                SipTransport.WSS -> {
                    val url = "wss://${config.domain}:${config.port}"
                    val request = Request.Builder()
                        .url(url)
                        .header("Sec-WebSocket-Protocol", "sip")
                        .build()
                    val opened = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(ws: WebSocket, response: Response) {
                            appendLog("WSS", "Connected WebSocket SIP transport")
                            opened.complete(true)
                        }

                        override fun onMessage(ws: WebSocket, text: String) {
                            handleIncomingRaw(text)
                        }

                        override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                            val msg = t.localizedMessage ?: "WebSocket connection failed"
                            appendLog("WSS", "Error: $msg")
                            if (!opened.isCompleted) opened.complete(false)
                            _registrationState.value = SipRegistrationState.Failed(
                                responseCode = response?.code,
                                reason = msg,
                            )
                        }
                    })
                    localSignalingPort = config.port
                    opened.await()
                }
            }
        } catch (e: Exception) {
            val reason = e.localizedMessage ?: e.javaClass.simpleName
            val info = SipErrorExplainer.explain(null, reason)
            appendLog("ERR", "Transport failure (${config.transport.protocolToken}): $reason")
            _registrationState.value = SipRegistrationState.Failed(
                responseCode = null,
                reason = reason,
                explanation = info.explanation,
                recoveryHint = info.recoveryHint,
            )
            false
        }
    }

    private fun startUdpReader(socket: DatagramSocket) {
        readerJob = scope.launch {
            val buf = ByteArray(8192)
            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    handleIncomingRaw(text)
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    private fun startStreamReader(input: InputStream) {
        readerJob = scope.launch {
            val buffer = StringBuilder()
            val chunk = ByteArray(4096)
            while (isActive) {
                val read = try {
                    input.read(chunk)
                } catch (_: Exception) {
                    -1
                }
                if (read <= 0) {
                    if (_registrationState.value is SipRegistrationState.Registered) {
                        val reason = "SIP transport closed by remote server"
                        val info = SipErrorExplainer.explain(null, reason)
                        _registrationState.value = SipRegistrationState.Failed(
                            responseCode = null,
                            reason = reason,
                            explanation = info.explanation,
                            recoveryHint = info.recoveryHint,
                        )
                        currentConfig?.let { scheduleAutoRecovery(it) }
                    }
                    break
                }
                buffer.append(String(chunk, 0, read, Charsets.UTF_8))
                extractCompleteSipFrames(buffer).forEach { frame ->
                    handleIncomingRaw(frame)
                }
            }
        }
    }

    private fun extractCompleteSipFrames(buffer: StringBuilder): List<String> {
        val frames = mutableListOf<String>()
        while (true) {
            val content = buffer.toString()
            val headerEnd = content.indexOf("\r\n\r\n")
            if (headerEnd < 0) break
            val headers = content.substring(0, headerEnd)
            val contentLength = Regex("(?im)^(Content-Length|l)\\s*:\\s*(\\d+)")
                .find(headers)?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val totalEnd = headerEnd + 4 + contentLength
            if (content.length < totalEnd) break
            val frame = content.substring(0, totalEnd)
            buffer.delete(0, totalEnd)
            if (frame.isNotBlank()) frames.add(frame)
        }
        return frames
    }

    private fun handleIncomingRaw(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return // CRLF keep-alive
        val message = SipProtocol.parse(trimmed) ?: return

        if (message.isRequest) {
            appendLog("RX", "${message.method} ${message.requestUri}")
            handleIncomingRequest(message)
        } else {
            appendLog("RX", "SIP ${message.statusCode} ${message.reasonPhrase} (${message.cseqMethod})", message.statusCode)
            handleIncomingResponse(message)
        }
    }

    private fun handleIncomingResponse(msg: SipMessage) {
        val cfg = currentConfig ?: return
        when (msg.cseqMethod.uppercase()) {
            "REGISTER" -> handleRegisterResponse(cfg, msg)
            "INVITE" -> handleInviteResponse(cfg, msg)
            "REFER" -> handleReferResponse(msg)
            "BYE" -> {
                if (callSession?.callId == msg.callId) {
                    finalizeCall(wasDeclined = false, sipCode = msg.statusCode, detail = "Call ended")
                }
            }
        }
    }

    private fun handleReferResponse(msg: SipMessage) {
        if (callSession?.callId != msg.callId) return
        when (msg.statusCode) {
            200, 202 -> {
                _activeCall.value = _activeCall.value.copy(
                    transferState = TransferState.ACCEPTED,
                    transferStatusDetail = "Transfer accepted by PBX (SIP ${msg.statusCode}). Waiting for transfer completion.",
                )
            }
            in 400..699 -> {
                val info = SipErrorExplainer.explain(msg.statusCode, msg.reasonPhrase)
                _activeCall.value = _activeCall.value.copy(
                    transferState = TransferState.FAILED,
                    transferStatusDetail = "Transfer rejected (${info.title}): ${info.explanation}",
                )
            }
        }
    }

    private fun handleRegisterResponse(cfg: SipAccountConfig, msg: SipMessage) {
        val measuredRtt = lastRegisterSentNs?.let { sent ->
            ((System.nanoTime() - sent) / 1_000_000L).coerceIn(1L, 30_000L)
        }
        when (msg.statusCode) {
            in 100..199 -> Unit
            200 -> {
                regAuthRetried = false
                retryAttemptCount = 0
                retryJob?.cancel()
                val negotiatedExpires = msg.expiresSeconds ?: cfg.expiresSeconds
                if (negotiatedExpires == 0) {
                    _registrationState.value = SipRegistrationState.Unregistered
                    return
                }
                _registrationState.value = SipRegistrationState.Registered(
                    uri = cfg.sipUri,
                    transport = cfg.transport,
                    expiresSeconds = negotiatedExpires,
                    registeredAtMillis = System.currentTimeMillis(),
                    lastResponseCode = 200,
                    publicAddress = _stunMappedAddress.value,
                    measuredRttMs = measuredRtt,
                    accountId = cfg.id,
                )
                scheduleRegistrationRefresh(cfg, negotiatedExpires)
            }

            401, 407 -> {
                if (regAuthRetried) {
                    val info = SipErrorExplainer.explain(msg.statusCode, msg.reasonPhrase)
                    _registrationState.value = SipRegistrationState.Failed(
                        responseCode = msg.statusCode,
                        reason = "Authentication rejected (${msg.statusCode} ${msg.reasonPhrase})",
                        explanation = info.explanation,
                        recoveryHint = info.recoveryHint,
                    )
                    return
                }
                val challenge = SipProtocol.parseDigestChallenge(msg)
                if (challenge == null || currentPassword.isEmpty()) {
                    val reason = if (currentPassword.isEmpty()) "SIP password missing" else "Unsupported auth challenge"
                    val info = SipErrorExplainer.explain(msg.statusCode, reason)
                    _registrationState.value = SipRegistrationState.Failed(
                        responseCode = msg.statusCode,
                        reason = reason,
                        explanation = info.explanation,
                        recoveryHint = info.recoveryHint,
                    )
                    return
                }
                regAuthRetried = true
                regCseq++
                val auth = SipProtocol.buildAuthorizationHeader(
                    challenge = challenge,
                    username = cfg.effectiveAuthUsername,
                    password = currentPassword,
                    method = "REGISTER",
                    digestUri = "sip:${cfg.domain}",
                )
                scope.launch {
                    lastRegisterSentNs = System.nanoTime()
                    sendRegisterRequest(cfg, authHeader = auth, expires = cfg.expiresSeconds)
                }
            }

            else -> {
                val reason = msg.reasonPhrase.ifBlank { "Registration failed" }
                val info = SipErrorExplainer.explain(msg.statusCode, reason)
                _registrationState.value = SipRegistrationState.Failed(
                    responseCode = msg.statusCode,
                    reason = reason,
                    explanation = info.explanation,
                    recoveryHint = info.recoveryHint,
                )
                if (msg.statusCode in listOf(408, 500, 503, 504)) {
                    scheduleAutoRecovery(cfg)
                }
            }
        }
    }

    private fun scheduleAutoRecovery(cfg: SipAccountConfig) {
        if (!cfg.enabled || !cfg.autoRegister || currentPassword.isEmpty()) return
        retryJob?.cancel()
        val backoffSeconds = (5L * (1L shl retryAttemptCount.coerceAtMost(4))).coerceAtMost(60L)
        retryAttemptCount++
        appendLog("NET", "Auto-recovery scheduled in ${backoffSeconds}s (attempt #$retryAttemptCount)")
        retryJob = scope.launch {
            delay(backoffSeconds * 1000L)
            if (isActive && currentConfig?.id == cfg.id && currentConfig?.enabled == true) {
                register(cfg, currentPassword)
            }
        }
    }

    private fun handleInviteResponse(cfg: SipAccountConfig, msg: SipMessage) {
        val session = callSession ?: return
        if (msg.callId != session.callId) return

        SipProtocol.extractTag(msg.toHeader)?.let { session.remoteTag = it }
        msg.header("Contact")?.let { session.remoteContactUri = SipProtocol.extractUriFromHeader(it) }

        if (session.measuredRttMs == null && session.inviteSentNs != null) {
            session.measuredRttMs = ((System.nanoTime() - session.inviteSentNs!!) / 1_000_000L).coerceIn(1L, 30_000L)
        }

        when (msg.statusCode) {
            100 -> {
                _activeCall.value = _activeCall.value.copy(
                    sipResponseCode = 100,
                    signalingRttMs = session.measuredRttMs,
                    statusDetail = "Trying...",
                )
            }
            180, 183 -> {
                val preferWideband = audioQualityManager?.shouldPreferWideband() == true
                val remoteSdp = SipProtocol.parseSdp(msg.body, preferWideband = preferWideband)
                if (remoteSdp != null) {
                    session.remoteSdp = remoteSdp
                    rtpAudioEngine.startSession(remoteSdp)
                }
                _activeCall.value = _activeCall.value.copy(
                    phase = ActiveCallPhase.RINGING_OUTGOING,
                    sipResponseCode = msg.statusCode,
                    signalingRttMs = session.measuredRttMs,
                    codecName = remoteSdp?.codecName,
                    statusDetail = if (msg.statusCode == 180) "Ringing..." else "Session Progress",
                )
            }
            200 -> {
                session.authRetried = false
                val ack = buildAckRequest(cfg, session)
                scope.launch { sendRawMessage(ack, "ACK ${session.remoteUri}") }

                val preferWideband = audioQualityManager?.shouldPreferWideband() == true
                val remoteSdp = SipProtocol.parseSdp(msg.body, preferWideband = preferWideband)
                if (remoteSdp != null) {
                    session.remoteSdp = remoteSdp
                    rtpAudioEngine.startSession(remoteSdp)
                }

                if (session.connectedAtMillis == null) {
                    session.connectedAtMillis = System.currentTimeMillis()
                }
                val isHold = _activeCall.value.isOnHold
                _activeCall.value = _activeCall.value.copy(
                    phase = if (isHold) ActiveCallPhase.HOLD else ActiveCallPhase.CONNECTED,
                    connectedAtMillis = session.connectedAtMillis,
                    codecName = remoteSdp?.codecName ?: _activeCall.value.codecName ?: "PCMU/8000",
                    sipResponseCode = 200,
                    signalingRttMs = session.measuredRttMs,
                    statusDetail = if (isHold) "On Hold" else "Connected",
                )
            }
            401, 407 -> {
                val ack = buildAckRequest(cfg, session)
                scope.launch { sendRawMessage(ack, "ACK (${msg.statusCode})") }
                if (session.authRetried) {
                    finalizeCall(wasDeclined = false, sipCode = msg.statusCode, detail = "SIP Auth Failed (${msg.statusCode})")
                    return
                }
                val challenge = SipProtocol.parseDigestChallenge(msg) ?: return
                session.authRetried = true
                session.cseq++
                val auth = SipProtocol.buildAuthorizationHeader(
                    challenge = challenge,
                    username = cfg.effectiveAuthUsername,
                    password = currentPassword,
                    method = "INVITE",
                    digestUri = session.remoteUri,
                )
                scope.launch { sendInviteRequest(cfg, session, authHeader = auth, sdpDirection = "sendrecv") }
            }
            in 300..699 -> {
                val ack = buildAckRequest(cfg, session)
                scope.launch { sendRawMessage(ack, "ACK (${msg.statusCode})") }
                finalizeCall(
                    wasDeclined = msg.statusCode == 486 || msg.statusCode == 603,
                    sipCode = msg.statusCode,
                    detail = "SIP ${msg.statusCode} ${msg.reasonPhrase}",
                )
            }
        }
    }

    private fun handleIncomingRequest(msg: SipMessage) {
        val cfg = currentConfig ?: return
        when (msg.method) {
            "OPTIONS" -> {
                val resp = buildSimpleResponse(msg, 200, "OK", SipProtocol.newTag())
                scope.launch { sendRawMessage(resp, "200 OK (OPTIONS)") }
            }

            "INVITE" -> {
                if (callSession != null && callSession?.callId != msg.callId) {
                    val busy = buildSimpleResponse(msg, 486, "Busy Here", SipProtocol.newTag())
                    scope.launch { sendRawMessage(busy, "486 Busy Here") }
                    return
                }
                val localTag = SipProtocol.newTag()
                val remoteUri = SipProtocol.extractUriFromHeader(msg.fromHeader)
                val remoteDisplay = SipProtocol.extractDisplayNameFromHeader(msg.fromHeader)
                val remoteNumber = SipProtocol.extractUserFromUri(remoteUri).ifBlank { remoteUri }
                val preferWideband = audioQualityManager?.shouldPreferWideband() == true
                val remoteSdp = SipProtocol.parseSdp(msg.body, preferWideband = preferWideband)

                val session = SipCallSession(
                    callId = msg.callId,
                    remoteUri = remoteUri,
                    remoteDisplayName = remoteDisplay,
                    localTag = localTag,
                    remoteTag = SipProtocol.extractTag(msg.fromHeader),
                    direction = CallDirection.INCOMING,
                    cseq = msg.cseqNumber,
                    remoteContactUri = msg.header("Contact")?.let { SipProtocol.extractUriFromHeader(it) } ?: remoteUri,
                    remoteSdp = remoteSdp,
                    incomingInviteMessage = msg,
                )
                callSession = session

                // Send 180 Ringing immediately per RFC 3261
                val ringing = buildSimpleResponse(msg, 180, "Ringing", localTag)
                scope.launch { sendRawMessage(ringing, "180 Ringing") }

                _activeCall.value = ActiveCallState(
                    callId = msg.callId,
                    routeType = RouteType.SIP,
                    routeLabel = "SIP ${cfg.transport.protocolToken} • ${cfg.domain}",
                    remoteNumber = remoteNumber,
                    remoteName = remoteDisplay,
                    direction = CallDirection.INCOMING,
                    phase = ActiveCallPhase.RINGING_INCOMING,
                    startedAtMillis = System.currentTimeMillis(),
                    audioRoute = audioRouteController.currentRoute.value,
                    availableAudioRoutes = audioRouteController.availableRoutes.value,
                    codecName = remoteSdp?.codecName,
                    sipResponseCode = 180,
                    statusDetail = "Incoming SIP call",
                )
            }

            "CANCEL" -> {
                val ok = buildSimpleResponse(msg, 200, "OK", callSession?.localTag ?: SipProtocol.newTag())
                scope.launch { sendRawMessage(ok, "200 OK (CANCEL)") }
                if (callSession?.callId == msg.callId) {
                    finalizeCall(wasDeclined = false, sipCode = 487, detail = "Caller cancelled")
                }
            }

            "BYE" -> {
                val ok = buildSimpleResponse(msg, 200, "OK", callSession?.localTag ?: SipProtocol.newTag())
                scope.launch { sendRawMessage(ok, "200 OK (BYE)") }
                if (callSession?.callId == msg.callId) {
                    finalizeCall(wasDeclined = false, sipCode = 200, detail = "Remote party hung up")
                }
            }

            "NOTIFY" -> {
                val ok = buildSimpleResponse(msg, 200, "OK", callSession?.localTag ?: SipProtocol.newTag())
                scope.launch { sendRawMessage(ok, "200 OK (NOTIFY)") }
                if (callSession?.callId == msg.callId && msg.body.contains("SIP/2.0 200", ignoreCase = true)) {
                    appendLog("SIP", "REFER transfer completed (200 OK sipfrag) — disconnecting transferred leg")
                    endActiveCall()
                }
            }

            "ACK" -> {
                appendLog("SIP", "Dialog ACK confirmed")
            }
        }
    }

    private fun finalizeCall(wasDeclined: Boolean, sipCode: Int?, detail: String) {
        val session = callSession
        val prevState = _activeCall.value
        val finalRtp = rtpAudioEngine.stats.value
        rtpAudioEngine.stopSession()
        audioRouteController.releaseVoiceCallAudioFocus()
        callSession = null

        if (session != null) {
            val connectedAt = session.connectedAtMillis
            val durationSec = if (connectedAt != null) {
                ((System.currentTimeMillis() - connectedAt) / 1000L).coerceAtLeast(0L)
            } else {
                0L
            }
            val measuredRtt = session.measuredRttMs
                ?: (_registrationState.value as? SipRegistrationState.Registered)?.measuredRttMs
            _completedCalls.tryEmit(
                CompletedSipCallEvent(
                    callId = session.callId,
                    remoteNumber = prevState.remoteNumber.ifBlank { session.remoteUri },
                    remoteName = prevState.remoteName,
                    direction = session.direction,
                    durationSeconds = durationSec,
                    wasAnswered = connectedAt != null,
                    wasDeclined = wasDeclined,
                    sipResponseCode = sipCode,
                    routeLabel = prevState.routeLabel,
                    codec = finalRtp.codec ?: prevState.codecName,
                    rttMs = measuredRtt,
                    jitterMs = finalRtp.jitterMs,
                    packetLossPercent = finalRtp.packetLossPercent,
                    hadNetworkChangeWarning = session.hadNetworkWarning,
                )
            )
        }

        _activeCall.value = ActiveCallState(
            phase = ActiveCallPhase.IDLE,
            sipResponseCode = sipCode,
            statusDetail = detail,
        )
    }

    private fun scheduleRegistrationRefresh(cfg: SipAccountConfig, expiresSeconds: Int) {
        refreshJob?.cancel()
        val refreshDelayMs = ((expiresSeconds * 0.85).toLong().coerceAtLeast(30L)) * 1000L
        refreshJob = scope.launch {
            delay(refreshDelayMs)
            if (isActive && currentConfig?.enabled == true) {
                regCseq++
                regAuthRetried = false
                appendLog("SIP", "Refreshing SIP registration (expires=${expiresSeconds}s)")
                sendRegisterRequest(cfg, authHeader = null, expires = cfg.expiresSeconds)
            }
        }
    }

    private suspend fun sendRegisterRequest(
        cfg: SipAccountConfig,
        authHeader: Pair<String, String>?,
        expires: Int,
    ) {
        val transportToken = cfg.transport.protocolToken
        val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
        val contactPort = _stunMappedAddress.value?.substringAfter(":", "")?.toIntOrNull() ?: localSignalingPort
        val branch = SipProtocol.newBranch()
        val aor = "sip:${cfg.username}@${cfg.domain}"

        val request = buildString {
            append("REGISTER sip:${cfg.domain} SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$contactPort;branch=$branch;rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <$aor>;tag=$regFromTag\r\n")
            append("To: <$aor>\r\n")
            append("Call-ID: $regCallId\r\n")
            append("CSeq: $regCseq REGISTER\r\n")
            append("Contact: <sip:${cfg.username}@$contactHost:$contactPort;transport=${transportToken.lowercase()}>;expires=$expires\r\n")
            append("Expires: $expires\r\n")
            append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
            if (authHeader != null) {
                append("${authHeader.first}: ${authHeader.second}\r\n")
            }
            append("Content-Length: 0\r\n\r\n")
        }
        sendRawMessage(request, "REGISTER sip:${cfg.domain} (expires=$expires)")
    }

    private suspend fun sendInviteRequest(
        config: SipAccountConfig,
        session: SipCallSession,
        authHeader: Pair<String, String>?,
        sdpDirection: String,
    ) {
        val transportToken = config.transport.protocolToken
        val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
        val branch = SipProtocol.newBranch()
        session.lastInviteBranch = branch

        val preferredCodecs = audioQualityManager?.preferredCodecsForNewCall()
            ?: SupportedSipCodec.NORMAL_PREFERENCE
        val sdp = SipProtocol.buildSdpOffer(contactHost, session.localRtpPort, sdpDirection, preferredCodecs)
        val aor = "sip:${config.username}@${config.domain}"
        val toLine = if (session.remoteTag != null) {
            "<${session.remoteUri}>;tag=${session.remoteTag}"
        } else {
            "<${session.remoteUri}>"
        }

        val req = buildString {
            append("INVITE ${session.remoteContactUri ?: session.remoteUri} SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$localSignalingPort;branch=$branch;rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: \"${config.displayName.ifBlank { config.username }}\" <$aor>;tag=${session.localTag}\r\n")
            append("To: $toLine\r\n")
            append("Call-ID: ${session.callId}\r\n")
            append("CSeq: ${session.cseq} INVITE\r\n")
            append("Contact: <sip:${config.username}@$contactHost:$localSignalingPort;transport=${transportToken.lowercase()}>\r\n")
            append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
            if (authHeader != null) {
                append("${authHeader.first}: ${authHeader.second}\r\n")
            }
            append("Content-Type: application/sdp\r\n")
            append("Content-Length: ${sdp.toByteArray().size}\r\n\r\n")
            append(sdp)
        }
        sendRawMessage(req, "INVITE ${session.remoteUri}")
    }

    private fun buildAckRequest(cfg: SipAccountConfig, session: SipCallSession): String {
        val transportToken = cfg.transport.protocolToken
        val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
        val toLine = if (session.remoteTag != null) "<${session.remoteUri}>;tag=${session.remoteTag}" else "<${session.remoteUri}>"
        return buildString {
            append("ACK ${session.remoteContactUri ?: session.remoteUri} SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$localSignalingPort;branch=${SipProtocol.newBranch()};rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <sip:${cfg.username}@${cfg.domain}>;tag=${session.localTag}\r\n")
            append("To: $toLine\r\n")
            append("Call-ID: ${session.callId}\r\n")
            append("CSeq: ${session.cseq} ACK\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
    }

    private fun buildCancelRequest(cfg: SipAccountConfig, session: SipCallSession): String {
        val transportToken = cfg.transport.protocolToken
        val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
        return buildString {
            append("CANCEL ${session.remoteUri} SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$localSignalingPort;branch=${session.lastInviteBranch};rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <sip:${cfg.username}@${cfg.domain}>;tag=${session.localTag}\r\n")
            append("To: <${session.remoteUri}>\r\n")
            append("Call-ID: ${session.callId}\r\n")
            append("CSeq: ${session.cseq} CANCEL\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
    }

    private fun buildInDialogRequest(
        config: SipAccountConfig,
        session: SipCallSession,
        method: String,
        contentType: String? = null,
        body: String = "",
    ): String {
        val transportToken = config.transport.protocolToken
        val contactHost = _stunMappedAddress.value?.substringBefore(":") ?: localSignalingIp
        val toLine = if (session.remoteTag != null) "<${session.remoteUri}>;tag=${session.remoteTag}" else "<${session.remoteUri}>"
        return buildString {
            append("$method ${session.remoteContactUri ?: session.remoteUri} SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$localSignalingPort;branch=${SipProtocol.newBranch()};rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <sip:${config.username}@${config.domain}>;tag=${session.localTag}\r\n")
            append("To: $toLine\r\n")
            append("Call-ID: ${session.callId}\r\n")
            append("CSeq: ${session.cseq} $method\r\n")
            append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
            if (contentType != null) append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.toByteArray().size}\r\n\r\n")
            append(body)
        }
    }

    private fun buildSimpleResponse(req: SipMessage, code: Int, reason: String, localTag: String): String {
        val toLine = if (req.toHeader.contains("tag=", ignoreCase = true)) req.toHeader else "${req.toHeader};tag=$localTag"
        return buildString {
            append("SIP/2.0 $code $reason\r\n")
            req.headerValues("Via").forEach { append("Via: $it\r\n") }
            append("From: ${req.fromHeader}\r\n")
            append("To: $toLine\r\n")
            append("Call-ID: ${req.callId}\r\n")
            append("CSeq: ${req.cseq}\r\n")
            append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
    }

    private suspend fun sendRawMessage(rawSip: String, summary: String) {
        val cfg = currentConfig ?: return
        appendLog("TX", LogRedactor.redactSipText(summary))
        val bytes = rawSip.toByteArray(Charsets.UTF_8)
        runCatching {
            when (cfg.transport) {
                SipTransport.UDP -> {
                    val addr = InetAddress.getByName(cfg.domain)
                    udpSocket?.send(DatagramPacket(bytes, bytes.size, addr, cfg.port))
                }
                SipTransport.TCP, SipTransport.TLS -> {
                    synchronized(this) {
                        tcpOut?.write(bytes)
                        tcpOut?.flush()
                    }
                }
                SipTransport.WSS -> {
                    webSocket?.send(rawSip)
                }
            }
        }.onFailure { err ->
            appendLog("ERR", "Send failed: ${err.localizedMessage ?: err.javaClass.simpleName}")
        }
    }

    private fun closeTransport() {
        readerJob?.cancel()
        readerJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        runCatching { tcpOut?.close() }
        tcpOut = null
        runCatching { tcpSocket?.close() }
        tcpSocket = null
        runCatching { webSocket?.close(1000, "SIP transport closed") }
        webSocket = null
    }

    private fun registerNetworkObserver() {
        val cm = connectivityManager ?: return
        if (networkCallbackRegistered) return
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkObserver() {
        val cm = connectivityManager ?: return
        if (!networkCallbackRegistered) return
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    private fun appendLog(direction: String, summary: String, code: Int? = null) {
        val sanitized = LogRedactor.redactSipText(summary)
        val entry = SipLogEntry(
            timestampMillis = System.currentTimeMillis(),
            direction = direction,
            summary = sanitized,
            responseCode = code,
        )
        _sipLogs.value = (listOf(entry) + _sipLogs.value).take(60)
    }

    private fun findLocalIpv4Address(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
