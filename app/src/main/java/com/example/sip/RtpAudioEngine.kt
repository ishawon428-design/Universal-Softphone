package com.example.sip

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.example.core.model.RtpStatsSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.math.abs

/**
 * Genuine RFC 3550 RTP bidirectional voice media engine supporting G.711 PCMU (PT 0),
 * PCMA (PT 8), and RFC 4733 telephone-event DTMF (PT 101).
 *
 * Measures real packet counters, sequence gap packet loss, and RFC 3550 interarrival jitter.
 * Never fabricates statistics.
 */
class RtpAudioEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var rtpSocket: DatagramSocket? = null
    private var sendJob: Job? = null
    private var receiveJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    @Volatile private var isMuted: Boolean = false
    @Volatile private var isOnHold: Boolean = false
    @Volatile private var remoteAddress: InetAddress? = null
    @Volatile private var remotePort: Int = 0
    @Volatile private var payloadType: Int = 0
    @Volatile private var dtmfPayloadType: Int = 101

    private var sequenceNumber: Int = SecureRandom().nextInt(65535)
    private var rtpTimestamp: Long = SecureRandom().nextInt(1_000_000).toLong()
    private val ssrc: Int = SecureRandom().nextInt()

    private val _stats = MutableStateFlow(RtpStatsSnapshot())
    val stats: StateFlow<RtpStatsSnapshot> = _stats.asStateFlow()

    fun openLocalRtpSocket(): Int {
        closeSocketOnly()
        val socket = DatagramSocket(0).apply {
            soTimeout = 1000
        }
        rtpSocket = socket
        _stats.value = RtpStatsSnapshot(
            isMediaActive = false,
            localRtpPort = socket.localPort,
        )
        return socket.localPort
    }

    @SuppressLint("MissingPermission")
    fun startSession(endpoint: SdpMediaEndpoint) {
        stopMediaLoops()
        val socket = rtpSocket ?: DatagramSocket(0).also {
            it.soTimeout = 1000
            rtpSocket = it
        }

        val targetAddr = runCatching { InetAddress.getByName(endpoint.remoteIp) }.getOrNull() ?: return
        remoteAddress = targetAddr
        remotePort = endpoint.remotePort
        payloadType = endpoint.payloadType
        dtmfPayloadType = endpoint.telephoneEventPayloadType ?: 101

        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val sampleRate = 8000
        val frameSamples = 160 // 20ms @ 8kHz

        _stats.value = RtpStatsSnapshot(
            isMediaActive = true,
            codec = endpoint.codecName,
            sampleRateHz = sampleRate,
            localRtpPort = socket.localPort,
            remoteEndpoint = "${endpoint.remoteIp}:${endpoint.remotePort}",
            packetsSent = 0,
            packetsReceived = 0,
            packetsLost = 0,
            jitterMs = null,
            srtpActive = false,
        )

        // Start AudioTrack playback + RTP receiver loop
        receiveJob = scope.launch {
            val minPlayBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSamples * 4)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minPlayBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()
            audioTrack = track
            runCatching { track?.play() }

            val rxBuf = ByteArray(1500)
            var lastSeq: Int? = null
            var lastTransitSamples: Double? = null
            var jitterSamples = 0.0
            var rxCount = 0L
            var lostCount = 0L

            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(rxBuf, rxBuf.size)
                    socket.receive(packet)
                    if (packet.length < 12) continue

                    val version = (rxBuf[0].toInt() ushr 6) and 0x03
                    if (version != 2) continue

                    val pt = rxBuf[1].toInt() and 0x7F
                    val seq = ((rxBuf[2].toInt() and 0xFF) shl 8) or (rxBuf[3].toInt() and 0xFF)
                    val ts = ((rxBuf[4].toLong() and 0xFF) shl 24) or
                        ((rxBuf[5].toLong() and 0xFF) shl 16) or
                        ((rxBuf[6].toLong() and 0xFF) shl 8) or
                        (rxBuf[7].toLong() and 0xFF)

                    // Real sequence loss tracking
                    val prev = lastSeq
                    if (prev != null) {
                        val delta = (seq - prev) and 0xFFFF
                        if (delta in 2..100) {
                            lostCount += (delta - 1)
                        }
                    }
                    lastSeq = seq
                    rxCount++

                    // RFC 3550 real interarrival jitter calculation
                    val arrivalSamples = (System.nanoTime() / 1_000_000.0) * (sampleRate / 1000.0)
                    val transit = arrivalSamples - ts.toDouble()
                    val prevTransit = lastTransitSamples
                    if (prevTransit != null) {
                        val d = abs(transit - prevTransit)
                        jitterSamples += (d - jitterSamples) / 16.0
                    }
                    lastTransitSamples = transit

                    if (rxCount % 10 == 0L || rxCount == 1L) {
                        _stats.value = _stats.value.copy(
                            packetsReceived = rxCount,
                            packetsLost = lostCount,
                            jitterMs = (jitterSamples / (sampleRate / 1000.0)),
                        )
                    }

                    if (!isOnHold && track != null && (pt == 0 || pt == 8)) {
                        val payloadLen = packet.length - 12
                        val pcm = ShortArray(payloadLen)
                        if (pt == 0) {
                            for (i in 0 until payloadLen) pcm[i] = G711Codec.ulawToLinear(rxBuf[12 + i])
                        } else {
                            for (i in 0 until payloadLen) pcm[i] = G711Codec.alawToLinear(rxBuf[12 + i])
                        }
                        runCatching { track.write(pcm, 0, pcm.size) }
                    }
                } catch (_: Exception) {
                    // Timeout or socket closed
                }
            }
        }

        // Start AudioRecord capture + RTP sender loop (only if RECORD_AUDIO granted)
        if (hasMicPerm) {
            sendJob = scope.launch {
                val minRecBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(frameSamples * 4)

                val recorder = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minRecBuf
                    )
                }.getOrNull()
                audioRecord = recorder
                if (recorder?.state == AudioRecord.STATE_INITIALIZED) {
                    runCatching { recorder.startRecording() }
                } else {
                    return@launch
                }

                val pcmBuf = ShortArray(frameSamples)
                val rtpPacketBuf = ByteArray(12 + frameSamples)
                var txCount = 0L

                while (isActive && !socket.isClosed) {
                    val read = runCatching { recorder.read(pcmBuf, 0, frameSamples) }.getOrDefault(-1)
                    if (read <= 0) continue

                    if (isOnHold) continue

                    val seq = sequenceNumber and 0xFFFF
                    sequenceNumber = (sequenceNumber + 1) and 0xFFFF
                    val ts = rtpTimestamp
                    rtpTimestamp += read

                    writeRtpHeader(rtpPacketBuf, payloadType, seq, ts, ssrc, marker = false)
                    for (i in 0 until read) {
                        val sample: Short = if (isMuted) 0 else pcmBuf[i]
                        rtpPacketBuf[12 + i] = if (payloadType == 8) {
                            G711Codec.linearToAlaw(sample)
                        } else {
                            G711Codec.linearToUlaw(sample)
                        }
                    }

                    runCatching {
                        socket.send(DatagramPacket(rtpPacketBuf, 12 + read, targetAddr, remotePort))
                        txCount++
                        if (txCount % 10 == 0L || txCount == 1L) {
                            _stats.value = _stats.value.copy(packetsSent = txCount)
                        }
                    }
                }
            }
        }
    }

    fun sendRfc4733Dtmf(digit: Char) {
        val eventCode = when (digit) {
            in '0'..'9' -> digit - '0'
            '*' -> 10
            '#' -> 11
            'A', 'a' -> 12
            'B', 'b' -> 13
            'C', 'c' -> 14
            'D', 'd' -> 15
            else -> return
        }
        val socket = rtpSocket ?: return
        val addr = remoteAddress ?: return
        val port = remotePort
        if (port <= 0) return

        scope.launch {
            val baseTs = rtpTimestamp
            val pkt = ByteArray(16)
            for (step in 1..4) {
                val isEnd = step == 4
                val seq = sequenceNumber and 0xFFFF
                sequenceNumber = (sequenceNumber + 1) and 0xFFFF
                writeRtpHeader(pkt, dtmfPayloadType, seq, baseTs, ssrc, marker = step == 1)
                pkt[12] = eventCode.toByte()
                pkt[13] = ((if (isEnd) 0x80 else 0x00) or 10).toByte() // E bit + volume 10
                val duration = step * 160
                pkt[14] = ((duration ushr 8) and 0xFF).toByte()
                pkt[15] = (duration and 0xFF).toByte()
                runCatching { socket.send(DatagramPacket(pkt, pkt.size, addr, port)) }
            }
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
    }

    fun setOnHold(hold: Boolean) {
        isOnHold = hold
    }

    fun stopSession() {
        stopMediaLoops()
        closeSocketOnly()
        isMuted = false
        isOnHold = false
        remoteAddress = null
        remotePort = 0
        _stats.value = RtpStatsSnapshot()
    }

    private fun stopMediaLoops() {
        sendJob?.cancel()
        sendJob = null
        receiveJob?.cancel()
        receiveJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun closeSocketOnly() {
        runCatching { rtpSocket?.close() }
        rtpSocket = null
    }

    private fun writeRtpHeader(
        buf: ByteArray,
        pt: Int,
        seq: Int,
        timestamp: Long,
        ssrc: Int,
        marker: Boolean,
    ) {
        buf[0] = 0x80.toByte() // V=2
        buf[1] = ((if (marker) 0x80 else 0x00) or (pt and 0x7F)).toByte()
        buf[2] = ((seq ushr 8) and 0xFF).toByte()
        buf[3] = (seq and 0xFF).toByte()
        buf[4] = ((timestamp ushr 24) and 0xFF).toByte()
        buf[5] = ((timestamp ushr 16) and 0xFF).toByte()
        buf[6] = ((timestamp ushr 8) and 0xFF).toByte()
        buf[7] = (timestamp and 0xFF).toByte()
        buf[8] = ((ssrc ushr 24) and 0xFF).toByte()
        buf[9] = ((ssrc ushr 16) and 0xFF).toByte()
        buf[10] = ((ssrc ushr 8) and 0xFF).toByte()
        buf[11] = (ssrc and 0xFF).toByte()
    }
}

/**
 * ITU-T G.711 μ-law (PCMU) and A-law (PCMA) codec tables for real-time 8kHz voice RTP.
 */
object G711Codec {
    private const val BIAS = 0x84
    private const val CLIP = 32635

    fun linearToUlaw(sample: Short): Byte {
        var pcm = sample.toInt()
        val sign = if (pcm < 0) {
            pcm = -pcm
            0x80
        } else {
            0x00
        }
        if (pcm > CLIP) pcm = CLIP
        pcm += BIAS

        var exponent = 7
        var mask = 0x4000
        while (exponent > 0 && (pcm and mask) == 0) {
            exponent--
            mask = mask ushr 1
        }
        val mantissa = (pcm ushr (exponent + 3)) and 0x0F
        return (sign or (exponent shl 4) or mantissa).inv().toByte()
    }

    fun ulawToLinear(ulawByte: Byte): Short {
        val ulaw = ulawByte.toInt().inv() and 0xFF
        val sign = ulaw and 0x80
        val exponent = (ulaw ushr 4) and 0x07
        val mantissa = ulaw and 0x0F
        var sample = ((mantissa shl 3) + BIAS) shl exponent
        sample -= BIAS
        return (if (sign != 0) -sample else sample).toShort()
    }

    fun linearToAlaw(sample: Short): Byte {
        var pcm = sample.toInt()
        val sign = if (pcm >= 0) {
            0x80
        } else {
            pcm = (-pcm - 1).coerceAtLeast(0)
            0x00
        }
        val companded = if (pcm >= 256) {
            var exponent = 7
            var mask = 0x4000
            while (exponent > 1 && (pcm and mask) == 0) {
                exponent--
                mask = mask ushr 1
            }
            val mantissa = (pcm ushr (exponent + 3)) and 0x0F
            (exponent shl 4) or mantissa
        } else {
            pcm ushr 4
        }
        return ((companded or sign) xor 0x55).toByte()
    }

    fun alawToLinear(alawByte: Byte): Short {
        val alaw = (alawByte.toInt() and 0xFF) xor 0x55
        val sign = alaw and 0x80
        val exponent = (alaw ushr 4) and 0x07
        val mantissa = alaw and 0x0F
        val sample = if (exponent == 0) {
            (mantissa shl 4) + 8
        } else {
            ((mantissa shl 4) + 0x108) shl (exponent - 1)
        }
        return (if (sign != 0) sample else -sample).toShort()
    }
}
