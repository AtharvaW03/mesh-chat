package com.meshchat.android.state

import com.meshchat.android.model.MeshMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted.Companion.WhileSubscribed
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Command suggestion data class
 */
data class CommandSuggestion(
    val command: String,
    val aliases: List<String> = emptyList(),
    val syntax: String? = null,
    val description: String
)

/**
 * Contains all the observable state for the chat system.
 */
class ChatState(scope: CoroutineScope) {

    // Core messages and peer state
    private val _messages = MutableStateFlow<List<MeshMessage>>(emptyList())
    val messages: StateFlow<List<MeshMessage>> = _messages.asStateFlow()

    private val _connectedPeers = MutableStateFlow<List<String>>(emptyList())
    val connectedPeers: StateFlow<List<String>> = _connectedPeers.asStateFlow()

    private val _nickname = MutableStateFlow("")
    val nickname: StateFlow<String> = _nickname.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    // Private chats (DMs)
    private val _privateChats = MutableStateFlow<Map<String, List<MeshMessage>>>(emptyMap())
    val privateChats: StateFlow<Map<String, List<MeshMessage>>> = _privateChats.asStateFlow()

    private val _selectedPrivateChatPeer = MutableStateFlow<String?>(null)
    val selectedPrivateChatPeer: StateFlow<String?> = _selectedPrivateChatPeer.asStateFlow()

    private val _unreadPrivateMessages = MutableStateFlow<Set<String>>(emptySet())
    val unreadPrivateMessages: StateFlow<Set<String>> = _unreadPrivateMessages.asStateFlow()

    // Channels
    private val _joinedChannels = MutableStateFlow<Set<String>>(emptySet())
    val joinedChannels: StateFlow<Set<String>> = _joinedChannels.asStateFlow()

    private val _currentChannel = MutableStateFlow<String?>(null)
    val currentChannel: StateFlow<String?> = _currentChannel.asStateFlow()

    private val _channelMessages = MutableStateFlow<Map<String, List<MeshMessage>>>(emptyMap())
    val channelMessages: StateFlow<Map<String, List<MeshMessage>>> = _channelMessages.asStateFlow()

    private val _unreadChannelMessages = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadChannelMessages: StateFlow<Map<String, Int>> = _unreadChannelMessages.asStateFlow()

    // Command autocomplete
    private val _showCommandSuggestions = MutableStateFlow(false)
    val showCommandSuggestions: StateFlow<Boolean> = _showCommandSuggestions.asStateFlow()

    private val _commandSuggestions = MutableStateFlow<List<CommandSuggestion>>(emptyList())
    val commandSuggestions: StateFlow<List<CommandSuggestion>> = _commandSuggestions.asStateFlow()

    // Mention autocomplete
    private val _showMentionSuggestions = MutableStateFlow(false)
    val showMentionSuggestions: StateFlow<Boolean> = _showMentionSuggestions.asStateFlow()

    private val _mentionSuggestions = MutableStateFlow<List<String>>(emptyList())
    val mentionSuggestions: StateFlow<List<String>> = _mentionSuggestions.asStateFlow()

    // Noise session states for peers (for reactive UI updates)
    private val _peerSessionStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val peerSessionStates: StateFlow<Map<String, String>> = _peerSessionStates.asStateFlow()

    // Peer fingerprint state (for reactive UI updates)
    private val _peerFingerprints = MutableStateFlow<Map<String, String>>(emptyMap())
    val peerFingerprints: StateFlow<Map<String, String>> = _peerFingerprints.asStateFlow()

    private val _peerNicknames = MutableStateFlow<Map<String, String>>(emptyMap())
    val peerNicknames: StateFlow<Map<String, String>> = _peerNicknames.asStateFlow()

    private val _peerRSSI = MutableStateFlow<Map<String, Int>>(emptyMap())
    val peerRSSI: StateFlow<Map<String, Int>> = _peerRSSI.asStateFlow()

    // Direct connection status per peer
    private val _peerDirect = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val peerDirect: StateFlow<Map<String, Boolean>> = _peerDirect.asStateFlow()

    // Favorites and blocking
    private val _favoritePeers = MutableStateFlow<Set<String>>(emptySet())
    val favoritePeers: StateFlow<Set<String>> = _favoritePeers.asStateFlow()

    private val _blockedUsers = MutableStateFlow<Set<String>>(emptySet())
    val blockedUsers: StateFlow<Set<String>> = _blockedUsers.asStateFlow()

    // Navigation state
    private val _showAppInfo = MutableStateFlow(false)
    val showAppInfo: StateFlow<Boolean> = _showAppInfo.asStateFlow()

    private val _showMeshPeerList = MutableStateFlow(false)
    val showMeshPeerList: StateFlow<Boolean> = _showMeshPeerList.asStateFlow()

    private val _privateChatSheetPeer = MutableStateFlow<String?>(null)
    val privateChatSheetPeer: StateFlow<String?> = _privateChatSheetPeer.asStateFlow()

    private val _showVerificationSheet = MutableStateFlow(false)
    val showVerificationSheet: StateFlow<Boolean> = _showVerificationSheet.asStateFlow()

    private val _showSecurityVerificationSheet = MutableStateFlow(false)
    val showSecurityVerificationSheet: StateFlow<Boolean> = _showSecurityVerificationSheet.asStateFlow()

    // Derived state
    val hasUnreadChannels: StateFlow<Boolean> = _unreadChannelMessages
        .map { unreadMap -> unreadMap.values.any { it > 0 } }
        .stateIn(scope, WhileSubscribed(5_000), false)

    val hasUnreadPrivateMessages: StateFlow<Boolean> = _unreadPrivateMessages
        .map { unreadSet -> unreadSet.isNotEmpty() }
        .stateIn(scope, WhileSubscribed(5_000), false)

    // Getters
    fun getMessagesValue() = _messages.value
    fun getConnectedPeersValue() = _connectedPeers.value
    fun getNicknameValue() = _nickname.value
    fun getPrivateChatsValue() = _privateChats.value
    fun getSelectedPrivateChatPeerValue() = _selectedPrivateChatPeer.value
    fun getUnreadPrivateMessagesValue() = _unreadPrivateMessages.value
    fun getJoinedChannelsValue() = _joinedChannels.value
    fun getCurrentChannelValue() = _currentChannel.value
    fun getChannelMessagesValue() = _channelMessages.value
    fun getUnreadChannelMessagesValue() = _unreadChannelMessages.value
    fun getShowCommandSuggestionsValue() = _showCommandSuggestions.value
    fun getCommandSuggestionsValue() = _commandSuggestions.value
    fun getShowMentionSuggestionsValue() = _showMentionSuggestions.value
    fun getMentionSuggestionsValue() = _mentionSuggestions.value
    fun getPeerSessionStatesValue() = _peerSessionStates.value
    fun getPeerFingerprintsValue() = _peerFingerprints.value
    fun getFavoritePeersValue() = _favoritePeers.value
    fun getBlockedUsersValue() = _blockedUsers.value
    fun getShowAppInfoValue() = _showAppInfo.value
    fun getShowMeshPeerListValue() = _showMeshPeerList.value
    fun getPrivateChatSheetPeerValue() = _privateChatSheetPeer.value

    // Setters
    fun setMessages(messages: List<MeshMessage>) { _messages.value = messages }
    fun setConnectedPeers(peers: List<String>) { _connectedPeers.value = peers }
    fun setNickname(nickname: String) { _nickname.value = nickname }
    fun setIsConnected(connected: Boolean) { _isConnected.value = connected }
    fun setPrivateChats(chats: Map<String, List<MeshMessage>>) { _privateChats.value = chats }
    fun setSelectedPrivateChatPeer(peerID: String?) { _selectedPrivateChatPeer.value = peerID }
    fun setUnreadPrivateMessages(unread: Set<String>) { _unreadPrivateMessages.value = unread }
    fun setJoinedChannels(channels: Set<String>) { _joinedChannels.value = channels }
    fun setCurrentChannel(channel: String?) { _currentChannel.value = channel }
    fun setChannelMessages(messages: Map<String, List<MeshMessage>>) { _channelMessages.value = messages }
    fun setUnreadChannelMessages(unread: Map<String, Int>) { _unreadChannelMessages.value = unread }
    fun setShowCommandSuggestions(show: Boolean) { _showCommandSuggestions.value = show }
    fun setCommandSuggestions(suggestions: List<CommandSuggestion>) { _commandSuggestions.value = suggestions }
    fun setShowMentionSuggestions(show: Boolean) { _showMentionSuggestions.value = show }
    fun setMentionSuggestions(suggestions: List<String>) { _mentionSuggestions.value = suggestions }
    fun setPeerSessionStates(states: Map<String, String>) { _peerSessionStates.value = states }
    fun setPeerFingerprints(fingerprints: Map<String, String>) { _peerFingerprints.value = fingerprints }
    fun setPeerNicknames(nicknames: Map<String, String>) { _peerNicknames.value = nicknames }
    fun setPeerRSSI(rssi: Map<String, Int>) { _peerRSSI.value = rssi }
    fun setPeerDirect(direct: Map<String, Boolean>) { _peerDirect.value = direct }
    fun setFavoritePeers(peers: Set<String>) { _favoritePeers.value = peers }
    fun setBlockedUsers(users: Set<String>) { _blockedUsers.value = users }
    fun setShowAppInfo(show: Boolean) { _showAppInfo.value = show }
    fun setShowVerificationSheet(show: Boolean) { _showVerificationSheet.value = show }
    fun setShowSecurityVerificationSheet(show: Boolean) { _showSecurityVerificationSheet.value = show }
    fun setShowMeshPeerList(show: Boolean) { _showMeshPeerList.value = show }
    fun setPrivateChatSheetPeer(peerID: String?) { _privateChatSheetPeer.value = peerID }
}
