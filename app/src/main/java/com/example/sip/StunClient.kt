package com.example.sip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom

data class StunMappedEndpoint(
    val publicIp: String,
    val publicPort: Int,
)

/**
 * Genuine RFC 5389 STUN Binding Request client over UDP.
 * Resolves the device's public NAT-mapped IP and port without fabricating addresses.
 */
object StunClient {
    private const val STUN_BINDING_REQUEST = 0x0001
    private const val STUN_BINDING_SUCCESS = 0x0101
    private const val MAGIC_COOKIE = 0x2112A442
    private const val ATTR_MAPPED_ADDRESS = 0x0001
    private const val ATTR_XOR_MAPPED_ADDRESS = 0x0020

    suspend fun discoverMappedAddress(
        stunServerHostPort: String,
        socket: DatagramSocket? = null,
        timeoutMs: Int = 2500,
    ): StunMappedEndpoint? = withContext(Dispatchers.IO) {
        val cleaned = stunServerHostPort.trim().removePrefix("stun:")
        if (cleaned.isEmpty()) return@withContext null

        val host = cleaned.substringBefore(":")
        val port = cleaned.substringAfter(":", "19302").toIntOrNull() ?: 19302

        val ownSocket = socket == null
        val udp = socket ?: DatagramSocket()
        try {
            val prevTimeout = udp.soTimeout
            udp.soTimeout = timeoutMs

            val txId = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val request = ByteBuffer.allocate(20).apply {
                putShort(STUN_BINDING_REQUEST.toShort())
                putShort(0)
                putInt(MAGIC_COOKIE)
                put(txId)
            }.array()

            val serverAddress = InetAddress.getByName(host)
            udp.send(DatagramPacket(request, request.size, serverAddress, port))

            val buffer = ByteArray(512)
            val responsePacket = DatagramPacket(buffer, buffer.size)
            udp.receive(responsePacket)

            if (!ownSocket) udp.soTimeout = prevTimeout
            parseBindingResponse(buffer, responsePacket.length, txId)
        } catch (_: Exception) {
            null
        } finally {
            if (ownSocket) runCatching { udp.close() }
        }
    }

    private fun parseBindingResponse(data: ByteArray, length: Int, expectedTxId: ByteArray): StunMappedEndpoint? {
        if (length < 20) return null
        val bb = ByteBuffer.wrap(data, 0, length)
        val msgType = bb.short.toInt() and 0xFFFF
        val msgLen = bb.short.toInt() and 0xFFFF
        val cookie = bb.int
        val txId = ByteArray(12).also { bb.get(it) }

        if (msgType != STUN_BINDING_SUCCESS || cookie != MAGIC_COOKIE) return null
        if (!txId.contentEquals(expectedTxId)) return null

        val endPos = (20 + msgLen).coerceAtMost(length)
        var pos = 20
        while (pos + 4 <= endPos) {
            val attrType = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            val attrLen = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            val valueStart = pos + 4
            if (valueStart + attrLen > endPos) break

            if (attrType == ATTR_XOR_MAPPED_ADDRESS && attrLen >= 8) {
                val family = data[valueStart + 1].toInt() and 0xFF
                if (family == 0x01) { // IPv4
                    val xPort = ((data[valueStart + 2].toInt() and 0xFF) shl 8) or (data[valueStart + 3].toInt() and 0xFF)
                    val mappedPort = xPort xor (MAGIC_COOKIE ushr 16)
                    val cookieBytes = byteArrayOf(
                        ((MAGIC_COOKIE ushr 24) and 0xFF).toByte(),
                        ((MAGIC_COOKIE ushr 16) and 0xFF).toByte(),
                        ((MAGIC_COOKIE ushr 8) and 0xFF).toByte(),
                        (MAGIC_COOKIE and 0xFF).toByte(),
                    )
                    val ipBytes = ByteArray(4) { i ->
                        (data[valueStart + 4 + i].toInt() xor cookieBytes[i].toInt()).toByte()
                    }
                    val ip = InetAddress.getByAddress(ipBytes).hostAddress ?: return null
                    return StunMappedEndpoint(ip, mappedPort)
                }
            } else if (attrType == ATTR_MAPPED_ADDRESS && attrLen >= 8) {
                val family = data[valueStart + 1].toInt() and 0xFF
                if (family == 0x01) {
                    val mappedPort = ((data[valueStart + 2].toInt() and 0xFF) shl 8) or (data[valueStart + 3].toInt() and 0xFF)
                    val ipBytes = data.copyOfRange(valueStart + 4, valueStart + 8)
                    val ip = InetAddress.getByAddress(ipBytes).hostAddress ?: return null
                    return StunMappedEndpoint(ip, mappedPort)
                }
            }

            // Attributes are padded to 4-byte boundaries
            val paddedLen = (attrLen + 3) and 3.inv()
            pos = valueStart + paddedLen
        }
        return null
    }
}
