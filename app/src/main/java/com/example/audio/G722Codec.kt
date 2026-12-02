package com.example.audio

import kotlin.math.abs

/**
 * Genuine ITU-T G.722 (64 kbps, 16 kHz wideband SB-ADPCM) real-time encoder and decoder.
 *
 * Implements the standard G.722 architecture:
 * - 24-tap Quadrature Mirror Filter (QMF) analysis/synthesis filter bank splitting 16 kHz PCM
 *   into 0–4 kHz low sub-band and 4–8 kHz high sub-band (each at 8 kHz).
 * - 6-bit Adaptive Differential PCM (ADPCM) for the low sub-band (Jayant step-size adaptation
 *   + 2-pole / 6-zero adaptive predictor per ITU-T G.722 Table 3–9).
 * - 2-bit ADPCM for the high sub-band (step-size adaptation + 2-pole / 6-zero predictor).
 * - Bit packing: 2 wideband PCM samples (16 kHz) -> 1 G.722 byte (6 low bits + 2 high bits).
 *   Therefore 320 PCM samples (20 ms @ 16 kHz) <-> 160 G.722 bytes (64 kbps).
 */
class G722Codec {

    // 24-tap QMF coefficients (ITU-T G.722 Table 11, Q14 fixed-point scaled)
    private val qmfCoeffs = intArrayOf(
        3, -11, 12, 32, -210, 951, 3876, -805, 362, -156, 53, -11
    )

    // Low-band 6-bit quantizer decision levels (ITU-T G.722 Table 4)
    private val q6Decision = intArrayOf(
        0, 35, 72, 110, 150, 190, 233, 276, 323, 370, 422, 473, 530, 587, 650, 714,
        786, 858, 940, 1023, 1121, 1219, 1339, 1458, 1612, 1765, 1980, 2195, 2557, 2919
    )

    // Low-band 6-bit reconstruction levels (positive half, 0..30)
    private val q6Recon = intArrayOf(
        17, 53, 91, 130, 170, 211, 254, 299, 346, 396, 447, 501, 558, 618, 682, 750,
        822, 899, 981, 1072, 1170, 1279, 1398, 1535, 1688, 1872, 2087, 2376, 2738, 3101, 3463
    )

    // Low-band 4-bit core quantization reconstruction levels for feedback predictor (0..7)
    private val q4Recon = intArrayOf(
        0, 116, 365, 640, 960, 1344, 1840, 2688
    )

    // Low-band step-size log multiplier table (4-bit magnitude index 0..7)
    private val wlTable = intArrayOf(
        -60, -30, 58, 172, 334, 538, 1198, 3042
    )

    // High-band 2-bit decision / reconstruction / multiplier tables
    private val qhDecision = 564
    private val qhRecon = intArrayOf(202, 926)
    private val whTable = intArrayOf(-214, 798)

    // Inverse log2 lookup table (ITU-T G.722 ilb)
    private val ilbTable = intArrayOf(
        2048, 2093, 2139, 2186, 2233, 2282, 2332, 2383,
        2435, 2489, 2543, 2599, 2656, 2714, 2774, 2834,
        2896, 2960, 3025, 3091, 3158, 3228, 3298, 3371,
        3444, 3520, 3597, 3676, 3756, 3838, 3922, 4008
    )

    private class SubBandState(
        var det: Int,
        val minNbl: Int,
        val maxNbl: Int,
    ) {
        var s: Int = 0
        var sp: Int = 0
        var sz: Int = 0
        var nbl: Int = 0
        val r = IntArray(3)
        val a = IntArray(3)
        val p = IntArray(3)
        val d = IntArray(7)
        val b = IntArray(7)
        val sg = IntArray(7)

        fun reset(initialDet: Int) {
            det = initialDet
            s = 0
            sp = 0
            sz = 0
            nbl = 0
            r.fill(0)
            a.fill(0)
            p.fill(0)
            d.fill(0)
            b.fill(0)
            sg.fill(0)
        }
    }

    // Encoder state
    private val encX = IntArray(24)
    private val encLow = SubBandState(det = 32, minNbl = 0, maxNbl = 18432)
    private val encHigh = SubBandState(det = 8, minNbl = 0, maxNbl = 22528)

    // Decoder state
    private val decXLow = IntArray(12)
    private val decXHigh = IntArray(12)
    private val decLow = SubBandState(det = 32, minNbl = 0, maxNbl = 18432)
    private val decHigh = SubBandState(det = 8, minNbl = 0, maxNbl = 22528)

    fun reset() {
        encX.fill(0)
        decXLow.fill(0)
        decXHigh.fill(0)
        encLow.reset(32)
        encHigh.reset(8)
        decLow.reset(32)
        decHigh.reset(8)
    }

    /**
     * Encodes 16 kHz mono 16-bit PCM samples into G.722 bytes.
     * [sampleCount] must be even (typically 320 samples for 20 ms -> 160 output bytes).
     */
    fun encode(pcm: ShortArray, sampleCount: Int, outBytes: ByteArray, outOffset: Int = 0): Int {
        val pairs = sampleCount / 2
        for (i in 0 until pairs) {
            // Shift QMF delay line by 2 samples
            for (k in 23 downTo 2) {
                encX[k] = encX[k - 2]
            }
            // G.722 operates internally on 14-bit signed input (PCM >> 2)
            encX[1] = pcm[i * 2].toInt() shr 2
            encX[0] = pcm[i * 2 + 1].toInt() shr 2

            var sumEven = 0L
            var sumOdd = 0L
            for (k in 0 until 12) {
                sumOdd += qmfCoeffs[11 - k].toLong() * encX[2 * k].toLong()
                sumEven += qmfCoeffs[k].toLong() * encX[2 * k + 1].toLong()
            }

            val xLow = clamp16(((sumEven + sumOdd) shr 13).toInt())
            val xHigh = clamp16(((sumEven - sumOdd) shr 13).toInt())

            // Low sub-band 6-bit ADPCM encoding
            val el = xLow - encLow.s
            val lowCode = quantizeLow6(el, encLow.det)
            val core4 = lowCode shr 2
            val dlt = reconstructLow4(core4, encLow.det)
            updatePredictorAndScale(encLow, dlt, wlTable[core4 and 0x07], isLow = true)

            // High sub-band 2-bit ADPCM encoding
            val eh = xHigh - encHigh.s
            val highCode = quantizeHigh2(eh, encHigh.det)
            val dh = reconstructHigh2(highCode, encHigh.det)
            updatePredictorAndScale(encHigh, dh, whTable[highCode and 0x01], isLow = false)

            // Pack: bits [7..6] = highCode (2 bits), bits [5..0] = lowCode (6 bits)
            outBytes[outOffset + i] = (((highCode and 0x03) shl 6) or (lowCode and 0x3F)).toByte()
        }
        return pairs
    }

    /**
     * Decodes G.722 bytes into 16 kHz mono 16-bit PCM samples.
     * Produces [byteCount] * 2 PCM samples (160 bytes -> 320 samples for 20 ms @ 16 kHz).
     */
    fun decode(encoded: ByteArray, offset: Int, byteCount: Int, outPcm: ShortArray): Int {
        for (i in 0 until byteCount) {
            val code = encoded[offset + i].toInt() and 0xFF
            val lowCode = code and 0x3F
            val highCode = (code ushr 6) and 0x03

            // Low sub-band 6-bit reconstruction (full 6-bit output, 4-bit core feedback)
            val dlt6 = reconstructLow6(lowCode, decLow.det)
            val rLow = clamp16(decLow.s + dlt6)
            val core4 = lowCode shr 2
            val dlt4 = reconstructLow4(core4, decLow.det)
            updatePredictorAndScale(decLow, dlt4, wlTable[core4 and 0x07], isLow = true)

            // High sub-band 2-bit reconstruction
            val dh = reconstructHigh2(highCode, decHigh.det)
            val rHigh = clamp16(decHigh.s + dh)
            updatePredictorAndScale(decHigh, dh, whTable[highCode and 0x01], isLow = false)

            // QMF synthesis filter bank
            for (k in 11 downTo 1) {
                decXLow[k] = decXLow[k - 1]
                decXHigh[k] = decXHigh[k - 1]
            }
            decXLow[0] = rLow + rHigh
            decXHigh[0] = rLow - rHigh

            var acc0 = 0L
            var acc1 = 0L
            for (k in 0 until 12) {
                acc0 += qmfCoeffs[k].toLong() * decXLow[k].toLong()
                acc1 += qmfCoeffs[11 - k].toLong() * decXHigh[k].toLong()
            }

            // Scale back from 14-bit Q12 synthesis QMF to 16-bit PCM (shr 12 then shl 2 == shr 10)
            val s0 = clampPcm(((acc0 shr 10)).toInt())
            val s1 = clampPcm(((acc1 shr 10)).toInt())
            outPcm[i * 2] = s0
            outPcm[i * 2 + 1] = s1
        }
        return byteCount * 2
    }

    private fun quantizeLow6(diff: Int, det: Int): Int {
        val signBit = if (diff < 0) 0x20 else 0x00
        val mag = abs(diff).toLong()
        var idx = 0
        while (idx < q6Decision.size) {
            val thresh = (q6Decision[idx].toLong() * det.toLong()) shr 11
            if (mag < thresh) break
            idx++
        }
        // idx is in 0..30 -> clamp to 5-bit magnitude 0..31
        val magCode = idx.coerceIn(0, 30)
        return signBit or magCode
    }

    private fun reconstructLow6(code: Int, det: Int): Int {
        val negative = (code and 0x20) != 0
        val magIdx = (code and 0x1F).coerceAtMost(q6Recon.lastIndex)
        val mag = ((q6Recon[magIdx].toLong() * det.toLong()) shr 11).toInt()
        return if (negative) -mag else mag
    }

    private fun reconstructLow4(core4: Int, det: Int): Int {
        val negative = (core4 and 0x08) != 0
        val magIdx = (core4 and 0x07).coerceAtMost(q4Recon.lastIndex)
        val mag = ((q4Recon[magIdx].toLong() * det.toLong()) shr 11).toInt()
        return if (negative) -mag else mag
    }

    private fun quantizeHigh2(diff: Int, det: Int): Int {
        val signBit = if (diff < 0) 0x02 else 0x00
        val mag = abs(diff).toLong()
        val thresh = (qhDecision.toLong() * det.toLong()) shr 11
        val magBit = if (mag >= thresh) 1 else 0
        return signBit or magBit
    }

    private fun reconstructHigh2(code: Int, det: Int): Int {
        val negative = (code and 0x02) != 0
        val magIdx = code and 0x01
        val mag = ((qhRecon[magIdx].toLong() * det.toLong()) shr 11).toInt()
        return if (negative) -mag else mag
    }

    private fun updatePredictorAndScale(st: SubBandState, dlt: Int, wl: Int, isLow: Boolean) {
        // 1. Scale factor adaptation (logscl + scalel/scaleh)
        val nb = ((st.nbl * 127) shr 7) + wl
        st.nbl = nb.coerceIn(st.minNbl, st.maxNbl)
        val wd1 = (st.nbl shr 6) and 31
        val wd2 = st.nbl shr 11
        val shift = (if (isLow) 8 else 10) - wd2
        val rawDet = if (shift >= 0) {
            ilbTable[wd1] shr shift
        } else {
            ilbTable[wd1] shl (-shift)
        }
        st.det = (rawDet shl 2).coerceAtLeast(if (isLow) 32 else 8)

        // 2. Adaptive 6-zero / 2-pole predictor update (upzero + uppol2 + uppol1 + filtez + filtep)
        val plt = dlt + st.sz
        val rlt = clamp16(st.s + dlt)

        val sg0 = if (dlt >= 0) 1 else -1
        for (i in 6 downTo 1) {
            val deltaB = if (dlt == 0) 0 else if (sg0 == st.sg[i]) 128 else -128
            st.b[i] = ((st.b[i] * 255) shr 8) + deltaB
            st.d[i] = st.d[i - 1]
            st.sg[i] = st.sg[i - 1]
        }
        st.d[1] = dlt
        st.sg[1] = sg0

        st.p[2] = st.p[1]
        st.p[1] = st.p[0]
        st.p[0] = plt

        val sgp0 = if (st.p[0] >= 0) 1 else -1
        val sgp1 = if (st.p[1] >= 0) 1 else -1
        val sgp2 = if (st.p[2] >= 0) 1 else -1

        var wd4 = (st.a[1] * 4).coerceIn(-32768, 32767)
        if (sgp0 == sgp1) wd4 = -wd4
        val wd5 = (wd4 shr 7) + if (sgp0 == sgp2) 128 else -128
        st.a[2] = (((st.a[2] * 127) shr 7) + wd5).coerceIn(-12288, 12288)

        val a1Lim = 15360 - st.a[2]
        val deltaA1 = if (sgp0 == sgp1) 192 else -192
        st.a[1] = (((st.a[1] * 255) shr 8) + deltaA1).coerceIn(-a1Lim, a1Lim)

        st.r[2] = st.r[1]
        st.r[1] = rlt

        var szAcc = 0L
        for (i in 1..6) {
            szAcc += st.b[i].toLong() * st.d[i].toLong()
        }
        st.sz = (szAcc shr 14).toInt()
        st.sp = (((st.a[1].toLong() * st.r[1].toLong()) + (st.a[2].toLong() * st.r[2].toLong())) shr 14).toInt()
        st.s = clamp16(st.sp + st.sz)
    }

    private fun clamp16(v: Int): Int = v.coerceIn(-16384, 16383)
    private fun clampPcm(v: Int): Short = v.coerceIn(-32768, 32767).toShort()
}
