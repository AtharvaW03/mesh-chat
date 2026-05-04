package com.meshchat.android.ble

import android.content.Context
import android.util.Log
import com.meshchat.android.crypto.EncryptionService
import com.meshchat.android.model.MeshMessage
import com.meshchat.android.model.RequestSyncPacket
import com.meshchat.android.model.RoutedPacket
import com.meshchat.android.model.IdentityAnnouncement
import com.meshchat.android.protocol.MeshPacket
import com.meshchat.android.protocol.MessageType
import com.meshchat.android.protocol.SpecialRecipients
import com.meshchat.android.sync.GossipSyncManager
import com.meshchat.android.util.toHexString
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/**
 * Bluetooth mesh service orchestrator for MeshChat.
 *
 * Coordinates:
 * - PeerManager: Peer lifecycle
 * - FragmentManager: Message fragmentation/reassembly
 * - SecurityManager: Dedup, signatures, encryption
 * - MessageHandler: Message type processing
 * - BluetoothConnectionManager: BLE GATT operations
 * - PacketProcessor: Incoming packet routing
 */
class BluetoothMeshService(private val context: Context) {

    companion object {
        private const val TAG = "BluetoothMeshService"
        private val MAX_TTL: UByte = com.meshchat.android.AppConstants.MESSAGE_TTL_HOPS
    }

    private val encryptionService = EncryptionService(context)
    val myPeerID: String = encryptionService.getIdentityFingerprint().take(16)

    private val peerManager = PeerManager()
    private val fragmentManager = FragmentManager()
    private val securityManager = SecurityManager(encryptionService, myPeerID)
    private val messageHandler = MessageHandler(myPeerID, context.applicationContext)
    internal val connectionManager = BluetoothConnectionManager(context, myPeerID, fragmentManager)
    private val packetProcessor = PacketProcessor(myPeerID)
    private lateinit var gossipSyncManager: GossipSyncManager

    private var isActive = false
    var delegate: BluetoothMeshDelegate? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var terminated = false

    // Queue for messages waiting on Noise handshake to complete
    private data class PendingMessage(val content: String, val recipientPeerID: String, val nickname: String)
    private val pendingMessages = ConcurrentHashMap<String, MutableList<PendingMessage>>()

    init {
        Log.i(TAG, "Initializing BluetoothMeshService for peer=$myPeerID")
        setupDelegates()
        messageHandler.packetProcessor = packetProcessor

        // Initialize GossipSyncManager
        gossipSyncManager = GossipSyncManager(
            myPeerID = myPeerID,
            scope = serviceScope,
            configProvider = object : GossipSyncManager.ConfigProvider {
                override fun seenCapacity(): Int = 500
                override fun gcsMaxBytes(): Int = 400
                override fun gcsTargetFpr(): Double = 0.01
            }
        )

        gossipSyncManager.delegate = object : GossipSyncManager.Delegate {
            override fun sendPacket(packet: MeshPacket) {
                connectionManager.broadcastPacket(RoutedPacket(packet))
            }
            override fun sendPacketToPeer(peerID: String, packet: MeshPacket) {
                connectionManager.sendPacketToPeer(peerID, packet)
            }
            override fun signPacketForBroadcast(packet: MeshPacket): MeshPacket {
                return signPacketBeforeBroadcast(packet)
            }
        }

        peerManager.isPeerDirectlyConnected = { peerID ->
            connectionManager.addressPeerMap.containsValue(peerID)
        }

        // Flush queued messages when Noise handshake completes
        encryptionService.onSessionEstablished = { peerID ->
            val queued = pendingMessages.remove(peerID)
            if (queued != null && queued.isNotEmpty()) {
                Log.i(TAG, "Noise session established with $peerID, sending ${queued.size} queued message(s)")
                serviceScope.launch {
                    queued.forEach { msg ->
                        sendPrivateMessage(msg.content, msg.recipientPeerID, msg.nickname)
                    }
                }
            }
        }
    }

    private fun setupDelegates() {
        connectionManager.setNicknameResolver { pid -> peerManager.getPeerNickname(pid) }

        peerManager.delegate = object : PeerManagerDelegate {
            override fun onPeerListUpdated(peerIDs: List<String>) {
                delegate?.didUpdatePeerList(peerIDs)
            }
            override fun onPeerRemoved(peerID: String) {
                try {
                    encryptionService.removePeer(peerID)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to remove Noise session for $peerID: ${e.message}")
                }
                try { gossipSyncManager.removeAnnouncementForPeer(peerID) } catch (_: Exception) { }
            }
        }

        securityManager.delegate = object : SecurityManagerDelegate {
            override fun onKeyExchangeCompleted(peerID: String, peerPublicKeyData: ByteArray) {
                serviceScope.launch {
                    delay(100)
                    sendAnnouncementToPeer(peerID)
                }
            }

            override fun sendHandshakeResponse(peerID: String, response: ByteArray) {
                val responsePacket = MeshPacket(
                    version = 1u,
                    type = MessageType.NOISE_HANDSHAKE.value,
                    senderID = hexStringToByteArray(myPeerID),
                    recipientID = hexStringToByteArray(peerID),
                    timestamp = System.currentTimeMillis().toULong(),
                    payload = response,
                    ttl = MAX_TTL
                )
                val signedPacket = signPacketBeforeBroadcast(responsePacket)
                connectionManager.broadcastPacket(RoutedPacket(signedPacket))
            }

            override fun getPeerInfo(peerID: String): PeerInfo? {
                return peerManager.getPeerInfo(peerID)
            }
        }

        messageHandler.delegate = object : MessageHandlerDelegate {
            override fun addOrUpdatePeer(peerID: String, nickname: String): Boolean =
                peerManager.addOrUpdatePeer(peerID, nickname)
            override fun removePeer(peerID: String) = peerManager.removePeer(peerID)
            override fun updatePeerNickname(peerID: String, nickname: String) {
                peerManager.addOrUpdatePeer(peerID, nickname)
            }
            override fun getPeerNickname(peerID: String): String? = peerManager.getPeerNickname(peerID)
            override fun getNetworkSize(): Int = peerManager.getActivePeerCount()
            override fun getMyNickname(): String? = delegate?.getNickname()
            override fun getPeerInfo(peerID: String): PeerInfo? = peerManager.getPeerInfo(peerID)
            override fun updatePeerInfo(peerID: String, nickname: String, noisePublicKey: ByteArray, signingPublicKey: ByteArray, isVerified: Boolean): Boolean =
                peerManager.updatePeerInfo(peerID, nickname, noisePublicKey, signingPublicKey, isVerified)

            override fun sendPacket(packet: MeshPacket) {
                val signedPacket = signPacketBeforeBroadcast(packet)
                connectionManager.broadcastPacket(RoutedPacket(signedPacket))
            }
            override fun relayPacket(routed: RoutedPacket) {
                connectionManager.broadcastPacket(routed)
            }
            override fun getBroadcastRecipient(): ByteArray = SpecialRecipients.BROADCAST

            override fun verifySignature(packet: MeshPacket, peerID: String): Boolean =
                securityManager.verifySignature(packet, peerID)
            override fun encryptForPeer(data: ByteArray, recipientPeerID: String): ByteArray? =
                securityManager.encryptForPeer(data, recipientPeerID)
            override fun decryptFromPeer(encryptedData: ByteArray, senderPeerID: String): ByteArray? =
                securityManager.decryptFromPeer(encryptedData, senderPeerID)
            override fun verifyEd25519Signature(signature: ByteArray, data: ByteArray, publicKey: ByteArray): Boolean =
                encryptionService.verifyEd25519Signature(signature, data, publicKey)

            override fun hasNoiseSession(peerID: String): Boolean =
                encryptionService.hasEstablishedSession(peerID)

            override fun initiateNoiseHandshake(peerID: String) {
                try {
                    val handshakeData = encryptionService.initiateHandshake(peerID) ?: return
                    val packet = MeshPacket(
                        version = 1u,
                        type = MessageType.NOISE_HANDSHAKE.value,
                        senderID = hexStringToByteArray(myPeerID),
                        recipientID = hexStringToByteArray(peerID),
                        timestamp = System.currentTimeMillis().toULong(),
                        payload = handshakeData,
                        ttl = MAX_TTL
                    )
                    val signedPacket = signPacketBeforeBroadcast(packet)
                    connectionManager.broadcastPacket(RoutedPacket(signedPacket))
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initiate Noise handshake with $peerID: ${e.message}")
                }
            }

            override fun processNoiseHandshakeMessage(payload: ByteArray, peerID: String): ByteArray? {
                return try {
                    encryptionService.processHandshakeMessage(payload, peerID)
                } catch (e: Exception) {
                    null
                }
            }

            override fun updatePeerIDBinding(newPeerID: String, nickname: String,
                                             publicKey: ByteArray, previousPeerID: String?) {
                peerManager.addOrUpdatePeer(newPeerID, nickname)
                peerManager.storeFingerprintForPeer(newPeerID, publicKey)
                previousPeerID?.let { peerManager.removePeer(it) }
            }

            override fun decryptChannelMessage(encryptedContent: ByteArray, channel: String): String? {
                return delegate?.decryptChannelMessage(encryptedContent, channel)
            }

            override fun onMessageReceived(message: MeshMessage) {
                delegate?.didReceiveMessage(message)
            }

            override fun onChannelLeave(channel: String, fromPeer: String) {
                delegate?.didReceiveChannelLeave(channel, fromPeer)
            }

            override fun onDeliveryAckReceived(messageID: String, peerID: String) {
                delegate?.didReceiveDeliveryAck(messageID, peerID)
            }

            override fun onReadReceiptReceived(messageID: String, peerID: String) {
                delegate?.didReceiveReadReceipt(messageID, peerID)
            }

            override fun onVerifyChallengeReceived(peerID: String, payload: ByteArray, timestampMs: Long) {
                delegate?.didReceiveVerifyChallenge(peerID, payload, timestampMs)
            }

            override fun onVerifyResponseReceived(peerID: String, payload: ByteArray, timestampMs: Long) {
                delegate?.didReceiveVerifyResponse(peerID, payload, timestampMs)
            }
        }

        packetProcessor.delegate = object : PacketProcessorDelegate {
            override fun validatePacketSecurity(packet: MeshPacket, peerID: String): Boolean =
                securityManager.validatePacket(packet, peerID)
            override fun updatePeerLastSeen(peerID: String) = peerManager.updatePeerLastSeen(peerID)
            override fun getPeerNickname(peerID: String): String? = peerManager.getPeerNickname(peerID)
            override fun getNetworkSize(): Int = peerManager.getActivePeerCount()
            override fun getBroadcastRecipient(): ByteArray = SpecialRecipients.BROADCAST

            override fun handleNoiseHandshake(routed: RoutedPacket): Boolean =
                runBlocking { securityManager.handleNoiseHandshake(routed) }

            override fun handleNoiseEncrypted(routed: RoutedPacket) {
                serviceScope.launch { messageHandler.handleNoiseEncrypted(routed) }
            }

            override fun handleAnnounce(routed: RoutedPacket) {
                serviceScope.launch {
                    messageHandler.handleAnnounce(routed)
                    val deviceAddress = routed.relayAddress
                    val pid = routed.peerID
                    if (deviceAddress != null && pid != null) {
                        val isDirect = routed.packet.ttl == com.meshchat.android.AppConstants.MESSAGE_TTL_HOPS
                        if (isDirect) {
                            connectionManager.addressPeerMap[deviceAddress] = pid
                            try { peerManager.refreshPeerList() } catch (_: Exception) { }
                            // Schedule initial sync for this direct peer
                            try { gossipSyncManager.scheduleInitialSyncToPeer(pid, 1_000) } catch (_: Exception) { }
                        }
                    }
                    // Track for gossip sync
                    try { gossipSyncManager.onPublicPacketSeen(routed.packet) } catch (_: Exception) { }
                }
            }

            override fun handleMessage(routed: RoutedPacket) {
                serviceScope.launch { messageHandler.handleMessage(routed) }
                // Track broadcast messages for gossip sync
                try {
                    val pkt = routed.packet
                    val isBroadcast = (pkt.recipientID == null || pkt.recipientID.contentEquals(SpecialRecipients.BROADCAST))
                    if (isBroadcast && pkt.type == MessageType.MESSAGE.value) {
                        gossipSyncManager.onPublicPacketSeen(pkt)
                    }
                } catch (_: Exception) { }
            }

            override fun handleLeave(routed: RoutedPacket) {
                serviceScope.launch { messageHandler.handleLeave(routed) }
            }

            override fun handleFragment(packet: MeshPacket): MeshPacket? {
                // Track broadcast fragments for gossip sync
                try {
                    val isBroadcast = (packet.recipientID == null || packet.recipientID.contentEquals(SpecialRecipients.BROADCAST))
                    if (isBroadcast && packet.type == MessageType.FRAGMENT.value) {
                        gossipSyncManager.onPublicPacketSeen(packet)
                    }
                } catch (_: Exception) { }
                return fragmentManager.handleFragment(packet)
            }

            override fun handleRequestSync(routed: RoutedPacket) {
                val fromPeer = routed.peerID ?: return
                val req = RequestSyncPacket.decode(routed.packet.payload) ?: return
                gossipSyncManager.handleRequestSync(fromPeer, req)
            }

            override fun sendAnnouncementToPeer(peerID: String) {
                this@BluetoothMeshService.sendAnnouncementToPeer(peerID)
            }

            override fun relayPacket(routed: RoutedPacket) {
                connectionManager.broadcastPacket(routed)
            }

            override fun sendToPeer(peerID: String, routed: RoutedPacket): Boolean {
                return connectionManager.sendToPeer(peerID, routed)
            }
        }

        connectionManager.delegate = object : BluetoothConnectionManagerDelegate {
            override fun onPacketReceived(packet: MeshPacket, peerID: String, device: android.bluetooth.BluetoothDevice?) {
                serviceScope.launch {
                    packetProcessor.processPacket(RoutedPacket(packet, peerID, device?.address))
                }
            }
            override fun onDeviceConnected(device: android.bluetooth.BluetoothDevice) {
                serviceScope.launch {
                    delay(300)
                    sendBroadcastAnnounce()
                }
            }
            override fun onDeviceDisconnected(device: android.bluetooth.BluetoothDevice) {
                val peerID = connectionManager.addressPeerMap[device.address]
                if (peerID != null) {
                    connectionManager.addressPeerMap.remove(device.address)
                    // Direct connection status is resolved dynamically via isPeerDirectlyConnected callback
                }
            }
            override fun onRSSIUpdated(deviceAddress: String, rssi: Int) {
                val peerID = connectionManager.addressPeerMap[deviceAddress]
                if (peerID != null) {
                    peerManager.updatePeerRSSI(peerID, rssi)
                }
            }
        }
    }

    // MARK: - Service Lifecycle

    fun startServices(): Boolean {
        if (terminated) {
            Log.e(TAG, "Cannot start terminated service instance")
            return false
        }
        if (isActive) return true

        isActive = true
        val started = connectionManager.startServices()
        if (started) {
            sendPeriodicBroadcastAnnounce()
            gossipSyncManager.start()
            // PeerManager starts its own periodic cleanup in init
        } else {
            isActive = false
        }
        return started
    }

    fun stopServices() {
        isActive = false
        terminated = true
        gossipSyncManager.stop()
        connectionManager.stopServices()
        peerManager.shutdown()
        securityManager.shutdown()
        serviceScope.cancel()
    }

    fun isReusable(): Boolean = !terminated && connectionManager.isReusable()

    // MARK: - Sending Messages

    fun sendBroadcastMessage(content: String, nickname: String, channel: String? = null) {
        val message = MeshMessage(
            sender = nickname,
            content = content,
            timestamp = Date(),
            channel = channel
        )
        val payload = message.toBinaryPayload() ?: return

        val packet = MeshPacket(
            type = MessageType.MESSAGE.value,
            ttl = MAX_TTL,
            senderID = myPeerID,
            payload = payload
        )
        val signedPacket = signPacketBeforeBroadcast(packet)
        connectionManager.broadcastPacket(RoutedPacket(signedPacket))
        try { gossipSyncManager.onPublicPacketSeen(signedPacket) } catch (_: Exception) { }
    }

    fun sendPrivateMessage(content: String, recipientPeerID: String, nickname: String): String? {
        if (!encryptionService.hasEstablishedSession(recipientPeerID)) {
            Log.w(TAG, "No Noise session with $recipientPeerID, queuing message and initiating handshake")
            pendingMessages.getOrPut(recipientPeerID) { mutableListOf() }
                .add(PendingMessage(content, recipientPeerID, nickname))
            messageHandler.delegate?.initiateNoiseHandshake(recipientPeerID)
            return "pending-${java.util.UUID.randomUUID().toString().uppercase()}"
        }

        val messageID = java.util.UUID.randomUUID().toString().uppercase()
        val privateMessage = com.meshchat.android.model.PrivateMessagePacket(messageID, content)
        val pmData = privateMessage.encode() ?: return null

        val noisePayload = com.meshchat.android.model.NoisePayload(
            com.meshchat.android.model.NoisePayloadType.PRIVATE_MESSAGE, pmData
        )
        val plaintext = noisePayload.encode()

        val encrypted = securityManager.encryptForPeer(plaintext, recipientPeerID) ?: return null

        val packet = MeshPacket(
            version = 1u,
            type = MessageType.NOISE_ENCRYPTED.value,
            senderID = hexStringToByteArray(myPeerID),
            recipientID = hexStringToByteArray(recipientPeerID),
            timestamp = System.currentTimeMillis().toULong(),
            payload = encrypted,
            ttl = MAX_TTL
        )
        val signedPacket = signPacketBeforeBroadcast(packet)
        connectionManager.broadcastPacket(RoutedPacket(signedPacket))
        return messageID
    }

    fun sendReadReceipt(messageID: String, toPeerID: String) {
        if (!encryptionService.hasEstablishedSession(toPeerID)) return

        val payload = com.meshchat.android.model.NoisePayload(
            com.meshchat.android.model.NoisePayloadType.READ_RECEIPT,
            messageID.toByteArray(Charsets.UTF_8)
        )
        val encrypted = securityManager.encryptForPeer(payload.encode(), toPeerID) ?: return

        val packet = MeshPacket(
            version = 1u,
            type = MessageType.NOISE_ENCRYPTED.value,
            senderID = hexStringToByteArray(myPeerID),
            recipientID = hexStringToByteArray(toPeerID),
            timestamp = System.currentTimeMillis().toULong(),
            payload = encrypted,
            ttl = MAX_TTL
        )
        val signedPacket = signPacketBeforeBroadcast(packet)
        connectionManager.broadcastPacket(RoutedPacket(signedPacket))
    }

    // MARK: - Announcements

    fun sendBroadcastAnnounce() {
        val nickname = delegate?.getNickname() ?: return
        val noisePublicKey = encryptionService.getStaticPublicKey() ?: return
        val signingPublicKey = encryptionService.getSigningPublicKey() ?: return

        val announcement = IdentityAnnouncement(
            nickname = nickname,
            noisePublicKey = noisePublicKey,
            signingPublicKey = signingPublicKey
        )
        val payload = announcement.encode() ?: return

        val packet = MeshPacket(
            type = MessageType.ANNOUNCE.value,
            ttl = MAX_TTL,
            senderID = myPeerID,
            payload = payload
        )
        val signedPacket = signPacketBeforeBroadcast(packet)
        connectionManager.broadcastPacket(RoutedPacket(signedPacket))
        try { gossipSyncManager.onPublicPacketSeen(signedPacket) } catch (_: Exception) { }
    }

    private fun sendAnnouncementToPeer(peerID: String) {
        val nickname = delegate?.getNickname() ?: return
        val noisePublicKey = encryptionService.getStaticPublicKey() ?: return
        val signingPublicKey = encryptionService.getSigningPublicKey() ?: return

        val announcement = IdentityAnnouncement(
            nickname = nickname,
            noisePublicKey = noisePublicKey,
            signingPublicKey = signingPublicKey
        )
        val payload = announcement.encode() ?: return

        val packet = MeshPacket(
            type = MessageType.ANNOUNCE.value,
            ttl = MAX_TTL,
            senderID = myPeerID,
            payload = payload
        )
        val signedPacket = signPacketBeforeBroadcast(packet)
        connectionManager.sendPacketToPeer(peerID, signedPacket)
    }

    private fun sendPeriodicBroadcastAnnounce() {
        serviceScope.launch {
            while (isActive) {
                try {
                    delay(30000)
                    sendBroadcastAnnounce()
                } catch (_: Exception) { }
            }
        }
    }

    // MARK: - Packet Signing

    private fun signPacketBeforeBroadcast(packet: MeshPacket): MeshPacket {
        val packetDataForSigning = packet.toBinaryDataForSigning() ?: return packet
        val signature = encryptionService.signData(packetDataForSigning) ?: return packet
        return packet.copy(signature = signature)
    }

    // MARK: - Public Accessors

    fun getPeerManager(): PeerManager = peerManager
    fun getEncryptionService(): EncryptionService = encryptionService
    fun getConnectedDeviceCount(): Int = connectionManager.getConnectedDeviceCount()

    fun getDebugStatus(): String {
        return buildString {
            appendLine("=== MeshChat Mesh Service ===")
            appendLine("My Peer ID: $myPeerID")
            appendLine("Active: $isActive")
            appendLine("Active Peers: ${peerManager.getActivePeerCount()}")
            appendLine()
            appendLine(connectionManager.getDebugInfo())
            appendLine()
            appendLine(securityManager.getDebugInfo())
        }
    }

    // MARK: - Utility

    private fun hexStringToByteArray(hexString: String): ByteArray {
        val result = ByteArray(8) { 0 }
        var tempID = hexString
        var index = 0
        while (tempID.length >= 2 && index < 8) {
            val hexByte = tempID.substring(0, 2)
            val byte = hexByte.toIntOrNull(16)?.toByte()
            if (byte != null) result[index] = byte
            tempID = tempID.substring(2)
            index++
        }
        return result
    }
}

/**
 * Delegate interface for BluetoothMeshService callbacks
 */
interface BluetoothMeshDelegate {
    fun getNickname(): String?
    fun didReceiveMessage(message: MeshMessage)
    fun didUpdatePeerList(peerIDs: List<String>)
    fun didReceiveChannelLeave(channel: String, fromPeer: String)
    fun didReceiveDeliveryAck(messageID: String, peerID: String)
    fun didReceiveReadReceipt(messageID: String, peerID: String)
    fun didReceiveVerifyChallenge(peerID: String, payload: ByteArray, timestampMs: Long)
    fun didReceiveVerifyResponse(peerID: String, payload: ByteArray, timestampMs: Long)
    fun decryptChannelMessage(encryptedContent: ByteArray, channel: String): String?
    fun isFavorite(peerID: String): Boolean
}
