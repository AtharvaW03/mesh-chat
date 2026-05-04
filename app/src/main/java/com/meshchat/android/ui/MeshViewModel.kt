package com.meshchat.android.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meshchat.android.ble.BluetoothMeshDelegate
import com.meshchat.android.ble.BluetoothMeshService
import com.meshchat.android.crypto.PeerFingerprintManager
import com.meshchat.android.model.MeshMessage
import com.meshchat.android.service.MeshServiceHolder
import com.meshchat.android.state.ChatState
import com.meshchat.android.state.DataManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Main ViewModel bridging BluetoothMeshService ↔ ChatState ↔ Compose UI.
 * Keeps it simple: one ViewModel for the whole app.
 */
class MeshViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "MeshViewModel"
    }

    val chatState = ChatState(viewModelScope)
    val dataManager = DataManager(application)
    private val fingerprintManager = PeerFingerprintManager.getInstance()

    private val _meshService = MutableStateFlow<BluetoothMeshService?>(null)
    val meshService: StateFlow<BluetoothMeshService?> = _meshService.asStateFlow()

    // Debug/diagnostics log
    private val _debugLog = MutableStateFlow<List<String>>(emptyList())
    val debugLog: StateFlow<List<String>> = _debugLog.asStateFlow()

    init {
        val nickname = dataManager.loadNickname()
        chatState.setNickname(nickname)

        val joinedChannels = dataManager.loadChannelData()
        chatState.setJoinedChannels(joinedChannels)

        // Load favorites and blocked users (stored as fingerprints)
        dataManager.loadFavorites()
        dataManager.loadBlockedUsers()
        // UI state will be resolved from fingerprints → peerIDs when peers connect
    }

    fun initMeshService() {
        if (_meshService.value != null) return
        try {
            val service = MeshServiceHolder.getOrCreate(getApplication())
            setupDelegate(service)
            service.startServices()
            _meshService.value = service
            chatState.setIsConnected(true)
            addDebugLog("Mesh service started. Peer ID: ${service.myPeerID}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to init mesh service: ${e.message}")
            addDebugLog("ERROR: Failed to start mesh: ${e.message}")
        }
    }

    private fun setupDelegate(service: BluetoothMeshService) {
        service.delegate = object : BluetoothMeshDelegate {
            override fun getNickname(): String = chatState.getNicknameValue()

            override fun isFavorite(peerID: String): Boolean {
                val fingerprint = fingerprintManager.getFingerprintForPeer(peerID) ?: return false
                return dataManager.isFavorite(fingerprint)
            }

            override fun didReceiveMessage(message: MeshMessage) {
                viewModelScope.launch {
                    // Filter blocked users by fingerprint
                    val senderPeer = message.senderPeerID
                    if (senderPeer != null) {
                        val senderFingerprint = fingerprintManager.getFingerprintForPeer(senderPeer)
                        if (senderFingerprint != null && dataManager.isUserBlocked(senderFingerprint)) {
                            addDebugLog("Blocked message from ${message.sender}")
                            return@launch
                        }
                    }
                    addDebugLog("MSG from ${message.sender}: ${message.content.take(40)}")
                    if (message.isPrivate && message.senderPeerID != null) {
                        // DM
                        val peerID = message.senderPeerID!!
                        val chats = chatState.getPrivateChatsValue().toMutableMap()
                        val existing = chats[peerID]?.toMutableList() ?: mutableListOf()
                        existing.add(message)
                        chats[peerID] = existing
                        chatState.setPrivateChats(chats)

                        if (chatState.getSelectedPrivateChatPeerValue() == peerID) {
                            // DM screen is open — send read receipt immediately
                            _meshService.value?.sendReadReceipt(message.id, peerID)
                        } else {
                            // Mark unread if not currently viewing
                            val unread = chatState.getUnreadPrivateMessagesValue().toMutableSet()
                            unread.add(peerID)
                            chatState.setUnreadPrivateMessages(unread)
                        }
                    } else {
                        val channel = message.channel
                        if (channel != null) {
                            val msgs = chatState.getChannelMessagesValue().toMutableMap()
                            val existing = msgs[channel]?.toMutableList() ?: mutableListOf()
                            existing.add(message)
                            msgs[channel] = existing
                            chatState.setChannelMessages(msgs)

                            // Track sender as channel member
                            message.senderPeerID?.let { dataManager.addChannelMember(channel, it) }

                            if (chatState.getCurrentChannelValue() != channel) {
                                val unread = chatState.getUnreadChannelMessagesValue().toMutableMap()
                                unread[channel] = (unread[channel] ?: 0) + 1
                                chatState.setUnreadChannelMessages(unread)
                            }
                        } else {
                            // General/broadcast message goes to "general"
                            val msgs = chatState.getChannelMessagesValue().toMutableMap()
                            val existing = msgs["general"]?.toMutableList() ?: mutableListOf()
                            existing.add(message)
                            msgs["general"] = existing
                            chatState.setChannelMessages(msgs)

                            // Track sender as general channel member
                            message.senderPeerID?.let { dataManager.addChannelMember("general", it) }
                        }
                    }
                }
            }

            override fun didUpdatePeerList(peerIDs: List<String>) {
                viewModelScope.launch {
                    chatState.setConnectedPeers(peerIDs)
                    addDebugLog("Peers updated: ${peerIDs.size} active")

                    // Update peer metadata from PeerManager
                    val pm = service.getPeerManager()
                    val nicknames = mutableMapOf<String, String>()
                    val rssiMap = mutableMapOf<String, Int>()
                    val directMap = mutableMapOf<String, Boolean>()
                    peerIDs.forEach { pid ->
                        val info = pm.getPeerInfo(pid)
                        if (info != null) {
                            nicknames[pid] = info.nickname
                            directMap[pid] = info.isDirectConnection
                        }
                    }
                    chatState.setPeerNicknames(nicknames)
                    chatState.setPeerDirect(directMap)

                    // Refresh fingerprint-resolved UI state for favorites/blocked
                    refreshFingerprintUIState()
                }
            }

            override fun didReceiveChannelLeave(channel: String, fromPeer: String) {
                addDebugLog("$fromPeer left channel $channel")
            }

            override fun didReceiveDeliveryAck(messageID: String, peerID: String) {
                addDebugLog("Delivery ACK: $messageID from $peerID")
                viewModelScope.launch {
                    updateMessageDeliveryStatus(
                        peerID, messageID,
                        com.meshchat.android.model.DeliveryStatus.Delivered(peerID, Date())
                    )
                }
            }

            override fun didReceiveReadReceipt(messageID: String, peerID: String) {
                addDebugLog("Read receipt: $messageID from $peerID")
                viewModelScope.launch {
                    updateMessageDeliveryStatus(
                        peerID, messageID,
                        com.meshchat.android.model.DeliveryStatus.Read(peerID, Date())
                    )
                }
            }

            override fun didReceiveVerifyChallenge(peerID: String, payload: ByteArray, timestampMs: Long) {
                addDebugLog("Verify challenge from $peerID")
            }

            override fun didReceiveVerifyResponse(peerID: String, payload: ByteArray, timestampMs: Long) {
                addDebugLog("Verify response from $peerID")
            }

            override fun decryptChannelMessage(encryptedContent: ByteArray, channel: String): String? {
                return null // Channel encryption not implemented
            }
        }
    }

    // MARK: - User Actions

    fun setNickname(nickname: String) {
        chatState.setNickname(nickname)
        dataManager.saveNickname(nickname)
        _meshService.value?.sendBroadcastAnnounce()
    }

    fun sendChannelMessage(content: String, channel: String?) {
        val service = _meshService.value ?: return
        val nickname = chatState.getNicknameValue()
        service.sendBroadcastMessage(content, nickname, channel)

        // Add to local state immediately
        val message = MeshMessage(
            sender = nickname,
            content = content,
            timestamp = Date(),
            channel = channel,
            senderPeerID = service.myPeerID
        )
        val ch = channel ?: "general"
        val msgs = chatState.getChannelMessagesValue().toMutableMap()
        val existing = msgs[ch]?.toMutableList() ?: mutableListOf()
        existing.add(message)
        msgs[ch] = existing
        chatState.setChannelMessages(msgs)
    }

    fun sendPrivateMessage(content: String, recipientPeerID: String) {
        val service = _meshService.value ?: return
        val nickname = chatState.getNicknameValue()
        val wireMessageID = service.sendPrivateMessage(content, recipientPeerID, nickname)

        val status: com.meshchat.android.model.DeliveryStatus = when {
            wireMessageID == null -> com.meshchat.android.model.DeliveryStatus.Failed("Message too long")
            wireMessageID.startsWith("pending-") -> com.meshchat.android.model.DeliveryStatus.Sending
            else -> com.meshchat.android.model.DeliveryStatus.Sent
        }

        val message = MeshMessage(
            id = wireMessageID ?: java.util.UUID.randomUUID().toString().uppercase(),
            sender = nickname,
            content = content,
            timestamp = Date(),
            isPrivate = true,
            senderPeerID = service.myPeerID,
            deliveryStatus = status
        )
        val chats = chatState.getPrivateChatsValue().toMutableMap()
        val existing = chats[recipientPeerID]?.toMutableList() ?: mutableListOf()
        existing.add(message)
        chats[recipientPeerID] = existing
        chatState.setPrivateChats(chats)
    }

    fun joinChannel(channel: String) {
        val service = _meshService.value
        val myPeerID = service?.myPeerID ?: ""

        val channels = chatState.getJoinedChannelsValue().toMutableSet()
        channels.add(channel)
        chatState.setJoinedChannels(channels)

        // Set as creator if new channel
        if (!dataManager.channelCreators.containsKey(channel)) {
            dataManager.addChannelCreator(channel, myPeerID)
        }

        // Track ourselves as member
        dataManager.addChannelMember(channel, myPeerID)

        dataManager.saveChannelData(channels)
    }

    fun leaveChannel(channel: String) {
        val channels = chatState.getJoinedChannelsValue().toMutableSet()
        channels.remove(channel)
        chatState.setJoinedChannels(channels)
        dataManager.saveChannelData(channels)
        dataManager.removeChannelMembers(channel)
        dataManager.removeChannelCreator(channel)
    }

    fun getChannelMembers(channel: String): Set<String> {
        return dataManager.channelMembers[channel] ?: emptySet()
    }

    fun selectChannel(channel: String?) {
        chatState.setCurrentChannel(channel)
        if (channel != null) {
            val unread = chatState.getUnreadChannelMessagesValue().toMutableMap()
            unread.remove(channel)
            chatState.setUnreadChannelMessages(unread)
        }
    }

    fun selectDMPeer(peerID: String?) {
        chatState.setSelectedPrivateChatPeer(peerID)
        if (peerID != null) {
            val unread = chatState.getUnreadPrivateMessagesValue().toMutableSet()
            unread.remove(peerID)
            chatState.setUnreadPrivateMessages(unread)

            // Send read receipts for unread messages from this peer
            sendReadReceiptsForPeer(peerID)
        }
    }

    // MARK: - Favorites (stored by fingerprint, resolved to peerIDs for UI)

    fun addFavorite(peerID: String) {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID)
        if (fingerprint == null) {
            Log.w(TAG, "addFavorite: no fingerprint for peerID=$peerID; ignoring")
            return
        }
        dataManager.addFavorite(fingerprint)
        refreshFingerprintUIState()
    }

    fun removeFavorite(peerID: String) {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID)
        if (fingerprint == null) {
            Log.w(TAG, "removeFavorite: no fingerprint for peerID=$peerID; ignoring")
            return
        }
        dataManager.removeFavorite(fingerprint)
        refreshFingerprintUIState()
    }

    fun isFavorite(peerID: String): Boolean {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID) ?: return false
        return dataManager.isFavorite(fingerprint)
    }

    // MARK: - Blocking (stored by fingerprint, resolved to peerIDs for UI)

    fun blockUser(peerID: String) {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID)
        if (fingerprint == null) {
            Log.w(TAG, "blockUser: no fingerprint for peerID=$peerID; ignoring")
            return
        }
        dataManager.addBlockedUser(fingerprint)
        refreshFingerprintUIState()

        // End private chat if currently in one with this peer
        if (chatState.getSelectedPrivateChatPeerValue() == peerID) {
            chatState.setSelectedPrivateChatPeer(null)
        }
    }

    fun unblockUser(peerID: String) {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID)
        if (fingerprint == null) {
            Log.w(TAG, "unblockUser: no fingerprint for peerID=$peerID; ignoring")
            return
        }
        dataManager.removeBlockedUser(fingerprint)
        refreshFingerprintUIState()
    }

    fun isUserBlocked(peerID: String): Boolean {
        val fingerprint = fingerprintManager.getFingerprintForPeer(peerID) ?: return false
        return dataManager.isUserBlocked(fingerprint)
    }

    /**
     * Unblock by fingerprint directly (for the blocked users list where
     * the peer may be offline and we only have the fingerprint).
     */
    fun unblockByFingerprint(fingerprint: String) {
        dataManager.removeBlockedUser(fingerprint)
        refreshFingerprintUIState()
    }

    /**
     * Returns all blocked fingerprints with display info.
     * Each entry: Triple(fingerprint, peerID-or-null, nickname-or-null)
     */
    fun getBlockedUsersList(): List<Triple<String, String?, String?>> {
        val nicknames = chatState.peerNicknames.value
        return dataManager.blockedUsers.map { fingerprint ->
            val peerID = fingerprintManager.getPeerIDForFingerprint(fingerprint)
            val nickname = peerID?.let { nicknames[it] }
            Triple(fingerprint, peerID, nickname)
        }
    }

    /**
     * Rebuild the UI-facing favorite/blocked peerID sets from stored fingerprints.
     * Called whenever peers connect/disconnect or favorites/blocked change.
     */
    private fun refreshFingerprintUIState() {
        val allMappings = fingerprintManager.getAllPeerFingerprints() // peerID -> fingerprint

        val favoritePeerIDs = mutableSetOf<String>()
        val blockedPeerIDs = mutableSetOf<String>()
        for ((pid, fp) in allMappings) {
            if (dataManager.isFavorite(fp)) favoritePeerIDs.add(pid)
            if (dataManager.isUserBlocked(fp)) blockedPeerIDs.add(pid)
        }
        chatState.setFavoritePeers(favoritePeerIDs)
        chatState.setBlockedUsers(blockedPeerIDs)
    }

    private fun sendReadReceiptsForPeer(peerID: String) {
        val service = _meshService.value ?: return
        val myID = service.myPeerID
        val messages = chatState.getPrivateChatsValue()[peerID] ?: return
        messages.filter { it.senderPeerID != myID && it.senderPeerID == peerID }
            .forEach { msg ->
                service.sendReadReceipt(msg.id, peerID)
            }
    }

    // Status priority: never downgrade (e.g. Read -> Delivered)
    private fun statusPriority(status: com.meshchat.android.model.DeliveryStatus?): Int = when (status) {
        null -> 0
        is com.meshchat.android.model.DeliveryStatus.Failed -> 0
        is com.meshchat.android.model.DeliveryStatus.Sending -> 1
        is com.meshchat.android.model.DeliveryStatus.Sent -> 2
        is com.meshchat.android.model.DeliveryStatus.Delivered -> 4
        is com.meshchat.android.model.DeliveryStatus.Read -> 5
    }

    private fun updateMessageDeliveryStatus(
        peerID: String,
        messageID: String,
        status: com.meshchat.android.model.DeliveryStatus
    ) {
        val chats = chatState.getPrivateChatsValue().toMutableMap()
        var updated = false

        chats.forEach { (pid, msgs) ->
            val mutableMsgs = msgs.toMutableList()
            val idx = mutableMsgs.indexOfFirst { it.id == messageID }
            if (idx >= 0) {
                val current = mutableMsgs[idx].deliveryStatus
                if (statusPriority(status) >= statusPriority(current)) {
                    mutableMsgs[idx] = mutableMsgs[idx].copy(deliveryStatus = status)
                    chats[pid] = mutableMsgs
                    updated = true
                }
            }
        }

        if (updated) {
            chatState.setPrivateChats(chats)
        }
    }

    private fun addDebugLog(message: String) {
        val timestamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(Date())
        val entry = "[$timestamp] $message"
        val current = _debugLog.value.toMutableList()
        current.add(0, entry) // newest first
        if (current.size > 200) current.removeAt(current.size - 1)
        _debugLog.value = current
    }

    fun getDebugStatus(): String {
        return _meshService.value?.getDebugStatus() ?: "Mesh service not initialized"
    }
}
