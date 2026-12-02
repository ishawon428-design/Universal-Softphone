package com.example.sip

import com.example.audio.SupportedSipCodec
import java.security.MessageDigest
import java.util.UUID

data class SipMessage(
    val isRequest: Boolean,
    val method: String = "",
    val requestUri: String = "",
    val statusCode: Int = 0,
    val reasonPhrase: String = "",
    val headers: Map<String, List<String>> = emptyMap(),
    val body: String = "",
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    fun headerValues(name: String): List<String> =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: emptyList()

    val callId: String get() = header("Call-ID") ?: header("i") ?: ""
    val cseq: String get() = header("CSeq") ?: ""
    val cseqNumber: Int get() = cseq.trim().substringBefore(" ").toIntOrNull() ?: 1
    val cseqMethod: String get() = cseq.trim().substringAfter(" ", "").trim()
    val fromHeader: String get() = header("From") ?: header("f") ?: ""
    val toHeader: String get() = header("To") ?: header("t") ?: ""
    val viaHeader: String get() = header("Via") ?: header("v") ?: ""
    val expiresSeconds: Int?
        get() = header("Expires")?.trim()?.toIntOrNull()
            ?: header("Contact")?.let { Regex("expires=(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull() }
}

data class DigestChallenge(
    val realm: String,
    val nonce: String,
    val qop: String?,
    val opaque: String?,
    val algorithm: String,
    val isProxy: Boolean,
)

data class SdpMediaEndpoint(
    val remoteIp: String,
    val remotePort: Int,
    val payloadType: Int,
    val codecName: String,
    val telephoneEventPayloadType: Int?,
    val direction: String,
)

object SipProtocol {
    const val USER_AGENT = "UniversalSoftphone/1.0 (UniPhone; Android)"

    fun newBranch(): String = "z9hG4bK-${UUID.randomUUID().toString().replace("-", "").take(16)}"
    fun newTag(): String = UUID.randomUUID().toString().replace("-", "").take(12)
    fun newCallId(domain: String): String = "${UUID.randomUUID().toString().replace("-", "")}@$domain"

    fun parse(raw: String): SipMessage? {
        val normalized = raw.replace("\r\n", "\n")
        val separatorIdx = normalized.indexOf("\n\n")
        val headPart = if (separatorIdx >= 0) normalized.substring(0, separatorIdx) else normalized
        val bodyPart = if (separatorIdx >= 0) normalized.substring(separatorIdx + 2) else ""

        val lines = headPart.split("\n").filter { it.isNotBlank() }
        if (lines.isEmpty()) return null

        val startLine = lines.first().trim()
        val headers = linkedMapOf<String, MutableList<String>>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim()
                val value = line.substring(colon + 1).trim()
                headers.getOrPut(key) { mutableListOf() }.add(value)
            }
        }

        return if (startLine.startsWith("SIP/2.0", ignoreCase = true)) {
            val parts = startLine.split(" ", limit = 3)
            val code = parts.getOrNull(1)?.toIntOrNull() ?: return null
            val reason = parts.getOrNull(2) ?: ""
            SipMessage(
                isRequest = false,
                statusCode = code,
                reasonPhrase = reason,
                headers = headers,
                body = bodyPart,
            )
        } else {
            val parts = startLine.split(" ")
            if (parts.size < 3 || !parts[2].startsWith("SIP/", ignoreCase = true)) return null
            SipMessage(
                isRequest = true,
                method = parts[0].uppercase(),
                requestUri = parts[1],
                headers = headers,
                body = bodyPart,
            )
        }
    }

    fun parseDigestChallenge(message: SipMessage): DigestChallenge? {
        val proxyHeader = message.header("Proxy-Authenticate")
        val wwwHeader = message.header("WWW-Authenticate")
        val raw = proxyHeader ?: wwwHeader ?: return null
        if (!raw.trimStart().startsWith("Digest", ignoreCase = true)) return null

        val params = mutableMapOf<String, String>()
        val regex = Regex("""([a-zA-Z0-9_-]+)=("([^"]*)"|([^,\s]+))""")
        regex.findAll(raw).forEach { m ->
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[3].ifEmpty { m.groupValues[4] }
            params[key] = value
        }

        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        return DigestChallenge(
            realm = realm,
            nonce = nonce,
            qop = params["qop"]?.split(",")?.map { it.trim() }?.firstOrNull { it.equals("auth", ignoreCase = true) },
            opaque = params["opaque"],
            algorithm = params["algorithm"] ?: "MD5",
            isProxy = proxyHeader != null,
        )
    }

    fun buildAuthorizationHeader(
        challenge: DigestChallenge,
        username: String,
        password: String,
        method: String,
        digestUri: String,
        nc: String = "00000001",
    ): Pair<String, String> {
        val hashAlg = if (challenge.algorithm.startsWith("SHA-256", ignoreCase = true)) "SHA-256" else "MD5"
        val ha1 = hashHex(hashAlg, "$username:${challenge.realm}:$password")
        val ha2 = hashHex(hashAlg, "$method:$digestUri")

        val cnonce = UUID.randomUUID().toString().replace("-", "").take(16)
        val response = if (challenge.qop != null) {
            hashHex(hashAlg, "$ha1:${challenge.nonce}:$nc:$cnonce:${challenge.qop}:$ha2")
        } else {
            hashHex(hashAlg, "$ha1:${challenge.nonce}:$ha2")
        }

        val headerName = if (challenge.isProxy) "Proxy-Authorization" else "Authorization"
        val value = buildString {
            append("Digest username=\"$username\", ")
            append("realm=\"${challenge.realm}\", ")
            append("nonce=\"${challenge.nonce}\", ")
            append("uri=\"$digestUri\", ")
            append("algorithm=${challenge.algorithm}, ")
            if (challenge.qop != null) {
                append("qop=${challenge.qop}, ")
                append("nc=$nc, ")
                append("cnonce=\"$cnonce\", ")
            }
            if (!challenge.opaque.isNullOrBlank()) {
                append("opaque=\"${challenge.opaque}\", ")
            }
            append("response=\"$response\"")
        }
        return headerName to value
    }

    fun buildSdpOffer(
        localIp: String,
        localRtpPort: Int,
        direction: String = "sendrecv",
        preferredCodecs: List<SupportedSipCodec> = SupportedSipCodec.NORMAL_PREFERENCE,
    ): String {
        val codecs = preferredCodecs.ifEmpty { SupportedSipCodec.NORMAL_PREFERENCE }.distinct()
        val payloadList = codecs.joinToString(" ") { it.payloadType.toString() }
        val sessionId = System.currentTimeMillis() / 1000L
        return buildString {
            append("v=0\r\n")
            append("o=UniversalSoftphone $sessionId $sessionId IN IP4 $localIp\r\n")
            append("s=Universal Softphone Session\r\n")
            append("c=IN IP4 $localIp\r\n")
            append("t=0 0\r\n")
            append("m=audio $localRtpPort RTP/AVP $payloadList 101\r\n")
            codecs.forEach { codec ->
                append("a=rtpmap:${codec.payloadType} ${codec.sdpRtpmap}\r\n")
            }
            append("a=rtpmap:101 telephone-event/8000\r\n")
            append("a=fmtp:101 0-16\r\n")
            append("a=ptime:20\r\n")
            append("a=$direction\r\n")
        }
    }

    fun parseSdp(
        sdp: String,
        preferWideband: Boolean = false,
    ): SdpMediaEndpoint? {
        if (sdp.isBlank()) return null
        val lines = sdp.replace("\r\n", "\n").split("\n").map { it.trim() }
        var connectionIp: String? = null
        var audioPort: Int? = null
        var offeredPayloads: List<Int> = emptyList()
        var telephoneEventPt: Int? = null
        var direction = "sendrecv"
        val rtpmap = mutableMapOf<Int, String>()

        for (line in lines) {
            when {
                line.startsWith("c=IN IP4 ") -> {
                    connectionIp = line.removePrefix("c=IN IP4 ").substringBefore("/").trim()
                }
                line.startsWith("m=audio ") -> {
                    val parts = line.split(" ")
                    audioPort = parts.getOrNull(1)?.toIntOrNull()
                    offeredPayloads = parts.drop(3).mapNotNull { it.toIntOrNull() }
                }
                line.startsWith("a=rtpmap:") -> {
                    val rest = line.removePrefix("a=rtpmap:")
                    val pt = rest.substringBefore(" ").toIntOrNull()
                    val codec = rest.substringAfter(" ", "")
                    if (pt != null) {
                        rtpmap[pt] = codec
                        if (codec.startsWith("telephone-event", ignoreCase = true)) {
                            telephoneEventPt = pt
                        }
                    }
                }
                line == "a=sendonly" -> direction = "sendonly"
                line == "a=recvonly" -> direction = "recvonly"
                line == "a=inactive" -> direction = "inactive"
                line == "a=sendrecv" -> direction = "sendrecv"
            }
        }

        val ip = connectionIp ?: return null
        val port = audioPort ?: return null

        // Negotiate ONLY mutually supported codecs (never force an unsupported codec)
        val chosenPt = if (preferWideband) {
            when {
                9 in offeredPayloads -> 9
                8 in offeredPayloads -> 8
                0 in offeredPayloads -> 0
                else -> offeredPayloads.firstOrNull() ?: 0
            }
        } else {
            when {
                0 in offeredPayloads -> 0
                8 in offeredPayloads -> 8
                9 in offeredPayloads -> 9
                else -> offeredPayloads.firstOrNull() ?: 0
            }
        }
        val codecName = when (chosenPt) {
            9 -> SupportedSipCodec.G722.displayName
            0 -> SupportedSipCodec.PCMU.displayName
            8 -> SupportedSipCodec.PCMA.displayName
            else -> rtpmap[chosenPt] ?: "PT $chosenPt"
        }

        return SdpMediaEndpoint(
            remoteIp = ip,
            remotePort = port,
            payloadType = chosenPt,
            codecName = codecName,
            telephoneEventPayloadType = telephoneEventPt,
            direction = direction,
        )
    }

    fun extractUriFromHeader(headerValue: String): String {
        val angleMatch = Regex("<([^>]+)>").find(headerValue)
        return angleMatch?.groupValues?.get(1)
            ?: headerValue.substringBefore(";").trim()
    }

    fun extractDisplayNameFromHeader(headerValue: String): String? {
        val quoted = Regex("\"([^\"]+)\"").find(headerValue)?.groupValues?.get(1)
        if (!quoted.isNullOrBlank()) return quoted
        val beforeAngle = headerValue.substringBefore("<").trim()
        return beforeAngle.takeIf { it.isNotBlank() && !it.startsWith("sip:", ignoreCase = true) }
    }

    fun extractUserFromUri(uri: String): String {
        val noScheme = uri.removePrefix("sip:").removePrefix("sips:")
        return noScheme.substringBefore("@").substringBefore(";")
    }

    fun extractTag(headerValue: String): String? =
        Regex("tag=([^;\\s]+)", RegexOption.IGNORE_CASE).find(headerValue)?.groupValues?.get(1)

    /**
     * Builds an RFC 3515 in-dialog SIP REFER request for genuine blind call transfer.
     */
    fun buildReferRequest(
        requestUri: String,
        transportToken: String,
        contactHost: String,
        contactPort: Int,
        localAor: String,
        localTag: String,
        remoteUri: String,
        remoteTag: String?,
        callId: String,
        cseq: Int,
        referToUri: String,
    ): String {
        val toLine = if (remoteTag != null) "<$remoteUri>;tag=$remoteTag" else "<$remoteUri>"
        return buildString {
            append("REFER $requestUri SIP/2.0\r\n")
            append("Via: SIP/2.0/$transportToken $contactHost:$contactPort;branch=${newBranch()};rport\r\n")
            append("Max-Forwards: 70\r\n")
            append("From: <$localAor>;tag=$localTag\r\n")
            append("To: $toLine\r\n")
            append("Call-ID: $callId\r\n")
            append("CSeq: $cseq REFER\r\n")
            append("Contact: <$localAor;transport=${transportToken.lowercase()}>\r\n")
            append("Refer-To: <$referToUri>\r\n")
            append("Referred-By: <$localAor>\r\n")
            append("User-Agent: $USER_AGENT\r\n")
            append("Content-Length: 0\r\n\r\n")
        }
    }

    private fun hashHex(algorithm: String, input: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
