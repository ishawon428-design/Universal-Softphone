package com.example.audio

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow

/**
 * Output frame emitted by [AdaptiveJitterBufferAndPlc] ready for AudioTrack playback.
 */
data class PlayoutFrame(
    val pcm: ShortArray,
    val wasConcealed: Boolean,
)

/**
 * Real-time sequence-ordered Adaptive Jitter Buffer + Pitch-Lag Overlap-Add Packet Loss Concealment (PLC).
 *
 * - Supports 16-bit RTP sequence number wraparound (65535 -> 0) for long-duration calls.
 * - NORMAL mode: lightweight 1-frame (20 ms) playout with simple damped fade on missing frames.
 * - ULTRA mode:
 *   - Dynamic target buffer depth (20 ms .. 100 ms = 1..5 frames) computed from measured RFC 3550 jitter,
 *     never over-buffering on clean networks and absorbing burst jitter on weak networks.
 *   - Real Packet Loss Concealment (PLC): estimates fundamental vocal pitch lag via normalized
 *     autocorrelation over recent speech history, repeats phase-continuous pitch periods with smooth
 *     exponential attenuation across up to 5 consecutive lost frames (100 ms), and applies a 4 ms
 *     overlap-add crossfade on recovery to prevent clicks and pops.
 */
class AdaptiveJitterBufferAndPlc(
    private var sampleRateHz: Int = 8000,
    private var frameSamples: Int = 160,
) {
    private val queue = LinkedHashMap<Int, ShortArray>()
    private var nextExpectedSeq: Int? = null
    private var primed: Boolean = false

    // Recent decoded PCM history for pitch-lag PLC (stores last 2 frames = 40 ms)
    private var historyBuffer = ShortArray(frameSamples * 2)
    private var hasHistory = false
    private var consecutiveLossCount = 0
    private var lastWasConcealed = false
    private var lastConcealedTail = ShortArray(0)

    var targetFrames: Int = 1
        private set

    val targetDelayMs: Int
        get() = targetFrames * 20

    var totalPlcConcealedFrames: Long = 0L
        private set

    var totalLateDroppedFrames: Long = 0L
        private set

    fun configure(newSampleRateHz: Int, newFrameSamples: Int) {
        if (newSampleRateHz != sampleRateHz || newFrameSamples != frameSamples) {
            sampleRateHz = newSampleRateHz
            frameSamples = newFrameSamples
            reset()
        }
    }

    fun reset() {
        queue.clear()
        nextExpectedSeq = null
        primed = false
        historyBuffer = ShortArray(frameSamples * 2)
        hasHistory = false
        consecutiveLossCount = 0
        lastWasConcealed = false
        lastConcealedTail = ShortArray(0)
        targetFrames = 1
        totalPlcConcealedFrames = 0L
        totalLateDroppedFrames = 0L
    }

    /**
     * Dynamically updates adaptive playout target depth from real measured RFC 3550 jitter.
     * Normal mode stays at minimal 1 frame (20 ms); Ultra adapts smoothly between 20 ms and 100 ms.
     */
    fun updateJitterEstimate(measuredJitterMs: Double, mode: AudioQualityMode) {
        targetFrames = if (mode == AudioQualityMode.NORMAL) {
            1
        } else {
            // Target ~2.5x measured jitter rounded to 20 ms frames, clamped to [20ms..100ms]
            val desiredMs = (measuredJitterMs * 2.5).coerceIn(20.0, 100.0)
            ceil(desiredMs / 20.0).toInt().coerceIn(1, 5)
        }
    }

    /**
     * Enqueues a newly received decoded RTP audio frame with 16-bit sequence number [seq].
     */
    @Synchronized
    fun pushPacket(seq: Int, pcm: ShortArray) {
        val maskedSeq = seq and 0xFFFF
        val expected = nextExpectedSeq
        if (expected == null) {
            nextExpectedSeq = maskedSeq
            queue[maskedSeq] = pcm
            if (queue.size >= targetFrames) primed = true
            return
        }

        val delta = seqDiff(maskedSeq, expected)
        if (delta < 0) {
            // Packet arrived after its playout deadline — discard cleanly rather than corrupting audio
            totalLateDroppedFrames++
            return
        }

        // Guard against extreme clock jump / re-INVITE SSRC reset (> 200 packets ahead)
        if (delta > 200) {
            queue.clear()
            nextExpectedSeq = maskedSeq
            queue[maskedSeq] = pcm
            primed = queue.size >= targetFrames
            return
        }

        queue[maskedSeq] = pcm

        // Trim overflow beyond max jitter buffer capacity (target + 3 frames) to prevent latency bloat
        val maxDepth = (targetFrames + 3).coerceAtLeast(4)
        while (queue.size > maxDepth) {
            val exp = nextExpectedSeq ?: break
            queue.remove(exp)
            nextExpectedSeq = (exp + 1) and 0xFFFF
        }

        if (!primed && queue.size >= targetFrames) {
            primed = true
        }
    }

    /**
     * Pops the next 20 ms frame for playout.
     * - Returns null if buffer is still priming before the first packet arrives.
     * - If the expected sequence frame is present, returns it (with 4 ms crossfade if recovering from PLC).
     * - If missing, synthesizes a real PLC frame (Ultra) or gentle damped fade (Normal).
     */
    @Synchronized
    fun popNextFrame(mode: AudioQualityMode): PlayoutFrame? {
        val expected = nextExpectedSeq ?: return null
        if (!primed && queue.size < targetFrames) {
            return null
        }
        primed = true

        val frame = queue.remove(expected)
        nextExpectedSeq = (expected + 1) and 0xFFFF

        if (frame != null) {
            val output = frame.copyOf()
            if (lastWasConcealed && lastConcealedTail.isNotEmpty() && mode == AudioQualityMode.ULTRA) {
                applyRecoveryCrossfade(output, lastConcealedTail)
            }
            pushHistory(output)
            consecutiveLossCount = 0
            lastWasConcealed = false
            return PlayoutFrame(pcm = output, wasConcealed = false)
        }

        // Frame missing -> Packet Loss Concealment
        consecutiveLossCount++
        val concealed = if (mode == AudioQualityMode.ULTRA && hasHistory) {
            synthesizePitchPlcFrame(consecutiveLossCount)
        } else {
            synthesizeSimpleFadeFrame(consecutiveLossCount)
        }

        if (mode == AudioQualityMode.ULTRA) {
            totalPlcConcealedFrames++
        }
        val crossfadeSamples = (sampleRateHz / 250).coerceAtMost(concealed.size) // 4 ms tail
        lastConcealedTail = concealed.copyOfRange(concealed.size - crossfadeSamples, concealed.size)
        lastWasConcealed = true
        pushHistory(concealed)
        return PlayoutFrame(pcm = concealed, wasConcealed = true)
    }

    @Synchronized
    fun bufferedFramesCount(): Int = queue.size

    private fun pushHistory(frame: ShortArray) {
        val len = min(frame.size, frameSamples)
        if (historyBuffer.size != frameSamples * 2) {
            historyBuffer = ShortArray(frameSamples * 2)
        }
        System.arraycopy(historyBuffer, frameSamples, historyBuffer, 0, frameSamples)
        System.arraycopy(frame, 0, historyBuffer, frameSamples, len)
        hasHistory = true
    }

    /**
     * Pitch-lag autocorrelation PLC (inspired by ITU-T G.711 Appendix I):
     * Finds the strongest vocal pitch period in the last 40 ms of speech and repeats it
     * with smooth exponential damping across consecutive missing frames.
     */
    private fun synthesizePitchPlcFrame(lossStreak: Int): ShortArray {
        val out = ShortArray(frameSamples)
        if (lossStreak > 5) {
            // Beyond 100 ms continuous outage -> fade smoothly to quiet silence (never buzz)
            return out
        }

        val pitchLag = estimatePitchLag()
        val attenuation = 0.78.pow(lossStreak.toDouble())
        val histEnd = historyBuffer.size
        val startIdx = (histEnd - pitchLag).coerceAtLeast(0)

        for (i in 0 until frameSamples) {
            val srcPos = startIdx + (i % pitchLag)
            val sample = historyBuffer[srcPos.coerceIn(0, histEnd - 1)]
            // Slight progressive decay within the frame itself for seamless transition
            val intraDecay = 1.0 - (0.18 * (i.toDouble() / frameSamples.toDouble()))
            out[i] = (sample * attenuation * intraDecay).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun synthesizeSimpleFadeFrame(lossStreak: Int): ShortArray {
        val out = ShortArray(frameSamples)
        if (!hasHistory || lossStreak > 2) return out
        val gain = if (lossStreak == 1) 0.45 else 0.15
        for (i in 0 until frameSamples) {
            val fade = 1.0 - (i.toDouble() / frameSamples.toDouble())
            out[i] = (historyBuffer[frameSamples + i] * gain * fade).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun estimatePitchLag(): Int {
        // Human voice pitch ~ 65 Hz .. 285 Hz -> lag 3.5 ms .. 15 ms
        val minLag = (sampleRateHz * 35) / 10000 // ~28 @ 8kHz, ~56 @ 16kHz
        val maxLag = ((sampleRateHz * 150) / 10000).coerceAtMost(frameSamples - 4) // ~120 @ 8kHz, ~240 @ 16kHz
        val window = (sampleRateHz / 100).coerceAtMost(frameSamples / 2) // 10 ms correlation window
        val refStart = historyBuffer.size - window

        var bestLag = minLag
        var bestScore = Double.NEGATIVE_INFINITY

        // Step by 2 samples for fast low-CPU real-time correlation
        var lag = minLag
        while (lag <= maxLag) {
            val cmpStart = refStart - lag
            if (cmpStart < 0) break
            var corr = 0.0
            var energy = 1.0
            for (k in 0 until window) {
                val a = historyBuffer[refStart + k].toDouble()
                val b = historyBuffer[cmpStart + k].toDouble()
                corr += a * b
                energy += b * b
            }
            val score = corr / kotlin.math.sqrt(energy)
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
            lag += 2
        }
        return bestLag.coerceAtLeast(minLag)
    }

    private fun applyRecoveryCrossfade(incoming: ShortArray, concealedTail: ShortArray) {
        val n = min(incoming.size, concealedTail.size)
        for (i in 0 until n) {
            val alpha = i.toDouble() / n.toDouble()
            val blended = concealedTail[i] * (1.0 - alpha) + incoming[i] * alpha
            incoming[i] = blended.toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    companion object {
        /**
         * Signed 16-bit wrapping sequence difference (handles 65535 -> 0 wraparound cleanly).
         */
        fun seqDiff(seqA: Int, seqB: Int): Int {
            val diff = (seqA - seqB) and 0xFFFF
            return if (diff >= 0x8000) diff - 0x10000 else diff
        }
    }
}
