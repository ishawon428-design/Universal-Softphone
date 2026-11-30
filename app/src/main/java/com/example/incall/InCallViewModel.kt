package com.example.incall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.ActiveCallPhase
import com.example.core.model.ActiveCallState
import com.example.core.model.AudioRoute
import com.example.core.model.RtpStatsSnapshot
import com.example.sip.SipEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class InCallViewModel(
    private val sipEngine: SipEngine,
) : ViewModel() {

    val activeCall: StateFlow<ActiveCallState> = sipEngine.activeCall
    val rtpStats: StateFlow<RtpStatsSnapshot> = sipEngine.rtpStats

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    init {
        viewModelScope.launch {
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
                delay(1000L)
            }
        }
    }

    fun answer() = sipEngine.answerIncomingCall()
    fun reject() = sipEngine.rejectIncomingCall()
    fun endCall() = sipEngine.endActiveCall()
    fun toggleMute() = sipEngine.toggleMute()
    fun toggleHold() = sipEngine.toggleHold()
    fun setAudioRoute(route: AudioRoute) = sipEngine.setAudioRoute(route)
    fun sendDtmf(digit: Char) = sipEngine.sendDtmf(digit)
}
