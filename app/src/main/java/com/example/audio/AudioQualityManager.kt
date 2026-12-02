package com.example.audio

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.example.billing.LicenseEntitlement
import com.example.billing.PremiumFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Abstraction over Android hardware AudioEffect handles so unit/Robolectric tests can verify
 * lifecycle, mid-call toggling, anti-duplication, and release semantics deterministically.
 */
interface HardwareAudioEffectBridge {
    fun probeCapabilities(): HardwareAudioCapabilities
    fun attach(audioSessionId: Int, mode: AudioQualityMode): HardwareEffectAttachment
    fun updateMode(attachment: HardwareEffectAttachment, mode: AudioQualityMode): HardwareEffectAttachment
    fun release(attachment: HardwareEffectAttachment?)
}

data class HardwareEffectAttachment(
    val audioSessionId: Int,
    val aec: AcousticEchoCanceler? = null,
    val ns: NoiseSuppressor? = null,
    val agc: AutomaticGainControl? = null,
    val aecActive: Boolean = false,
    val nsActive: Boolean = false,
    val agcActive: Boolean = false,
)

class AndroidHardwareAudioEffectBridge : HardwareAudioEffectBridge {
    override fun probeCapabilities(): HardwareAudioCapabilities {
        val aec = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)
        val ns = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
        val agc = runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)
        val lowLatency = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        return HardwareAudioCapabilities(
            hardwareAecSupported = aec,
            hardwareNsSupported = ns,
            hardwareAgcSupported = agc,
            lowLatencyAudioTrackSupported = lowLatency,
            opusRtpSupported = false,
            opusStatusNote = "Opus RTP requires native libopus NDK; G.722 (16 kHz wideband), G.711 A-law, and G.711 μ-law are operational.",
        )
    }

    override fun attach(audioSessionId: Int, mode: AudioQualityMode): HardwareEffectAttachment {
        if (audioSessionId <= 0) return HardwareEffectAttachment(audioSessionId)
        val aec = if (runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)) {
            runCatching {
                AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        } else {
            null
        }
        val ns = if (runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)) {
            runCatching {
                NoiseSuppressor.create(audioSessionId)?.apply { enabled = (mode == AudioQualityMode.ULTRA) }
            }.getOrNull()
        } else {
            null
        }
        val agc = if (runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)) {
            runCatching {
                AutomaticGainControl.create(audioSessionId)?.apply { enabled = (mode == AudioQualityMode.ULTRA) }
            }.getOrNull()
        } else {
            null
        }
        return HardwareEffectAttachment(
            audioSessionId = audioSessionId,
            aec = aec,
            ns = ns,
            agc = agc,
            aecActive = runCatching { aec?.enabled == true }.getOrDefault(false),
            nsActive = runCatching { ns?.enabled == true }.getOrDefault(false),
            agcActive = runCatching { agc?.enabled == true }.getOrDefault(false),
        )
    }

    override fun updateMode(
        attachment: HardwareEffectAttachment,
        mode: AudioQualityMode,
    ): HardwareEffectAttachment {
        val enableUltraEffects = mode == AudioQualityMode.ULTRA
        runCatching { attachment.aec?.enabled = true }
        runCatching { attachment.ns?.enabled = enableUltraEffects }
        runCatching { attachment.agc?.enabled = enableUltraEffects }
        return attachment.copy(
            aecActive = runCatching { attachment.aec?.enabled == true }.getOrDefault(false),
            nsActive = runCatching { attachment.ns?.enabled == true }.getOrDefault(false),
            agcActive = runCatching { attachment.agc?.enabled == true }.getOrDefault(false),
        )
    }

    override fun release(attachment: HardwareEffectAttachment?) {
        if (attachment == null) return
        runCatching { attachment.aec?.enabled = false; attachment.aec?.release() }
        runCatching { attachment.ns?.enabled = false; attachment.ns?.release() }
        runCatching { attachment.agc?.enabled = false; attachment.agc?.release() }
    }
}

/**
 * Dedicated AudioQualityManager coordinating Universal Softphone's Dual Audio Engine:
 * - Enforces Firebase-verified Premium entitlement for ULTRA QUALITY (never trusts unverified toggles).
 * - Supports seamless mid-call NORMAL <-> ULTRA switching without dropping SIP calls or resetting routing.
 * - Handles mid-call Premium expiration gracefully: downgrades to NORMAL without disconnecting the call.
 * - Coordinates hardware Android AudioEffects (AEC/NS/AGC) and software Kotlin DSP with strict anti-duplication.
 * - Keeps SIP audio DSP strictly separate from native SIM/eSIM cellular calls.
 */
class AudioQualityManager(
    entitlementFlow: Flow<LicenseEntitlement>,
    private val effectBridge: HardwareAudioEffectBridge = AndroidHardwareAudioEffectBridge(),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    initialEntitlement: LicenseEntitlement = (entitlementFlow as? StateFlow<LicenseEntitlement>)?.value ?: LicenseEntitlement(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val capabilities: HardwareAudioCapabilities = effectBridge.probeCapabilities()

    @Volatile
    private var currentAttachment: HardwareEffectAttachment? = null

    @Volatile
    private var activeCodecName: String? = null

    @Volatile
    private var activePcmSampleRateHz: Int? = null

    @Volatile
    private var latestEntitlement: LicenseEntitlement = initialEntitlement

    @Volatile
    private var currentDspConfig: DspFrameConfig = DspFrameConfig(mode = AudioQualityMode.NORMAL)

    private val _state = MutableStateFlow(
        AudioQualityState(
            activeMode = AudioQualityMode.NORMAL,
            isPremiumEntitled = initialEntitlement.hasFeatureAccess(
                PremiumFeature.ULTRA_AUDIO_ENGINE,
                nowProvider(),
            ),
            capabilities = capabilities,
            runtimeStatus = buildRuntimeStatus(AudioQualityMode.NORMAL, null),
        )
    )
    val state: StateFlow<AudioQualityState> = _state.asStateFlow()

    init {
        scope.launch {
            entitlementFlow.collect { entitlement ->
                onEntitlementUpdated(entitlement)
            }
        }
    }

    /**
     * Exposed for direct deterministic verification in tests and live entitlement observer updates.
     * If Premium expires/revokes while Ultra is active during a call, smoothly downgrades to Normal
     * without disconnecting the call.
     */
    @Synchronized
    fun onEntitlementUpdated(entitlement: LicenseEntitlement) {
        latestEntitlement = entitlement
        val entitled = entitlement.hasFeatureAccess(PremiumFeature.ULTRA_AUDIO_ENGINE, nowProvider())
        val current = _state.value

        if (!entitled && current.activeMode == AudioQualityMode.ULTRA) {
            // Safe mid-call downgrade: NEVER disconnect the active call!
            val updatedAttachment = currentAttachment?.let { effectBridge.updateMode(it, AudioQualityMode.NORMAL) }
            currentAttachment = updatedAttachment
            val runtime = buildRuntimeStatus(AudioQualityMode.NORMAL, updatedAttachment)
            currentDspConfig = buildDspFrameConfig(AudioQualityMode.NORMAL, updatedAttachment)
            _state.value = current.copy(
                activeMode = AudioQualityMode.NORMAL,
                isPremiumEntitled = false,
                runtimeStatus = runtime,
                downgradeNotice = "Premium subscription expired or revoked — safely switched to Normal Quality without interrupting your call.",
            )
        } else {
            _state.value = current.copy(
                isPremiumEntitled = entitled,
                downgradeNotice = if (entitled) null else current.downgradeNotice,
            )
        }
    }

    /**
     * Switches between NORMAL QUALITY (Free) and ULTRA QUALITY (Premium Only).
     * Safe to invoke before a call OR live during an active SIP call without disconnecting.
     */
    @Synchronized
    fun selectMode(requestedMode: AudioQualityMode, isCallActive: Boolean = false): ModeSwitchResult {
        val entitled = latestEntitlement.hasFeatureAccess(PremiumFeature.ULTRA_AUDIO_ENGINE, nowProvider())

        if (requestedMode == AudioQualityMode.ULTRA && !entitled) {
            // Strict server/entitlement enforcement: never activate Ultra for Free or expired accounts
            _state.value = _state.value.copy(
                activeMode = AudioQualityMode.NORMAL,
                isPremiumEntitled = false,
                runtimeStatus = buildRuntimeStatus(AudioQualityMode.NORMAL, currentAttachment),
            )
            currentDspConfig = buildDspFrameConfig(AudioQualityMode.NORMAL, currentAttachment)
            return ModeSwitchResult.RequiresPremium(
                reason = "Ultra Quality Audio requires an active Premium subscription."
            )
        }

        val updatedAttachment = currentAttachment?.let { effectBridge.updateMode(it, requestedMode) }
        currentAttachment = updatedAttachment
        val runtime = buildRuntimeStatus(requestedMode, updatedAttachment)
        currentDspConfig = buildDspFrameConfig(requestedMode, updatedAttachment)

        _state.value = _state.value.copy(
            activeMode = requestedMode,
            isPremiumEntitled = entitled,
            runtimeStatus = runtime,
            downgradeNotice = null,
        )

        val codecNote = if (isCallActive && requestedMode == AudioQualityMode.ULTRA && activePcmSampleRateHz == 8000) {
            "Ultra DSP, noise suppression, adaptive jitter buffer & PLC active immediately. Wideband G.722 (16 kHz) applies on next call or re-INVITE."
        } else {
            null
        }
        return ModeSwitchResult.Applied(mode = requestedMode, midCallCodecNote = codecNote)
    }

    fun dismissDowngradeNotice() {
        _state.value = _state.value.copy(downgradeNotice = null)
    }

    /**
     * Returns the current lock-free DSP frame configuration read by [com.example.sip.RtpAudioEngine]
     * at every 20 ms frame boundary.
     */
    fun currentDspFrameConfig(): DspFrameConfig = currentDspConfig

    /**
     * Codec preference order for outgoing SDP offers / incoming SDP answers.
     * - ULTRA (when Premium active): G.722 (16 kHz wideband) -> PCMA -> PCMU.
     * - NORMAL (or Free): PCMU -> PCMA.
     */
    fun preferredCodecsForNewCall(): List<SupportedSipCodec> {
        val effectiveMode = effectiveActiveMode()
        return if (effectiveMode == AudioQualityMode.ULTRA) {
            SupportedSipCodec.ULTRA_PREFERENCE
        } else {
            SupportedSipCodec.NORMAL_PREFERENCE
        }
    }

    fun shouldPreferWideband(): Boolean = effectiveActiveMode() == AudioQualityMode.ULTRA

    fun effectiveActiveMode(): AudioQualityMode {
        val entitled = latestEntitlement.hasFeatureAccess(PremiumFeature.ULTRA_AUDIO_ENGINE, nowProvider())
        return if (_state.value.activeMode == AudioQualityMode.ULTRA && entitled) {
            AudioQualityMode.ULTRA
        } else {
            AudioQualityMode.NORMAL
        }
    }

    /**
     * Attaches Android hardware AudioEffects (AEC/NS/AGC) to the active AudioRecord session ID.
     * Called by [com.example.sip.RtpAudioEngine] when SIP media starts.
     */
    @Synchronized
    fun attachToRecordingSession(
        audioSessionId: Int,
        codecName: String?,
        pcmSampleRateHz: Int,
    ) {
        releaseSessionEffectsInternal()
        activeCodecName = codecName
        activePcmSampleRateHz = pcmSampleRateHz
        val mode = effectiveActiveMode()
        val attachment = effectBridge.attach(audioSessionId, mode)
        currentAttachment = attachment
        currentDspConfig = buildDspFrameConfig(mode, attachment)
        _state.value = _state.value.copy(
            activeMode = mode,
            runtimeStatus = buildRuntimeStatus(mode, attachment),
        )
    }

    /**
     * Updates active codec metadata when RTP starts (even if microphone permission is unavailable).
     */
    @Synchronized
    fun updateActiveMediaInfo(codecName: String?, pcmSampleRateHz: Int?) {
        activeCodecName = codecName
        activePcmSampleRateHz = pcmSampleRateHz
        val mode = effectiveActiveMode()
        _state.value = _state.value.copy(
            runtimeStatus = buildRuntimeStatus(mode, currentAttachment),
        )
    }

    /**
     * Releases all temporary Android hardware AudioEffect handles cleanly when the SIP call ends.
     */
    @Synchronized
    fun releaseSessionEffects() {
        releaseSessionEffectsInternal()
        activeCodecName = null
        activePcmSampleRateHz = null
        val mode = effectiveActiveMode()
        currentDspConfig = buildDspFrameConfig(mode, null)
        _state.value = _state.value.copy(
            runtimeStatus = buildRuntimeStatus(mode, null),
        )
    }

    private fun releaseSessionEffectsInternal() {
        effectBridge.release(currentAttachment)
        currentAttachment = null
    }

    private fun buildDspFrameConfig(
        mode: AudioQualityMode,
        attachment: HardwareEffectAttachment?,
    ): DspFrameConfig = DspFrameConfig(
        mode = mode,
        hardwareNsActive = attachment?.nsActive == true,
        hardwareAgcActive = attachment?.agcActive == true,
    )

    private fun buildRuntimeStatus(
        mode: AudioQualityMode,
        attachment: HardwareEffectAttachment?,
    ): AudioDspRuntimeStatus {
        val isUltra = mode == AudioQualityMode.ULTRA
        val hwNs = attachment?.nsActive == true
        return AudioDspRuntimeStatus(
            activeMode = mode,
            hardwareAecActive = attachment?.aecActive == true,
            hardwareNsActive = hwNs,
            hardwareAgcActive = attachment?.agcActive == true,
            softwareWindHpfActive = isUltra,
            // Anti-duplication: software noise gate runs ONLY if Ultra is active AND hardware NS is not active
            softwareNoiseGateActive = isUltra && !hwNs,
            softwareVoiceClarityEqActive = isUltra,
            softwareSoftLimiterActive = isUltra,
            adaptiveJitterBufferActive = isUltra,
            plcActive = isUltra,
            activeCodec = activeCodecName,
            pcmSampleRateHz = activePcmSampleRateHz,
        )
    }
}
