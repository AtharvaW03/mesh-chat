package com.meshchat.android.ble

import android.util.Log
import com.meshchat.android.model.RoutedPacket
import com.meshchat.android.protocol.MeshPacket
import com.meshchat.android.util.toHexString
import kotlinx.coroutines.*
import kotlin.random.Random

/**
 * Centralized packet relay management.
 * Handles all relay decisions and logic for mesh packets.
 */
class PacketRelayManager(private val myPeerID: String) {

    companion object {
        private const val TAG = "PacketRelayManager"
    }

    var delegate: PacketRelayManagerDelegate? = null
    private val relayScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    suspend fun handlePacketRelay(routed: RoutedPacket) {
        val packet = routed.packet
        val peerID = routed.peerID ?: "unknown"

        if (isPacketAddressedToMe(packet)) return
        if (peerID == myPeerID) return

        if (packet.ttl == 0u.toUByte()) {
            Log.d(TAG, "TTL expired, not relaying packet")
            return
        }

        val relayPacket = packet.copy(ttl = (packet.ttl - 1u).toUByte())

        // Source-based routing
        val route = relayPacket.route
        if (!route.isNullOrEmpty()) {
            if (route.map { it.toHexString() }.toSet().size < route.size) {
                Log.w(TAG, "Packet with duplicate hops dropped")
                return
            }
            val myIdBytes = hexStringToPeerBytes(myPeerID)
            val index = route.indexOfFirst { it.contentEquals(myIdBytes) }
            if (index >= 0) {
                val nextHopIdHex: String? = run {
                    val nextIndex = index + 1
                    if (nextIndex < route.size) {
                        route[nextIndex].toHexString()
                    } else {
                        relayPacket.recipientID?.toHexString()
                    }
                }
                if (nextHopIdHex != null) {
                    val success = try {
                        delegate?.sendToPeer(nextHopIdHex, RoutedPacket(relayPacket, peerID, routed.relayAddress)) ?: false
                    } catch (_: Exception) { false }
                    if (success) {
                        Log.i(TAG, "Source-route relay: ${peerID.take(8)} -> ${nextHopIdHex.take(8)}")
                        return
                    }
                }
            }
        }

        val shouldRelay = shouldRelayPacket(relayPacket, peerID)
        if (shouldRelay) {
            relayPacket(RoutedPacket(relayPacket, peerID, routed.relayAddress))
        }
    }

    internal fun isPacketAddressedToMe(packet: MeshPacket): Boolean {
        val recipientID = packet.recipientID ?: return false
        val broadcastRecipient = delegate?.getBroadcastRecipient()
        if (broadcastRecipient != null && recipientID.contentEquals(broadcastRecipient)) {
            return false
        }
        return recipientID.toHexString() == myPeerID
    }

    private fun shouldRelayPacket(packet: MeshPacket, fromPeerID: String): Boolean {
        if (packet.ttl >= 4u) return true

        val networkSize = delegate?.getNetworkSize() ?: 1
        if (networkSize <= 3) return true

        val relayProb = when {
            networkSize <= 10 -> 1.0
            networkSize <= 30 -> 0.85
            networkSize <= 50 -> 0.7
            networkSize <= 100 -> 0.55
            else -> 0.4
        }
        return Random.nextDouble() < relayProb
    }

    private fun relayPacket(routed: RoutedPacket) {
        delegate?.broadcastPacket(routed)
    }

    fun getDebugInfo(): String {
        return buildString {
            appendLine("=== Packet Relay Manager ===")
            appendLine("My Peer ID: $myPeerID")
            appendLine("Network Size: ${delegate?.getNetworkSize() ?: "unknown"}")
        }
    }

    fun shutdown() {
        relayScope.cancel()
    }
}

interface PacketRelayManagerDelegate {
    fun getNetworkSize(): Int
    fun getBroadcastRecipient(): ByteArray
    fun broadcastPacket(routed: RoutedPacket)
    fun sendToPeer(peerID: String, routed: RoutedPacket): Boolean
}

private fun hexStringToPeerBytes(hex: String): ByteArray {
    val result = ByteArray(8)
    var idx = 0
    var out = 0
    while (idx + 1 < hex.length && out < 8) {
        val b = hex.substring(idx, idx + 2).toIntOrNull(16)?.toByte() ?: 0
        result[out++] = b
        idx += 2
    }
    return result
}
