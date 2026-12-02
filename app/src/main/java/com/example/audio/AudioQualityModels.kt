package com.example.audio

/**
 * Exactly two user-selectable SIP audio processing modes.
 * Native SIM/eSIM calls use the Android Telecom / baseband modem path and are never modified here.
 */
enum class AudioQualityMode(
    val displayTitle: String,
    val badgeLabel: String,
    val tierTag: String,
) {
    NORMAL(
        displayTitle = "NORMAL QUALITY",
        badgeLabel = "Normal",
        tierTag = "FREE",
    ),
    ULTRA(
        displayTitle = "ULTRA QUALITY",
        badgeLabel = "Ultra Active",
        tierTag = "PREMIUM",
    ),
}

/**
 * Codecs genuinely implemented and operational in the Universal Softphone RTP media engine.
 *
 * NOTE (RFC 3551 Section 4.5.2): G.722 samples audio at 16,000 Hz wideband PCM (320 samples / 20 ms),
 * while its RTP clock rate in SDP and timestamp increment is 8,000 Hz (160 ticks / 20 ms).
 */
enum class SupportedSipCodec(
    val payloadType: Int,
    val sdpRtpmap: String,
    val rtpClockRateHz: Int,
    val pcmSampleRateHz: Int,
    val displayName: String,
    val isWideband: Boolean,
) {
    G722(
        payloadType = 9,
        sdpRtpmap = "G722/8000",
        rtpClockRateHz = 8000,
        pcmSampleRateHz = 16000,
        displayName = "G.722/16kHz Wideband",
        isWideband = true,
    ),
    PCMA(
        payloadType = 8,
        sdpRtpmap = "PCMA/8000",
        rtpClockRateHz = 8000,
        pcmSampleRateHz = 8000,
        displayName = "PCMA/8000 (G.711a)",
        isWideband = false,
    ),
    PCMU(
        payloadType = 0,
        sdpRtpmap = "PCMU/8000",
        rtpClockRateHz = 8000,
        pcmSampleRateHz = 8000,
        displayName = "PCMU/8000 (G.711u)",
        isWideband = false,
    );

    companion object {
        fun fromPayloadType(pt: Int): SupportedSipCodec? = entries.firstOrNull { it.payloadType == pt }

        val NORMAL_PREFERENCE: List<SupportedSipCodec> = listOf(PCMU, PCMA)
        val ULTRA_PREFERENCE: List<SupportedSipCodec> = listOf(G722, PCMA, PCMU)
    }
}

/**
 * Honest device audio HAL capability snapshot probed at runtime.
 */
data class HardwareAudioCapabilities(
    val hardwareAecSupported: Boolean = false,
    val hardwareNsSupported: Boolean = false,
    val hardwareAgcSupported: Boolean = false,
    val lowLatencyAudioTrackSupported: Boolean = false,
    val opusRtpSupported: Boolean = false,
    val opusStatusNote: String = "Opus RTP requires native libopus NDK; G.722 (16 kHz wideband), PCMA, and PCMU are operational.",
)

/**
 * Live DSP pipeline telemetry reflecting strictly real active stages (never duplicated or fabricated).
 */
data class AudioDspRuntimeStatus(
    val activeMode: AudioQualityMode = AudioQualityMode.NORMAL,
    val hardwareAecActive: Boolean = false,
    val hardwareNsActive: Boolean = false,
    val hardwareAgcActive: Boolean = false,
    val softwareWindHpfActive: Boolean = false,
    val softwareNoiseGateActive: Boolean = false,
    val softwareVoiceClarityEqActive: Boolean = false,
    val softwareSoftLimiterActive: Boolean = false,
    val adaptiveJitterBufferActive: Boolean = false,
    val plcActive: Boolean = false,
    val activeCodec: String? = null,
    val pcmSampleRateHz: Int? = null,
) {
    fun buildActiveModulesSummary(): String {
        val parts = mutableListOf<String>()
        if (hardwareAecActive) parts += "HAL AEC"
        if (hardwareNsActive) parts += "HAL NS"
        if (softwareWindHpfActive) parts += "Wind HPF"
        if (softwareNoiseGateActive) parts += "DSP Noise Gate"
        if (softwareVoiceClarityEqActive) parts += "Voice EQ"
        if (softwareSoftLimiterActive) parts += "Soft Limiter"
        if (hardwareAgcActive) parts += "HAL AGC"
        if (adaptiveJitterBufferActive) parts += "Adaptive JB"
        if (plcActive) parts += "PLC"
        return if (parts.isEmpty()) "Standard Pass-Through" else parts.joinToString(" • ")
    }
}

data class AudioQualityState(
    val activeMode: AudioQualityMode = AudioQualityMode.NORMAL,
    val isPremiumEntitled: Boolean = false,
    val capabilities: HardwareAudioCapabilities = HardwareAudioCapabilities(),
    val runtimeStatus: AudioDspRuntimeStatus = AudioDspRuntimeStatus(),
    val downgradeNotice: String? = null,
)

sealed interface ModeSwitchResult {
    data class Applied(
        val mode: AudioQualityMode,
        val midCallCodecNote: String? = null,
    ) : ModeSwitchResult

    data class RequiresPremium(
        val reason: String,
    ) : ModeSwitchResult
}
