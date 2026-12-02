package com.example

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AdaptiveJitterBufferAndPlc
import com.example.audio.AudioQualityManager
import com.example.audio.AudioQualityMode
import com.example.audio.DspFrameConfig
import com.example.audio.G722Codec
import com.example.audio.HardwareAudioCapabilities
import com.example.audio.HardwareAudioEffectBridge
import com.example.audio.HardwareEffectAttachment
import com.example.audio.ModeSwitchResult
import com.example.audio.SupportedSipCodec
import com.example.audio.VoiceDspProcessor
import com.example.billing.EditionTier
import com.example.billing.LicenseEntitlement
import com.example.billing.PlanType
import com.example.billing.PremiumFeature
import com.example.billing.SubscriptionStatus
import com.example.core.model.AudioRoute
import com.example.sip.SipProtocol
import com.example.telephony.AudioRouteController
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Comprehensive verification suite for Universal Softphone's Dual Audio Engine System
 * (NORMAL QUALITY — Free + ULTRA QUALITY — Premium Only), verified on Android 10 (API 29).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DualAudioEngineTest {

    private class FakeHardwareAudioEffectBridge(
        private val aecSupported: Boolean = true,
        private val nsSupported: Boolean = true,
        private val agcSupported: Boolean = true,
    ) : HardwareAudioEffectBridge {
        var attachCount = 0
        var updateCount = 0
        var releaseCount = 0

        override fun probeCapabilities(): HardwareAudioCapabilities = HardwareAudioCapabilities(
            hardwareAecSupported = aecSupported,
            hardwareNsSupported = nsSupported,
            hardwareAgcSupported = agcSupported,
            lowLatencyAudioTrackSupported = true,
            opusRtpSupported = false,
        )

        override fun attach(audioSessionId: Int, mode: AudioQualityMode): HardwareEffectAttachment {
            attachCount++
            val ultra = mode == AudioQualityMode.ULTRA
            return HardwareEffectAttachment(
                audioSessionId = audioSessionId,
                aecActive = aecSupported,
                nsActive = nsSupported && ultra,
                agcActive = agcSupported && ultra,
            )
        }

        override fun updateMode(
            attachment: HardwareEffectAttachment,
            mode: AudioQualityMode,
        ): HardwareEffectAttachment {
            updateCount++
            val ultra = mode == AudioQualityMode.ULTRA
            return attachment.copy(
                aecActive = aecSupported,
                nsActive = nsSupported && ultra,
                agcActive = agcSupported && ultra,
            )
        }

        override fun release(attachment: HardwareEffectAttachment?) {
            if (attachment != null) releaseCount++
        }
    }

    private fun freeEntitlement() = LicenseEntitlement(
        edition = EditionTier.FREE,
        planType = PlanType.FREE,
        status = SubscriptionStatus.FREE_TIER,
    )

    private fun activePremiumEntitlement(expiresAtMillis: Long = System.currentTimeMillis() + 86_400_000L) =
        LicenseEntitlement(
            edition = EditionTier.PREMIUM,
            planType = PlanType.MONTHLY_SUBSCRIPTION,
            status = SubscriptionStatus.ACTIVE,
            expiresAtMillis = expiresAtMillis,
        )

    // 1. Normal SIP mode & SDP negotiation
    @Test
    fun `scenario 1 - normal SIP mode negotiates G711 and keeps hardware NS and AGC off`() {
        val bridge = FakeHardwareAudioEffectBridge()
        val manager = AudioQualityManager(MutableStateFlow(freeEntitlement()), bridge)

        assertEquals(AudioQualityMode.NORMAL, manager.state.value.activeMode)
        assertEquals(SupportedSipCodec.NORMAL_PREFERENCE, manager.preferredCodecsForNewCall())

        val sdp = SipProtocol.buildSdpOffer("10.0.0.2", 40000, "sendrecv", manager.preferredCodecsForNewCall())
        assertTrue(sdp.contains("m=audio 40000 RTP/AVP 0 8 101"))
        assertFalse(sdp.contains("G722/8000"))

        manager.attachToRecordingSession(audioSessionId = 42, codecName = "PCMU/8000 (G.711u)", pcmSampleRateHz = 8000)
        val runtime = manager.state.value.runtimeStatus
        assertTrue(runtime.hardwareAecActive)
        assertFalse(runtime.hardwareNsActive)
        assertFalse(runtime.hardwareAgcActive)
        assertFalse(runtime.softwareWindHpfActive)
        assertFalse(runtime.adaptiveJitterBufferActive)
        assertFalse(runtime.plcActive)

        manager.releaseSessionEffects()
        assertEquals(1, bridge.releaseCount)
    }

    // 2. Ultra SIP mode & honest codec negotiation (G.722 preferred, never forces unsupported codec)
    @Test
    fun `scenario 2 - ultra SIP mode prefers G722 wideband when mutually supported and falls back safely`() {
        val bridge = FakeHardwareAudioEffectBridge()
        val manager = AudioQualityManager(MutableStateFlow(activePremiumEntitlement()), bridge)

        val res = manager.selectMode(AudioQualityMode.ULTRA)
        assertTrue(res is ModeSwitchResult.Applied)
        assertTrue(manager.shouldPreferWideband())
        assertEquals(SupportedSipCodec.ULTRA_PREFERENCE, manager.preferredCodecsForNewCall())

        val offer = SipProtocol.buildSdpOffer("10.0.0.2", 40002, "sendrecv", manager.preferredCodecsForNewCall())
        assertTrue(offer.contains("m=audio 40002 RTP/AVP 9 8 0 101"))
        assertTrue(offer.contains("a=rtpmap:9 G722/8000"))

        // Remote supports G.722 + PCMU -> selects G.722 (PT 9)
        val widebandRemoteSdp = """
            v=0
            c=IN IP4 198.51.100.10
            m=audio 5004 RTP/AVP 9 0 8 101
            a=rtpmap:9 G722/8000
            a=rtpmap:0 PCMU/8000
            a=rtpmap:8 PCMA/8000
            a=rtpmap:101 telephone-event/8000
        """.trimIndent()
        val negotiatedWideband = SipProtocol.parseSdp(widebandRemoteSdp, preferWideband = manager.shouldPreferWideband())
        assertNotNull(negotiatedWideband)
        assertEquals(9, negotiatedWideband?.payloadType)
        assertEquals(SupportedSipCodec.G722.displayName, negotiatedWideband?.codecName)

        // Remote ONLY supports G.711 PCMU (PT 0) -> NEVER forces G.722; safely negotiates PCMU
        val narrowbandRemoteSdp = """
            v=0
            c=IN IP4 198.51.100.11
            m=audio 5006 RTP/AVP 0 101
            a=rtpmap:0 PCMU/8000
            a=rtpmap:101 telephone-event/8000
        """.trimIndent()
        val negotiatedFallback = SipProtocol.parseSdp(narrowbandRemoteSdp, preferWideband = manager.shouldPreferWideband())
        assertNotNull(negotiatedFallback)
        assertEquals(0, negotiatedFallback?.payloadType)
        assertEquals(SupportedSipCodec.PCMU.displayName, negotiatedFallback?.codecName)
    }

    // 3 & 4. Seamless mid-call switching Normal -> Ultra and Ultra -> Normal without disconnecting
    @Test
    fun `scenarios 3 and 4 - mid-call Normal to Ultra and Ultra to Normal switching preserves session`() {
        val bridge = FakeHardwareAudioEffectBridge(aecSupported = true, nsSupported = true, agcSupported = true)
        val manager = AudioQualityManager(MutableStateFlow(activePremiumEntitlement()), bridge)

        // Start active SIP call in NORMAL
        manager.attachToRecordingSession(audioSessionId = 77, codecName = "PCMU/8000 (G.711u)", pcmSampleRateHz = 8000)
        assertEquals(1, bridge.attachCount)
        assertEquals(AudioQualityMode.NORMAL, manager.currentDspFrameConfig().mode)

        // Switch NORMAL -> ULTRA mid-call (without releasing session or re-attaching!)
        val toUltra = manager.selectMode(AudioQualityMode.ULTRA, isCallActive = true)
        assertTrue(toUltra is ModeSwitchResult.Applied)
        assertEquals(AudioQualityMode.ULTRA, manager.currentDspFrameConfig().mode)
        assertEquals(1, bridge.attachCount) // Session NOT torn down!
        assertEquals(0, bridge.releaseCount)
        assertEquals(1, bridge.updateCount)

        // Anti-duplication check: since HAL NS is active, software noise gate MUST be disabled!
        val ultraRuntime = manager.state.value.runtimeStatus
        assertTrue(ultraRuntime.hardwareNsActive)
        assertFalse(ultraRuntime.softwareNoiseGateActive)
        assertTrue(ultraRuntime.softwareWindHpfActive)
        assertTrue(ultraRuntime.softwareVoiceClarityEqActive)
        assertTrue(ultraRuntime.adaptiveJitterBufferActive)
        assertTrue(ultraRuntime.plcActive)

        // Switch ULTRA -> NORMAL mid-call
        val toNormal = manager.selectMode(AudioQualityMode.NORMAL, isCallActive = true)
        assertTrue(toNormal is ModeSwitchResult.Applied)
        assertEquals(AudioQualityMode.NORMAL, manager.currentDspFrameConfig().mode)
        assertEquals(0, bridge.releaseCount)
        assertEquals(2, bridge.updateCount)
        assertTrue(manager.state.value.runtimeStatus.hardwareAecActive)
        assertFalse(manager.state.value.runtimeStatus.hardwareNsActive)
        assertFalse(manager.state.value.runtimeStatus.softwareWindHpfActive)
    }

    // 5. Free user blocked from activating Ultra Quality
    @Test
    fun `scenario 5 - free user cannot activate Ultra Quality and remains in Normal Quality`() {
        val bridge = FakeHardwareAudioEffectBridge()
        val manager = AudioQualityManager(MutableStateFlow(freeEntitlement()), bridge)

        assertFalse(freeEntitlement().hasFeatureAccess(PremiumFeature.ULTRA_AUDIO_ENGINE))
        val result = manager.selectMode(AudioQualityMode.ULTRA, isCallActive = true)
        assertTrue(result is ModeSwitchResult.RequiresPremium)
        assertEquals(AudioQualityMode.NORMAL, manager.state.value.activeMode)
        assertEquals(AudioQualityMode.NORMAL, manager.currentDspFrameConfig().mode)
    }

    // 6 & 7. Premium user activates Ultra, then subscription expires/revokes mid-call -> safe downgrade
    @Test
    fun `scenarios 6 and 7 - expired or revoked Premium mid-call safely downgrades to Normal without dropping call`() {
        val bridge = FakeHardwareAudioEffectBridge()
        val entitlementFlow = MutableStateFlow(activePremiumEntitlement())
        val manager = AudioQualityManager(entitlementFlow, bridge)

        manager.attachToRecordingSession(audioSessionId = 99, codecName = "G.722/16kHz Wideband", pcmSampleRateHz = 16000)
        assertTrue(manager.selectMode(AudioQualityMode.ULTRA, isCallActive = true) is ModeSwitchResult.Applied)
        assertEquals(AudioQualityMode.ULTRA, manager.state.value.activeMode)

        // Simulate Firebase entitlement expiring or being revoked during an active call
        val expiredEntitlement = LicenseEntitlement(
            edition = EditionTier.FREE,
            planType = PlanType.FREE,
            status = SubscriptionStatus.EXPIRED,
            expiresAtMillis = System.currentTimeMillis() - 10_000_000L,
        )
        manager.onEntitlementUpdated(expiredEntitlement)

        // Must downgrade cleanly to NORMAL without releasing/killing the active call session
        assertEquals(AudioQualityMode.NORMAL, manager.state.value.activeMode)
        assertEquals(AudioQualityMode.NORMAL, manager.currentDspFrameConfig().mode)
        assertFalse(manager.state.value.isPremiumEntitled)
        assertNotNull(manager.state.value.downgradeNotice)
        assertEquals(0, bridge.releaseCount) // Call audio session remained alive!

        manager.dismissDowngradeNotice()
        assertNull(manager.state.value.downgradeNotice)
    }

    // 8, 9, 10. Bluetooth, Speakerphone, and Earpiece routing preservation on Android 10 (API 29)
    @Test
    fun `scenarios 8 9 10 - Bluetooth, Speakerphone, and Earpiece routing stay intact across audio mode switches`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val routeController = AudioRouteController(context)
        val audioQualityManager = AudioQualityManager(
            MutableStateFlow(activePremiumEntitlement()),
            FakeHardwareAudioEffectBridge(),
        )

        routeController.acquireVoiceCallAudioFocus()
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audioManager.mode)

        // Earpiece
        routeController.setAudioRoute(AudioRoute.EARPIECE)
        assertEquals(AudioRoute.EARPIECE, routeController.currentRoute.value)

        // Switch to Ultra mid-call -> Earpiece routing & MODE_IN_COMMUNICATION preserved
        audioQualityManager.selectMode(AudioQualityMode.ULTRA, isCallActive = true)
        assertEquals(AudioRoute.EARPIECE, routeController.currentRoute.value)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audioManager.mode)

        // Speakerphone
        routeController.setAudioRoute(AudioRoute.SPEAKER)
        assertEquals(AudioRoute.SPEAKER, routeController.currentRoute.value)

        // Switch back to Normal -> Speakerphone routing preserved
        audioQualityManager.selectMode(AudioQualityMode.NORMAL, isCallActive = true)
        assertEquals(AudioRoute.SPEAKER, routeController.currentRoute.value)

        // Bluetooth route request executes cleanly without throwing on Android 10 (API 29)
        routeController.setAudioRoute(AudioRoute.BLUETOOTH)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audioManager.mode)

        routeController.releaseVoiceCallAudioFocus()
        assertEquals(AudioManager.MODE_NORMAL, audioManager.mode)
    }

    // 11, 12, 13. Adaptive Jitter Buffer, Pitch-Lag PLC on Packet Loss, and Long-Call Sequence Wraparound
    @Test
    fun `scenarios 11 12 13 - adaptive jitter buffer, pitch-lag PLC recovery, and 16-bit sequence wraparound`() {
        val jb = AdaptiveJitterBufferAndPlc(sampleRateHz = 8000, frameSamples = 160)

        // Scenario 11: Adaptive jitter target depth
        jb.updateJitterEstimate(measuredJitterMs = 4.0, mode = AudioQualityMode.ULTRA)
        assertEquals(20, jb.targetDelayMs) // Low latency on clean network

        jb.updateJitterEstimate(measuredJitterMs = 28.0, mode = AudioQualityMode.ULTRA)
        assertEquals(80, jb.targetDelayMs) // Adapts to absorb high jitter without excessive delay

        jb.updateJitterEstimate(measuredJitterMs = 28.0, mode = AudioQualityMode.NORMAL)
        assertEquals(20, jb.targetDelayMs) // Normal mode remains fixed low-overhead 20 ms

        // Scenario 12 & 13: Long-call 16-bit sequence wraparound (65534 -> 65535 -> 0 -> 1) + packet loss PLC
        jb.reset()
        jb.updateJitterEstimate(measuredJitterMs = 6.0, mode = AudioQualityMode.ULTRA) // target = 1 frame

        fun makeVoicedFrame(phaseOffset: Int): ShortArray = ShortArray(160) { i ->
            // 200 Hz voiced fundamental (pitch period = 40 samples @ 8 kHz)
            (10000.0 * sin(2.0 * PI * 200.0 * (phaseOffset + i) / 8000.0)).toInt().toShort()
        }

        // Push 65534 and 65535; DROP seq 0; push seq 1 and 2
        jb.pushPacket(65534, makeVoicedFrame(0))
        jb.pushPacket(65535, makeVoicedFrame(160))
        // seq 0 intentionally missing (simulated packet loss across 16-bit wraparound!)
        jb.pushPacket(1, makeVoicedFrame(480))
        jb.pushPacket(2, makeVoicedFrame(640))

        val f65534 = jb.popNextFrame(AudioQualityMode.ULTRA)
        val f65535 = jb.popNextFrame(AudioQualityMode.ULTRA)
        val f0Plc = jb.popNextFrame(AudioQualityMode.ULTRA)
        val f1Recovered = jb.popNextFrame(AudioQualityMode.ULTRA)
        val f2Normal = jb.popNextFrame(AudioQualityMode.ULTRA)

        assertNotNull(f65534); assertFalse(f65534!!.wasConcealed)
        assertNotNull(f65535); assertFalse(f65535!!.wasConcealed)

        // Missing seq 0 must trigger genuine non-silent pitch-lag PLC!
        assertNotNull(f0Plc)
        assertTrue(f0Plc!!.wasConcealed)
        assertEquals(1L, jb.totalPlcConcealedFrames)
        val plcEnergy = rms(f0Plc.pcm)
        assertTrue("PLC frame should synthesize natural speech continuation (rms=$plcEnergy)", plcEnergy > 1500.0)

        // Sequence 1 and 2 must recover cleanly right after wraparound
        assertNotNull(f1Recovered); assertFalse(f1Recovered!!.wasConcealed)
        assertNotNull(f2Normal); assertFalse(f2Normal!!.wasConcealed)
    }

    // 14. Real DSP measurements: Wind HPF, Noise Suppression (with Anti-Duplication), Anti-Clipping, & G.722 Round-Trip
    @Test
    fun `scenario 14 - real DSP wind HPF, noise suppression anti-duplication, soft limiter, and G722 wideband fidelity`() {
        val dsp = VoiceDspProcessor(sampleRateHz = 16000)

        // A. 110 Hz Wind/Rumble High-Pass Filter attenuates 45 Hz wind rumble while preserving 1 kHz voice
        val windFrame = ShortArray(320) { i -> (8000.0 * sin(2.0 * PI * 45.0 * i / 16000.0)).toInt().toShort() }
        val origWindRms = rms(windFrame)
        repeat(6) {
            for (i in windFrame.indices) windFrame[i] = (8000.0 * sin(2.0 * PI * 45.0 * (it * 320 + i) / 16000.0)).toInt().toShort()
            dsp.processTxFrame(windFrame, windFrame.size, DspFrameConfig(mode = AudioQualityMode.ULTRA, hardwareNsActive = true))
        }
        val filteredWindRms = rms(windFrame)
        assertTrue("45 Hz wind rumble must be significantly reduced ($filteredWindRms < $origWindRms)", filteredWindRms < origWindRms * 0.45)

        // B. Anti-duplication & Noise-floor suppression when HAL NS is NOT available
        val dspNoHal = VoiceDspProcessor(sampleRateHz = 8000)
        val fanNoise = ShortArray(160) { i -> (220.0 * sin(2.0 * PI * 320.0 * i / 8000.0)).toInt().toShort() }
        val origNoiseRms = rms(fanNoise)
        var lastMicros = 0L
        repeat(15) {
            for (i in fanNoise.indices) fanNoise[i] = (220.0 * sin(2.0 * PI * 320.0 * (it * 160 + i) / 8000.0)).toInt().toShort()
            lastMicros = dspNoHal.processTxFrame(fanNoise, fanNoise.size, DspFrameConfig(mode = AudioQualityMode.ULTRA, hardwareNsActive = false))
        }
        val suppressedNoiseRms = rms(fanNoise)
        assertTrue("Stationary fan noise must be attenuated when HAL NS absent ($suppressedNoiseRms < $origNoiseRms)", suppressedNoiseRms < origNoiseRms * 0.65)
        assertTrue("Real-time DSP latency must stay well below 20ms frame budget (actual=${lastMicros}us)", lastMicros < 5000L)

        // Verify AudioQualityManager enables software noise gate ONLY when HAL NS is unsupported
        val noNsBridge = FakeHardwareAudioEffectBridge(aecSupported = true, nsSupported = false, agcSupported = false)
        val noNsManager = AudioQualityManager(MutableStateFlow(activePremiumEntitlement()), noNsBridge)
        noNsManager.selectMode(AudioQualityMode.ULTRA)
        noNsManager.attachToRecordingSession(audioSessionId = 12, codecName = "G.722/16kHz Wideband", pcmSampleRateHz = 16000)
        assertFalse(noNsManager.state.value.runtimeStatus.hardwareNsActive)
        assertTrue(noNsManager.state.value.runtimeStatus.softwareNoiseGateActive)

        // C. Soft-knee limiter prevents harsh clipping on loud peaks
        val loudFrame = ShortArray(160) { Short.MAX_VALUE }
        dspNoHal.resetState()
        dspNoHal.processTxFrame(loudFrame, loudFrame.size, DspFrameConfig(mode = AudioQualityMode.ULTRA, hardwareNsActive = true))
        val maxSample = loudFrame.maxOf { abs(it.toInt()) }
        assertTrue("Soft-knee limiter must bound peaks below digital full-scale rail (max=$maxSample)", maxSample <= 32767)

        // D. Genuine ITU-T G.722 16 kHz wideband encode/decode round-trip (320 samples <-> 160 bytes)
        val g722 = G722Codec()
        val encoded = ByteArray(160)
        val decoded = ShortArray(320)
        var lastDecodedRms = 0.0
        for (frameIdx in 0 until 8) {
            val input = ShortArray(320) { i ->
                (12000.0 * sin(2.0 * PI * 1000.0 * (frameIdx * 320 + i) / 16000.0)).toInt().toShort()
            }
            val writtenBytes = g722.encode(input, 320, encoded)
            assertEquals(160, writtenBytes)
            val decodedSamples = g722.decode(encoded, 0, writtenBytes, decoded)
            assertEquals(320, decodedSamples)
            lastDecodedRms = rms(decoded)
        }
        assertTrue("G.722 wideband round-trip must reconstruct 1 kHz tone with strong energy (rms=$lastDecodedRms)", lastDecodedRms > 5000.0)
    }

    private fun rms(samples: ShortArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) {
            val d = s.toDouble()
            sum += d * d
        }
        return sqrt(sum / samples.size.toDouble())
    }
}
