package com.example.sip

/**
 * Pure, deterministic reliability helpers for SIP connection recovery,
 * duplicate event suppression, network-switch debouncing, and long-duration call tracking.
 */
object SipReconnectPolicy {
    private val backoffScheduleMs = longArrayOf(3_000L, 6_000L, 12_000L, 24_000L, 45_000L, 60_000L)

    fun nextDelayMs(attempt: Int): Long {
        val index = attempt.coerceAtLeast(0).coerceAtMost(backoffScheduleMs.lastIndex)
        return backoffScheduleMs[index]
    }
}

/**
 * Prevents duplicate SIP registrations and duplicate incoming SIP INVITE notifications
 * caused by RFC 3261 UDP retransmissions or repeated ForegroundService starts.
 */
class EventDeduplicator(
    private val windowMillis: Long = 4_000L,
) {
    private val seenEvents = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldProcess(eventKey: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (eventKey.isBlank()) return true
        // Evict expired entries to keep memory strictly bounded
        val iterator = seenEvents.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMillis - entry.value > windowMillis) {
                iterator.remove()
            }
        }
        val lastSeen = seenEvents[eventKey]
        if (lastSeen != null && (nowMillis - lastSeen) <= windowMillis) {
            return false
        }
        seenEvents[eventKey] = nowMillis
        if (seenEvents.size > 64) {
            val oldestKey = seenEvents.entries.firstOrNull()?.key
            if (oldestKey != null) seenEvents.remove(oldestKey)
        }
        return true
    }

    @Synchronized
    fun clear(eventKey: String? = null) {
        if (eventKey == null) seenEvents.clear() else seenEvents.remove(eventKey)
    }
}

/**
 * Coalesces rapid Android ConnectivityManager network transitions (e.g. Wi-Fi -> 5G handoff
 * firing multiple onAvailable/onCapabilitiesChanged events within milliseconds) into a single
 * clean SIP reconnect trigger.
 */
class NetworkSwitchDebouncer(
    private val debounceWindowMs: Long = 1_500L,
) {
    private var lastNetworkSignature: String? = null
    private var lastAcceptedAtMillis: Long = 0L

    @Synchronized
    fun onNetworkEvent(signature: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val changed = signature != lastNetworkSignature
        val elapsed = nowMillis - lastAcceptedAtMillis
        if (!changed && elapsed < debounceWindowMs) {
            return false
        }
        if (changed || elapsed >= debounceWindowMs) {
            lastNetworkSignature = signature
            lastAcceptedAtMillis = nowMillis
            return true
        }
        return false
    }

    @Synchronized
    fun reset() {
        lastNetworkSignature = null
        lastAcceptedAtMillis = 0L
    }
}

/**
 * Safe RTP sequence/packet loss & duration accumulator that handles 16-bit RTP sequence
 * wrap-around cleanly during multi-hour long-duration SIP calls.
 */
class LongCallRtpTracker {
    var packetsReceived: Long = 0L
        private set
    var packetsLost: Long = 0L
        private set
    private var lastSeq: Int? = null

    fun recordIncomingPacket(sequenceNumber16Bit: Int) {
        val seq = sequenceNumber16Bit and 0xFFFF
        val prev = lastSeq
        if (prev != null) {
            val delta = (seq - prev) and 0xFFFF
            if (delta in 2..1000) {
                packetsLost += (delta - 1).toLong()
            }
        }
        lastSeq = seq
        packetsReceived++
    }

    fun packetLossPercent(): Double? {
        val expected = packetsReceived + packetsLost
        return if (expected > 0L) (packetsLost.toDouble() / expected.toDouble()) * 100.0 else null
    }
}
