package com.meshchat.android.ble

import android.util.Log
import com.meshchat.android.crypto.EncryptionService
import com.meshchat.android.protocol.MeshPacket
import com.meshchat.android.protocol.MessageType
import com.meshchat.android.model.RoutedPacket
import com.meshchat.android.util.toHexString
import kotlinx.coroutines.*
import java.util.*

/**
 * Manages security aspects of the mesh network including duplicate detection,
 * replay attack protection, and key exchange handling
 */
class SecurityManager(private val encryptionService: EncryptionService, private val myPeerID: String) {

    companion object {
        private const val TAG = "SecurityManager"
        private const val MESSAGE_TIMEOUT = com.meshchat.android.AppConstants.Security.MESSAGE_TIMEOUT_MS
        private const val CLEANUP_INTERVAL = com.meshchat.android.AppConstants.Security.CLEANUP_INTERVAL_MS
        private const val MAX_PROCESSED_MESSAGES = com.meshchat.android.AppConstants.Security.MAX_PROCESSED_MESSAGES
        private const val MAX_PROCESSED_KEY_EXCHANGES = com.meshchat.android.AppConstants.Security.MAX_PROCESSED_KEY_EXCHANGES
    }

    private val processedMessages = Collections.synchronizedSet(mutableSetOf<String>())
    private val processedKeyExchanges = Collections.synchronizedSet(mutableSetOf<String>())
    private val messageTimestamps = Collections.synchronizedMap(mutableMapOf<String, Long>())

    var delegate: SecurityManagerDelegate? = null
    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        startPeriodicCleanup()
    }

    fun validatePacket(packet: MeshPacket, peerID: String): Boolean {
        if (peerID == myPeerID) return false

        val currentTime = System.currentTimeMillis()
        val messageType = MessageType.fromValue(packet.type)
        val messageID = generateMessageID(packet, peerID)

        if (processedMessages.contains(messageID)) {
            val isFreshAnnounce = messageType == MessageType.ANNOUNCE &&
                    packet.ttl >= com.meshchat.android.AppConstants.MESSAGE_TTL_HOPS
            if (!isFreshAnnounce) {
                return false
            }
        }

        processedMessages.add(messageID)
        messageTimestamps[messageID] = currentTime

        if (!verifyPacketSignature(packet, peerID)) {
            Log.w(TAG, "Dropping packet from $peerID due to signature verification failure")
            return false
        }

        return true
    }

    suspend fun handleNoiseHandshake(routed: RoutedPacket): Boolean {
        val packet = routed.packet
        val peerID = routed.peerID ?: "unknown"

        if (packet.recipientID?.toHexString() != myPeerID) return false
        if (peerID == myPeerID) return false

        var forcedRehandshake = false
        if (encryptionService.hasEstablishedSession(peerID)) {
            Log.d(TAG, "Received new Noise handshake from $peerID with existing session. Dropping old session.")
            try {
                encryptionService.removePeer(peerID)
                forcedRehandshake = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove existing Noise session for $peerID: ${e.message}")
            }
        }

        if (packet.payload.isEmpty()) return false

        val exchangeKey = "$peerID-${packet.payload.sliceArray(0 until minOf(16, packet.payload.size)).contentHashCode()}"
        if (!forcedRehandshake && processedKeyExchanges.contains(exchangeKey)) return false
        processedKeyExchanges.add(exchangeKey)

        try {
            val response = encryptionService.processHandshakeMessage(packet.payload, peerID)
            if (response != null) {
                delegate?.sendHandshakeResponse(peerID, response)
            }
            if (encryptionService.hasEstablishedSession(peerID)) {
                delegate?.onKeyExchangeCompleted(peerID, packet.payload)
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process Noise handshake from $peerID: ${e.message}")
            return false
        }
    }

    fun verifySignature(packet: MeshPacket, peerID: String): Boolean {
        return packet.signature?.let { signature ->
            try {
                encryptionService.verify(signature, packet.payload, peerID)
            } catch (e: Exception) {
                false
            }
        } ?: true
    }

    fun signPacket(payload: ByteArray): ByteArray? {
        return try {
            encryptionService.sign(payload)
        } catch (e: Exception) {
            null
        }
    }

    fun encryptForPeer(data: ByteArray, recipientPeerID: String): ByteArray? {
        return try {
            encryptionService.encrypt(data, recipientPeerID)
        } catch (e: Exception) {
            null
        }
    }

    fun decryptFromPeer(encryptedData: ByteArray, senderPeerID: String): ByteArray? {
        return try {
            encryptionService.decrypt(encryptedData, senderPeerID)
        } catch (e: Exception) {
            null
        }
    }

    fun getCombinedPublicKeyData(): ByteArray {
        return encryptionService.getCombinedPublicKeyData()
    }

    private fun generateMessageID(packet: MeshPacket, peerID: String): String {
        return when (MessageType.fromValue(packet.type)) {
            MessageType.FRAGMENT -> {
                "${packet.timestamp}-$peerID-${packet.type}-${packet.payload.contentHashCode()}"
            }
            else -> {
                val payloadHash = packet.payload.sliceArray(0 until minOf(64, packet.payload.size)).contentHashCode()
                "${packet.timestamp}-$peerID-$payloadHash"
            }
        }
    }

    private fun verifyPacketSignature(packet: MeshPacket, peerID: String): Boolean {
        try {
            if (MessageType.fromValue(packet.type) !in setOf(
                    MessageType.ANNOUNCE,
                    MessageType.MESSAGE,
                    MessageType.FILE_TRANSFER
                )) {
                return true
            }

            if (packet.signature == null) {
                Log.w(TAG, "No signature on packet type ${packet.type} from $peerID")
                return false
            }

            var signingPublicKey: ByteArray? = null

            if (MessageType.fromValue(packet.type) == MessageType.ANNOUNCE) {
                try {
                    val announcement = com.meshchat.android.model.IdentityAnnouncement.decode(packet.payload)
                    signingPublicKey = announcement?.signingPublicKey
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to decode announcement for key extraction: ${e.message}")
                }
            } else {
                val peerInfo = delegate?.getPeerInfo(peerID)
                signingPublicKey = peerInfo?.signingPublicKey
            }

            if (signingPublicKey == null) return false

            val packetDataForSigning = packet.toBinaryDataForSigning() ?: return false

            return encryptionService.verifyEd25519Signature(
                packet.signature!!,
                packetDataForSigning,
                signingPublicKey
            )
        } catch (e: Exception) {
            Log.e(TAG, "Signature verification error for $peerID: ${e.message}")
            return false
        }
    }

    fun hasKeysForPeer(peerID: String): Boolean {
        return encryptionService.hasEstablishedSession(peerID)
    }

    fun getDebugInfo(): String {
        return buildString {
            appendLine("=== Security Manager ===")
            appendLine("Processed Messages: ${processedMessages.size}")
            appendLine("Processed Key Exchanges: ${processedKeyExchanges.size}")
        }
    }

    private fun startPeriodicCleanup() {
        managerScope.launch {
            while (isActive) {
                delay(CLEANUP_INTERVAL)
                cleanupOldData()
            }
        }
    }

    private fun cleanupOldData() {
        val cutoffTime = System.currentTimeMillis() - MESSAGE_TIMEOUT
        val messagesToRemove = messageTimestamps.entries.filter { it.value < cutoffTime }.map { it.key }
        messagesToRemove.forEach { messageId ->
            messageTimestamps.remove(messageId)
            processedMessages.remove(messageId)
        }
        if (processedMessages.size > MAX_PROCESSED_MESSAGES) {
            val excess = processedMessages.size - MAX_PROCESSED_MESSAGES
            val toRemove = processedMessages.take(excess)
            processedMessages.removeAll(toRemove.toSet())
            toRemove.forEach { messageTimestamps.remove(it) }
        }
        if (processedKeyExchanges.size > MAX_PROCESSED_KEY_EXCHANGES) {
            val excess = processedKeyExchanges.size - MAX_PROCESSED_KEY_EXCHANGES
            processedKeyExchanges.removeAll(processedKeyExchanges.take(excess).toSet())
        }
    }

    fun clearAllData() {
        processedMessages.clear()
        processedKeyExchanges.clear()
        messageTimestamps.clear()
    }

    fun shutdown() {
        managerScope.cancel()
        clearAllData()
    }
}

interface SecurityManagerDelegate {
    fun onKeyExchangeCompleted(peerID: String, peerPublicKeyData: ByteArray)
    fun sendHandshakeResponse(peerID: String, response: ByteArray)
    fun getPeerInfo(peerID: String): PeerInfo?
}
