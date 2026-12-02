package com.example.incall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioQualityManager
import com.example.audio.AudioQualityMode
import com.example.audio.AudioQualityState
import com.example.audio.ModeSwitchResult
import com.example.core.model.ActiveCallPhase
import com.example.core.model.ActiveCallState
import com.example.core.model.AudioRoute
import com.example.core.model.CallQualitySnapshot
import com.example.core.model.PostCallQualitySummary
import com.example.core.model.RtpStatsSnapshot
import com.example.core.quality.CallQualityCalculator
import com.example.settings.NetworkDiagnosticsCollector
import com.example.sip.SipEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class InCallViewModel(
    private val sipEngine: SipEngine,
    private val audioQualityManager: AudioQualityManager,
    private val diagnosticsCollector: NetworkDiagnosticsCollector,
    val postCallSummary: StateFlow<PostCallQualitySummary?>,
    private val onDismissPostCallSummary: () -> Unit,
) : ViewModel() {

    val activeCall: StateFlow<ActiveCallState> = sipEngine.activeCall
    val rtpStats: StateFlow<RtpStatsSnapshot> = sipEngine.rtpStats
    val networkChangeWarning: StateFlow<String?> = sipEngine.networkChangeWarning
    val audioQualityState: StateFlow<AudioQualityState> = audioQualityManager.state

    private val _audioModeFeedback = MutableStateFlow<String?>(null)
    val audioModeFeedback: StateFlow<String?> = _audioModeFeedback.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _liveQuality = MutableStateFlow(CallQualitySnapshot())
    val liveQuality: StateFlow<CallQualitySnapshot> = _liveQuality.asStateFlow()

    init {
        // Lightweight 1-second timer tick; only captures network diagnostics every 2s while a call is active
        viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val state = activeCall.value
                val connectedAt = state.connectedAtMillis
                _elapsedSeconds.value = if (connectedAt != null &&
                    (state.phase == ActiveCallPhase.CONNECTED || state.phase == ActiveCallPhase.HOLD)
                ) {
                    ((System.currentTimeMillis() - connectedAt) / 1000L).coerceAtLeast(0L)
                } else {
                    0L
                }

                if (state.isActive && tick % 2 == 0) {
                    val diag = diagnosticsCollector.captureSnapshot(sipEngine.stunMappedAddress.value)
                    _liveQuality.value = CallQualityCalculator.buildLiveSnapshot(
                        activeCall = state,
                        rtpStats = rtpStats.value,
                        sipRegState = sipEngine.registrationState.value,
                        diagnostics = diag,
                        networkChangeWarning = sipEngine.networkChangeWarning.value,
                        defaultRouteLabel = state.routeLabel,
                    )
                }
                tick++
                delay(1000L)
            }
        }
    }

    fun selectAudioQualityMode(mode: AudioQualityMode): ModeSwitchResult {
        val result = audioQualityManager.selectMode(
            requestedMode = mode,
            isCallActive = activeCall.value.isActive,
        )
        _audioModeFeedback.value = when (result) {
            is ModeSwitchResult.Applied -> result.midCallCodecNote ?: when (result.mode) {
                AudioQualityMode.NORMAL -> "Switched to Normal Quality (Free) without interrupting the call."
                AudioQualityMode.ULTRA -> "Ultra Quality Audio active on this SIP call."
            }
            is ModeSwitchResult.RequiresPremium -> result.reason
        }
        return result
    }

    fun clearAudioModeFeedback() {
        _audioModeFeedback.value = null
    }

    fun dismissAudioDowngradeNotice() {
        audioQualityManager.dismissDowngradeNotice()
    }

    fun answer() = sipEngine.answerIncomingCall()
    fun reject() = sipEngine.rejectIncomingCall()
    fun endCall() = sipEngine.endActiveCall()
    fun toggleMute() = sipEngine.toggleMute()
    fun toggleHold() = sipEngine.toggleHold()
    fun setAudioRoute(route: AudioRoute) = sipEngine.setAudioRoute(route)
    fun sendDtmf(digit: Char) = sipEngine.sendDtmf(digit)
    fun transferCall(targetNumberOrUri: String) = sipEngine.transferCall(targetNumberOrUri)
    fun clearNetworkWarning() = sipEngine.clearNetworkChangeWarning()
    fun dismissPostCallSummary() = onDismissPostCallSummary()
}
