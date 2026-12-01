package com.example.sip

import com.example.core.model.SipAccountConfig
import com.example.core.model.SipConnectivityTestResult
import com.example.core.model.SipTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class SipErrorExplanation(
    val title: String,
    val explanation: String,
    val recoveryHint: String,
)

/**
 * Translates RFC 3261 SIP status codes and transport/TLS exceptions into accurate,
 * plain-language diagnostics without fabricating causes.
 */
object SipErrorExplainer {

    fun explain(code: Int?, rawReason: String = ""): SipErrorExplanation {
        return when (code) {
            400 -> SipErrorExplanation(
                title = "400 Bad Request",
                explanation = "The SIP server rejected the formatting of the request.",
                recoveryHint = "Check SIP domain, port, and username for invalid characters or spaces.",
            )
            401 -> SipErrorExplanation(
                title = "401 Unauthorized",
                explanation = "Digest authentication failed with the registrar.",
                recoveryHint = "Verify your SIP username, optional auth username, and password.",
            )
            403 -> SipErrorExplanation(
                title = "403 Forbidden",
                explanation = "The SIP server understood the request but refused access for this account or IP.",
                recoveryHint = "Confirm account status, IP whitelist, or caller ID permissions with your VoIP provider.",
            )
            404 -> SipErrorExplanation(
                title = "404 Not Found",
                explanation = "The dialed user, extension, or SIP domain does not exist on the server.",
                recoveryHint = "Verify the destination extension, country code, or SIP URI domain.",
            )
            405 -> SipErrorExplanation(
                title = "405 Method Not Allowed",
                explanation = "Your SIP provider does not allow this SIP method (such as REFER transfer) on this line.",
                recoveryHint = "Check whether your PBX or SIP trunk enables SIP REFER / call transfer.",
            )
            407 -> SipErrorExplanation(
                title = "407 Proxy Authentication Required",
                explanation = "An intermediate SIP proxy rejected the authentication credentials.",
                recoveryHint = "Verify your authentication username and password in the SIP profile.",
            )
            408 -> SipErrorExplanation(
                title = "408 Request Timeout",
                explanation = "No response arrived from the SIP server before the timeout elapsed.",
                recoveryHint = "Check firewall rules, try switching transport (TLS/TCP vs UDP), or verify server port.",
            )
            480 -> SipErrorExplanation(
                title = "480 Temporarily Unavailable",
                explanation = "The remote party or destination extension is offline or unreachable right now.",
                recoveryHint = "Try again later or verify the recipient's device is registered.",
            )
            486 -> SipErrorExplanation(
                title = "486 Busy Here",
                explanation = "The remote party is busy or declined the incoming call.",
                recoveryHint = "Try calling again later.",
            )
            487 -> SipErrorExplanation(
                title = "487 Request Terminated",
                explanation = "The call attempt was cancelled before it was answered.",
                recoveryHint = "No action needed unless this was unexpected.",
            )
            488 -> SipErrorExplanation(
                title = "488 Not Acceptable Here",
                explanation = "Media codec or encryption requirements did not match the server.",
                recoveryHint = "Ensure your PBX allows G.711 PCMU/PCMA RTP (SRTP requires native PJSIP NDK).",
            )
            500 -> SipErrorExplanation(
                title = "500 Server Internal Error",
                explanation = "The remote SIP server encountered an internal fault.",
                recoveryHint = "Wait briefly and retry, or contact your VoIP provider.",
            )
            501 -> SipErrorExplanation(
                title = "501 Not Implemented",
                explanation = "The SIP server does not implement this requested feature.",
                recoveryHint = "Check provider documentation for supported SIP methods.",
            )
            503 -> SipErrorExplanation(
                title = "503 Service Unavailable",
                explanation = "The SIP server is overloaded, undergoing maintenance, or blocking traffic.",
                recoveryHint = "Automatic re-registration will retry; check provider status if it persists.",
            )
            603 -> SipErrorExplanation(
                title = "603 Decline",
                explanation = "The remote party explicitly declined the call.",
                recoveryHint = "No configuration issue detected.",
            )
            else -> explainTransportError(rawReason)
        }
    }

    private fun explainTransportError(rawReason: String): SipErrorExplanation {
        val lower = rawReason.lowercase()
        return when {
            lower.contains("unknownhost") || lower.contains("dns") -> SipErrorExplanation(
                title = "DNS Resolution Failed",
                explanation = "Could not resolve the SIP server hostname to an IP address.",
                recoveryHint = "Check the SIP domain spelling and confirm active internet connectivity.",
            )
            lower.contains("certificate") || lower.contains("ssl") || lower.contains("hostname") || lower.contains("handshake") -> SipErrorExplanation(
                title = "TLS Certificate / Handshake Error",
                explanation = "The server's TLS certificate failed strict Android X.509 or hostname validation.",
                recoveryHint = "Ensure you connect using the server's valid FQDN (not a raw IP) with a trusted CA certificate.",
            )
            lower.contains("refused") -> SipErrorExplanation(
                title = "Connection Refused",
                explanation = "The server actively refused the connection on the configured port.",
                recoveryHint = "Verify the transport protocol (UDP/TCP/TLS/WSS) and port number with your SIP provider.",
            )
            lower.contains("timeout") || lower.contains("timed out") -> SipErrorExplanation(
                title = "Connection Timed Out",
                explanation = "Network packets to the SIP server received no answer.",
                recoveryHint = "Check carrier SIP ALG/firewall blocking; TLS (port 5061) or WSS (443) often bypasses SIP ALG.",
            )
            lower.contains("network") || lower.contains("offline") -> SipErrorExplanation(
                title = "Network Unavailable",
                explanation = "The device currently has no usable internet route to the SIP server.",
                recoveryHint = "Reconnect to Wi-Fi or cellular data; auto-recovery will re-register automatically.",
            )
            else -> SipErrorExplanation(
                title = "SIP Connection Issue",
                explanation = rawReason.ifBlank { "The SIP server did not accept the request." },
                recoveryHint = "Run 'Test Server & NAT' and inspect the sanitized SIP trace in Diagnostics.",
            )
        }
    }
}

/**
 * Performs real DNS resolution, transport reachability, TLS certificate verification,
 * RFC 3261 SIP OPTIONS round-trip latency measurement, and RFC 5389 STUN NAT diagnostics.
 * Never fabricates latency or reachability values.
 */
object SipConnectivityTester {

    suspend fun runTest(config: SipAccountConfig): SipConnectivityTestResult = withContext(Dispatchers.IO) {
        val host = config.domain.trim()
        val port = config.port.coerceIn(1, 65535)
        if (host.isEmpty()) {
            return@withContext SipConnectivityTestResult(
                host = host,
                port = port,
                transport = config.transport,
                dnsResolvedIp = null,
                transportReachable = false,
                tlsCertificateValid = null,
                sipOptionsStatusCode = null,
                roundTripLatencyMs = null,
                stunMappedAddress = null,
                natStatusLabel = "Unavailable",
                summary = "Enter a SIP domain or host before running a connectivity test.",
            )
        }

        // 1. Real DNS lookup
        val resolvedAddr = runCatching { InetAddress.getByName(host) }.getOrNull()
        val resolvedIp = resolvedAddr?.hostAddress
        if (resolvedAddr == null) {
            return@withContext SipConnectivityTestResult(
                host = host,
                port = port,
                transport = config.transport,
                dnsResolvedIp = null,
                transportReachable = false,
                tlsCertificateValid = null,
                sipOptionsStatusCode = null,
                roundTripLatencyMs = null,
                stunMappedAddress = null,
                natStatusLabel = "DNS Unreachable",
                summary = "DNS failed to resolve '$host'. Check domain spelling and internet connection.",
            )
        }

        // 2. Real STUN NAT traversal probe (RFC 5389)
        val localIp = findLocalIpv4()
        val stunResult = if (config.stunServer.isNotBlank()) {
            StunClient.discoverMappedAddress(config.stunServer, socket = null)
        } else null
        val stunMapped = stunResult?.let { "${it.publicIp}:${it.publicPort}" }
        val natStatus = when {
            config.stunServer.isBlank() -> "STUN Not Configured"
            stunResult == null -> "STUN Unreachable / UDP Blocked"
            localIp != null && localIp == stunResult.publicIp -> "Open Internet (No IPv4 NAT detected)"
            else -> "NAT Detected (Local ${localIp ?: "?"} → Public ${stunResult.publicIp}:${stunResult.publicPort})"
        }

        // 3. Real transport + SIP OPTIONS RTT probe
        var reachable = false
        var tlsValid: Boolean? = null
        var optionsCode: Int? = null
        var rttMs: Long? = null
        var errorDetail: String? = null

        val probeFromHost = stunResult?.publicIp ?: localIp ?: "127.0.0.1"

        when (config.transport) {
            SipTransport.UDP -> {
                runCatching {
                    DatagramSocket(0).use { sock ->
                        sock.soTimeout = 3500
                        val optionsMsg = buildOptionsProbe(host, config.transport, probeFromHost, sock.localPort)
                        val bytes = optionsMsg.toByteArray(Charsets.UTF_8)
                        val startNs = System.nanoTime()
                        sock.send(DatagramPacket(bytes, bytes.size, resolvedAddr, port))
                        val buf = ByteArray(4096)
                        val resp = DatagramPacket(buf, buf.size)
                        sock.receive(resp)
                        rttMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        reachable = true
                        val parsed = SipProtocol.parse(String(resp.data, 0, resp.length, Charsets.UTF_8))
                        optionsCode = parsed?.statusCode
                    }
                }.onFailure { err ->
                    errorDetail = err.localizedMessage ?: err.javaClass.simpleName
                }
            }

            SipTransport.TCP -> {
                runCatching {
                    Socket().use { sock ->
                        val startConnect = System.nanoTime()
                        sock.connect(InetSocketAddress(resolvedAddr, port), 5000)
                        reachable = true
                        sock.soTimeout = 3500
                        val optionsMsg = buildOptionsProbe(host, config.transport, probeFromHost, sock.localPort)
                        val startOpt = System.nanoTime()
                        sock.getOutputStream().write(optionsMsg.toByteArray(Charsets.UTF_8))
                        sock.getOutputStream().flush()
                        val buf = ByteArray(4096)
                        val n = sock.getInputStream().read(buf)
                        rttMs = ((System.nanoTime() - if (n > 0) startOpt else startConnect) / 1_000_000L).coerceAtLeast(1L)
                        if (n > 0) {
                            optionsCode = SipProtocol.parse(String(buf, 0, n, Charsets.UTF_8))?.statusCode
                        }
                    }
                }.onFailure { err ->
                    errorDetail = err.localizedMessage ?: err.javaClass.simpleName
                }
            }

            SipTransport.TLS -> {
                runCatching {
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    (factory.createSocket() as SSLSocket).use { ssl ->
                        val startNs = System.nanoTime()
                        ssl.connect(InetSocketAddress(resolvedAddr, port), 5000)
                        ssl.soTimeout = 4000
                        ssl.enabledProtocols = ssl.supportedProtocols.filter {
                            it == "TLSv1.3" || it == "TLSv1.2"
                        }.toTypedArray().ifEmpty { ssl.enabledProtocols }
                        ssl.startHandshake()
                        val hostnameOk = HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.session)
                        tlsValid = hostnameOk
                        if (!hostnameOk) {
                            errorDetail = "TLS certificate hostname mismatch for $host"
                        } else {
                            reachable = true
                            val optionsMsg = buildOptionsProbe(host, config.transport, probeFromHost, ssl.localPort)
                            val startOpt = System.nanoTime()
                            ssl.getOutputStream().write(optionsMsg.toByteArray(Charsets.UTF_8))
                            ssl.getOutputStream().flush()
                            val buf = ByteArray(4096)
                            val n = runCatching { ssl.getInputStream().read(buf) }.getOrDefault(-1)
                            rttMs = ((System.nanoTime() - if (n > 0) startOpt else startNs) / 1_000_000L).coerceAtLeast(1L)
                            if (n > 0) {
                                optionsCode = SipProtocol.parse(String(buf, 0, n, Charsets.UTF_8))?.statusCode
                            }
                        }
                    }
                }.onFailure { err ->
                    if (tlsValid == null) tlsValid = false
                    errorDetail = err.localizedMessage ?: err.javaClass.simpleName
                }
            }

            SipTransport.WSS -> {
                runCatching {
                    val client = OkHttpClient.Builder()
                        .connectTimeout(5, TimeUnit.SECONDS)
                        .readTimeout(4, TimeUnit.SECONDS)
                        .build()
                    val latch = CountDownLatch(1)
                    val startNs = System.nanoTime()
                    val req = Request.Builder()
                        .url("wss://$host:$port")
                        .header("Sec-WebSocket-Protocol", "sip")
                        .build()
                    val ws = client.newWebSocket(req, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            reachable = true
                            tlsValid = true
                            rttMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                            webSocket.close(1000, "Connectivity probe complete")
                            latch.countDown()
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            errorDetail = t.localizedMessage ?: t.javaClass.simpleName
                            tlsValid = false
                            latch.countDown()
                        }
                    })
                    latch.await(6, TimeUnit.SECONDS)
                    ws.cancel()
                }.onFailure { err ->
                    errorDetail = err.localizedMessage ?: err.javaClass.simpleName
                }
            }
        }

        val summary = when {
            reachable && optionsCode != null -> "SIP server responded ($optionsCode) over ${config.transport.protocolToken} in ${rttMs}ms."
            reachable -> "${config.transport.protocolToken} transport reached $resolvedIp:$port (${rttMs ?: "?"}ms), no SIP OPTIONS reply."
            else -> "Unable to reach $host:$port over ${config.transport.protocolToken}: ${errorDetail ?: "Timeout"}."
        }

        SipConnectivityTestResult(
            host = host,
            port = port,
            transport = config.transport,
            dnsResolvedIp = resolvedIp,
            transportReachable = reachable,
            tlsCertificateValid = tlsValid,
            sipOptionsStatusCode = optionsCode,
            roundTripLatencyMs = rttMs,
            stunMappedAddress = stunMapped,
            natStatusLabel = natStatus,
            summary = summary,
        )
    }

    private fun buildOptionsProbe(
        host: String,
        transport: SipTransport,
        localIp: String,
        localPort: Int,
    ): String {
        val branch = SipProtocol.newBranch()
        val tag = SipProtocol.newTag()
        val callId = SipProtocol.newCallId(host)
        return buildString {
            append("OPTIONS sip:$host SIP/2.0\r\n")
            append("Via: SIP/2.0/${transport.protocolToken} $localIp:$localPort;branch=$branch;rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <sip:probe@$host>;tag=$tag\r\n")
            append("To: <sip:$host>\r\n")
            append("Call-ID: $callId\r\n")
            append("CSeq: 1 OPTIONS\r\n")
            append("Contact: <sip:probe@$localIp:$localPort>\r\n")
            append("Accept: application/sdp\r\n")
            append("User-Agent: ${SipProtocol.USER_AGENT}\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
    }

    private fun findLocalIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()
}
