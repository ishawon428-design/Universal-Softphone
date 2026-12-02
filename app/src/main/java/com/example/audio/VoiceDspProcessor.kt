package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Configuration snapshot read atomically at each 20 ms audio frame boundary so mid-call
 * NORMAL <-> ULTRA switching happens seamlessly without interrupting RTP capture/playback.
 */
data class DspFrameConfig(
    val mode: AudioQualityMode = AudioQualityMode.NORMAL,
    val hardwareNsActive: Boolean = false,
    val hardwareAgcActive: Boolean = false,
)

/**
 * Real-time, allocation-free Kotlin voice DSP pipeline supporting 8 kHz and 16 kHz mono PCM.
 *
 * Design principles:
 * - NORMAL mode: Lightweight DC-offset removal only (near-zero CPU & battery overhead).
 * - ULTRA mode:
 *   1. 2nd-order Butterworth High-Pass Filter (110 Hz): reduces wind rumble, fan hum, and mic handling noise
 *      without degrading fundamental speech pitch.
 *   2. Adaptive Stationary Noise-Floor Gate: smoothly attenuates fan/ambient hum during speech pauses
 *      with a natural -11 dB floor (never aggressive hard-muting -> avoids robotic/metallic artifacts).
 *      AUTOMATICALLY DISABLED when Android hardware NoiseSuppressor is active to prevent duplicate suppression.
 *   3. Gentle Voice Clarity Presence EQ (+2.4 dB peaking biquad at 2.2 kHz for 8 kHz or 2.6 kHz for 16 kHz):
 *      improves consonant intelligibility while keeping vocal timbre natural.
 *   4. Soft-Knee Limiter / Anti-Clipping: smooth tanh ceiling above 0.80 full-scale to prevent harsh distortion.
 */
class VoiceDspProcessor(sampleRateHz: Int = 8000) {

    private var sampleRate: Int = sampleRateHz.coerceIn(8000, 48000)

    // Biquad 1: 110 Hz Butterworth High-Pass Filter (wind & fan rumble reduction)
    private var hpfB0 = 1.0
    private var hpfB1 = 0.0
    private var hpfB2 = 0.0
    private var hpfA1 = 0.0
    private var hpfA2 = 0.0
    private var hpfX1 = 0.0
    private var hpfX2 = 0.0
    private var hpfY1 = 0.0
    private var hpfY2 = 0.0

    // Biquad 2: Gentle Voice Clarity Presence Peaking Filter (+2.4 dB, Q = 1.15)
    private var eqB0 = 1.0
    private var eqB1 = 0.0
    private var eqB2 = 0.0
    private var eqA1 = 0.0
    private var eqA2 = 0.0
    private var eqX1 = 0.0
    private var eqX2 = 0.0
    private var eqY1 = 0.0
    private var eqY2 = 0.0

    // Lightweight DC blocker state (used in Normal mode)
    private var dcPrevX = 0.0
    private var dcPrevY = 0.0

    // Adaptive stationary noise-floor tracker (used in Ultra mode only when HAL NS is NOT active)
    private var noiseFloorRms = 180.0
    private var smoothedGain = 1.0

    init {
        recomputeCoefficients(sampleRate)
    }

    fun configureSampleRate(newSampleRateHz: Int) {
        val clamped = newSampleRateHz.coerceIn(8000, 48000)
        if (clamped != sampleRate) {
            sampleRate = clamped
            resetState()
            recomputeCoefficients(clamped)
        }
    }

    fun resetState() {
        hpfX1 = 0.0; hpfX2 = 0.0; hpfY1 = 0.0; hpfY2 = 0.0
        eqX1 = 0.0; eqX2 = 0.0; eqY1 = 0.0; eqY2 = 0.0
        dcPrevX = 0.0; dcPrevY = 0.0
        noiseFloorRms = 180.0
        smoothedGain = 1.0
    }

    /**
     * Processes [count] PCM16 samples in-place for the TX microphone path.
     * Returns actual measured DSP execution time in microseconds.
     */
    fun processTxFrame(pcm: ShortArray, count: Int, config: DspFrameConfig): Long {
        if (count <= 0) return 0L
        val startNs = System.nanoTime()

        if (config.mode == AudioQualityMode.NORMAL) {
            // Normal Quality: lightweight single-pole DC trim only for minimal CPU/battery use
            for (i in 0 until count) {
                val x = pcm[i].toDouble()
                val y = x - dcPrevX + 0.992 * dcPrevY
                dcPrevX = x
                dcPrevY = y
                pcm[i] = y.toInt().coerceIn(-32768, 32767).toShort()
            }
            return ((System.nanoTime() - startNs) / 1000L).coerceAtLeast(1L)
        }

        // Ultra Quality Stage 1: 110 Hz High-Pass Wind & Rumble Filter + frame RMS measurement
        var sumSq = 0.0
        for (i in 0 until count) {
            val x = pcm[i].toDouble()
            val y = hpfB0 * x + hpfB1 * hpfX1 + hpfB2 * hpfX2 - hpfA1 * hpfY1 - hpfA2 * hpfY2
            hpfX2 = hpfX1
            hpfX1 = x
            hpfY2 = hpfY1
            hpfY1 = y
            sumSq += y * y
            pcm[i] = y.toInt().coerceIn(-32768, 32767).toShort()
        }

        val frameRms = sqrt(sumSq / count.toDouble())

        // Ultra Quality Stage 2: Adaptive Stationary Noise-Floor Suppression
        // STRICT ANTI-DUPLICATION: Skip software noise suppression if Android hardware NS is active.
        val targetGateGain = if (!config.hardwareNsActive) {
            // Track slow stationary noise floor during quiet frames (fans, AC, ambient hum)
            if (frameRms < noiseFloorRms * 1.45) {
                noiseFloorRms = noiseFloorRms * 0.94 + frameRms * 0.06
            } else {
                // Very slow upward drift so sustained elevated ambient noise adapts gracefully
                noiseFloorRms = (noiseFloorRms * 0.996 + frameRms * 0.004).coerceAtMost(2400.0)
            }
            val effectiveFloor = noiseFloorRms.coerceAtLeast(60.0)
            val snrRatio = frameRms / effectiveFloor
            when {
                // Speech clearly above noise floor -> full natural transparency (0 dB attenuation)
                snrRatio >= 2.2 -> 1.0
                // Gentle transition knee so speech tails and breaths never chop or sound robotic
                snrRatio <= 1.15 -> 0.28 // ~ -11 dB gentle floor, never harsh zero-mute
                else -> {
                    val t = (snrRatio - 1.15) / (2.2 - 1.15)
                    0.28 + 0.72 * t
                }
            }
        } else {
            1.0
        }

        // Smooth envelope attack/release per sample (fast attack on speech onset, gentle release)
        val alpha = if (targetGateGain > smoothedGain) 0.12 else 0.015

        // Ultra Quality Stage 3 & 4: Presence Clarity EQ + Natural Soft-Knee Anti-Clipping Limiter
        val fullScale = 32767.0
        val kneeThreshold = 0.80 // Soft knee starts at 80% full scale
        val kneeHeadroom = 1.0 - kneeThreshold

        for (i in 0 until count) {
            smoothedGain += (targetGateGain - smoothedGain) * alpha
            val x = pcm[i].toDouble() * smoothedGain

            // Presence clarity biquad EQ
            val eqOut = eqB0 * x + eqB1 * eqX1 + eqB2 * eqX2 - eqA1 * eqY1 - eqA2 * eqY2
            eqX2 = eqX1
            eqX1 = x
            eqY2 = eqY1
            eqY1 = eqOut

            // Natural soft-knee limiter (linear below 80%, smooth tanh compression above 80%)
            val normalized = eqOut / fullScale
            val limited = if (abs(normalized) <= kneeThreshold) {
                normalized
            } else {
                val sign = if (normalized >= 0.0) 1.0 else -1.0
                val excess = (abs(normalized) - kneeThreshold) / kneeHeadroom
                sign * (kneeThreshold + kneeHeadroom * tanh(excess))
            }

            pcm[i] = (limited * fullScale).toInt().coerceIn(-32768, 32767).toShort()
        }

        return ((System.nanoTime() - startNs) / 1000L).coerceAtLeast(1L)
    }

    /**
     * Gentle anti-clipping protection on RX decoded audio in Ultra mode (never over-processes
     * remote speech or adds artificial gain).
     */
    fun processRxFrame(pcm: ShortArray, count: Int, mode: AudioQualityMode) {
        if (mode != AudioQualityMode.ULTRA || count <= 0) return
        val fullScale = 32767.0
        val knee = 0.85
        val headroom = 1.0 - knee
        for (i in 0 until count) {
            val n = pcm[i].toDouble() / fullScale
            if (abs(n) > knee) {
                val sign = if (n >= 0.0) 1.0 else -1.0
                val excess = (abs(n) - knee) / headroom
                val out = sign * (knee + headroom * tanh(excess))
                pcm[i] = (out * fullScale).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }

    private fun recomputeCoefficients(sr: Int) {
        // 1. 2nd-order Butterworth High-Pass Filter at 110 Hz (Q = 0.7071)
        val fHpf = 110.0
        val w0H = 2.0 * PI * fHpf / sr.toDouble()
        val cosH = cos(w0H)
        val sinH = sin(w0H)
        val alphaH = sinH / (2.0 * 0.70710678)
        val a0H = 1.0 + alphaH
        hpfB0 = ((1.0 + cosH) / 2.0) / a0H
        hpfB1 = (-(1.0 + cosH)) / a0H
        hpfB2 = ((1.0 + cosH) / 2.0) / a0H
        hpfA1 = (-2.0 * cosH) / a0H
        hpfA2 = (1.0 - alphaH) / a0H

        // 2. Gentle Peaking EQ for voice clarity: +2.4 dB at 2200 Hz (8 kHz) or 2600 Hz (16 kHz), Q = 1.15
        val fEq = if (sr >= 16000) 2600.0 else 2200.0
        val gainDb = 2.4
        val qEq = 1.15
        val aAmp = 10.0.pow(gainDb / 40.0)
        val w0E = 2.0 * PI * fEq / sr.toDouble()
        val cosE = cos(w0E)
        val sinE = sin(w0E)
        val alphaE = sinE / (2.0 * qEq)
        val a0E = 1.0 + alphaE / aAmp
        eqB0 = (1.0 + alphaE * aAmp) / a0E
        eqB1 = (-2.0 * cosE) / a0E
        eqB2 = (1.0 - alphaE * aAmp) / a0E
        eqA1 = (-2.0 * cosE) / a0E
        eqA2 = (1.0 - alphaE / aAmp) / a0E
    }
}
