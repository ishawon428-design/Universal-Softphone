package com.example.core.quality

import com.example.core.model.ActiveCallPhase
import com.example.core.model.ActiveCallState
import com.example.core.model.CallQualitySnapshot
import com.example.core.model.CallQualityTier
import com.example.core.model.NetworkDiagnosticsSnapshot
import com.example.core.model.PostCallQualitySummary
import com.example.core.model.RtpStatsSnapshot
import com.example.core.model.SipRegistrationState

/**
 * Computes real-time and post-call quality indicators strictly from actual measured metrics.
 * Never fabricates latency, jitter, packet loss, or signal bars — unavailable inputs are
 * clearly classified and reported as unavailable.
 */
object CallQualityCalculator {

    /**
     * Evaluates voice quality tier using ITU-T G.107 / VoIP industry thresholds:
     * - Excellent: loss < 1%, jitter < 15ms, rtt < 150ms
     * - Good:      loss < 3%, jitter < 30ms, rtt < 250ms
     * - Fair:      loss < 6%, jitter < 60ms, rtt < 400ms
     * - Poor:      exceeds Fair thresholds or offline
     *
     * If none of (rttMs, jitterMs, packetLossPercent, signalLevelBars) are measurable,
     * returns CallQualityTier.UNAVAILABLE.
     */
    fun evaluateTier(
        isConnected: Boolean,
        rttMs: Long?,
        jitterMs: Double?,
        packetLossPercent: Double?,
        signalLevelBars: Int?,
    ): Pair<CallQualityTier, String> {
        if (!isConnected) {
            return CallQualityTier.POOR to "Device is offline — no active network route."
        }

        val hasMediaOrRtt = rttMs != null || jitterMs != null || packetLossPercent != null
        if (!hasMediaOrRtt && signalLevelBars == null) {
            return CallQualityTier.UNAVAILABLE to "No live RTT, RTP jitter, packet loss, or signal metrics available yet."
        }

        var worstRank = 0 // 0=Excellent, 1=Good, 2=Fair, 3=Poor
        val reasons = mutableListOf<String>()

        if (packetLossPercent != null) {
            val rank = when {
                packetLossPercent < 1.0 -> 0
                packetLossPercent < 3.0 -> 1
                packetLossPercent < 6.0 -> 2
                else -> 3
            }
            if (rank > worstRank) worstRank = rank
            if (rank >= 2) reasons.add("packet loss %.1f%%".format(packetLossPercent))
        }

        if (jitterMs != null) {
            val rank = when {
                jitterMs < 15.0 -> 0
                jitterMs < 30.0 -> 1
                jitterMs < 60.0 -> 2
                else -> 3
            }
            if (rank > worstRank) worstRank = rank
            if (rank >= 2) reasons.add("jitter %.1f ms".format(jitterMs))
        }

        if (rttMs != null) {
            val rank = when {
                rttMs < 150L -> 0
                rttMs < 250L -> 1
                rttMs < 400L -> 2
                else -> 3
            }
            if (rank > worstRank) worstRank = rank
            if (rank >= 2) reasons.add("RTT ${rttMs}ms")
        }

        if (!hasMediaOrRtt && signalLevelBars != null) {
            worstRank = when {
                signalLevelBars >= 4 -> 0
                signalLevelBars == 3 -> 1
                signalLevelBars == 2 -> 2
                else -> 3
            }
            if (worstRank >= 2) reasons.add("weak radio signal ($signalLevelBars/4)")
        }

        val tier = when (worstRank) {
            0 -> CallQualityTier.EXCELLENT
            1 -> CallQualityTier.GOOD
            2 -> CallQualityTier.FAIR
            else -> CallQualityTier.POOR
        }

        val explanation = when {
            reasons.isNotEmpty() -> "Degraded due to ${reasons.joinToString(", ")}."
            hasMediaOrRtt -> "All measured signaling/media metrics are within ${tier.label.lowercase()} VoIP thresholds."
            else -> "Estimated from radio signal strength ($signalLevelBars/4); media metrics available during active SIP calls."
        }

        return tier to explanation
    }

    fun buildLiveSnapshot(
        activeCall: ActiveCallState,
        rtpStats: RtpStatsSnapshot,
        sipRegState: SipRegistrationState,
        diagnostics: NetworkDiagnosticsSnapshot,
        networkChangeWarning: String?,
        defaultRouteLabel: String,
    ): CallQualitySnapshot {
        val measuredRtt = activeCall.signalingRttMs
            ?: (sipRegState as? SipRegistrationState.Registered)?.measuredRttMs
        val measuredJitter = if (rtpStats.isMediaActive) rtpStats.jitterMs else null
        val measuredLoss = if (rtpStats.isMediaActive) rtpStats.packetLossPercent else null

        val (tier, explanation) = evaluateTier(
            isConnected = diagnostics.isConnected,
            rttMs = measuredRtt,
            jitterMs = measuredJitter,
            packetLossPercent = measuredLoss,
            signalLevelBars = diagnostics.signalLevelBars,
        )

        val regStatusLabel = when (sipRegState) {
            is SipRegistrationState.Registered -> "Registered (${sipRegState.transport.protocolToken})"
            is SipRegistrationState.Registering -> "Registering (${sipRegState.transport.protocolToken})"
            is SipRegistrationState.Failed -> "Failed (${sipRegState.responseCode ?: "Transport"})"
            is SipRegistrationState.Unregistered -> "Unregistered"
            is SipRegistrationState.Unconfigured -> "Not Configured"
        }

        val connectionStatus = when {
            !diagnostics.isConnected -> "Offline"
            activeCall.phase == ActiveCallPhase.CONNECTED -> "In Call (Media ${if (rtpStats.isMediaActive) "Active" else "Negotiating"})"
            activeCall.phase == ActiveCallPhase.HOLD -> "In Call (On Hold)"
            activeCall.isActive -> activeCall.phase.name.replace('_', ' ')
            else -> "Online • Idle"
        }

        return CallQualitySnapshot(
            tier = tier,
            connectionStatus = connectionStatus,
            networkType = diagnostics.networkType,
            activeRouteLabel = activeCall.routeLabel.ifBlank { defaultRouteLabel },
            sipRegistrationStatus = regStatusLabel,
            activeCodec = rtpStats.codec ?: activeCall.codecName,
            rttMs = measuredRtt,
            jitterMs = measuredJitter,
            packetLossPercent = measuredLoss,
            signalSummary = diagnostics.signalSummary,
            networkChangeWarning = networkChangeWarning,
            explanation = explanation,
        )
    }

    fun buildPostCallSummary(
        callId: String,
        remoteDisplay: String,
        routeLabel: String,
        durationSeconds: Long,
        codec: String?,
        rttMs: Long?,
        jitterMs: Double?,
        packetLossPercent: Double?,
        diagnostics: NetworkDiagnosticsSnapshot,
        hadNetworkChangeWarning: Boolean,
        sipResponseCode: Int?,
    ): PostCallQualitySummary {
        val (tier, _) = evaluateTier(
            isConnected = diagnostics.isConnected || durationSeconds > 0L,
            rttMs = rttMs,
            jitterMs = jitterMs,
            packetLossPercent = packetLossPercent,
            signalLevelBars = diagnostics.signalLevelBars,
        )
        return PostCallQualitySummary(
            callId = callId,
            remoteDisplay = remoteDisplay,
            routeLabel = routeLabel,
            durationSeconds = durationSeconds,
            codec = codec,
            rttMs = rttMs,
            jitterMs = jitterMs,
            packetLossPercent = packetLossPercent,
            networkType = diagnostics.networkType,
            signalSummary = diagnostics.signalSummary,
            tier = tier,
            hadNetworkChangeWarning = hadNetworkChangeWarning,
            sipResponseCode = sipResponseCode,
        )
    }
}
