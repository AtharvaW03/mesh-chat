package com.meshchat.android.ui.channels

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.android.model.MeshMessage
import com.meshchat.android.ui.MeshViewModel
import com.meshchat.android.ui.components.ChatBubble
import com.meshchat.android.ui.theme.Online

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelChatScreen(
    viewModel: MeshViewModel,
    channel: String,
    onBack: () -> Unit
) {
    val channelMessages by viewModel.chatState.channelMessages.collectAsState()
    val blockedUsers by viewModel.chatState.blockedUsers.collectAsState()
    val connectedPeers by viewModel.chatState.connectedPeers.collectAsState()
    val peerNicknames by viewModel.chatState.peerNicknames.collectAsState()
    val messages = (channelMessages[channel] ?: emptyList())
        .filter { it.senderPeerID == null || !blockedUsers.contains(it.senderPeerID) }
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val myPeerID = viewModel.meshService.collectAsState().value?.myPeerID
    var showBlockDialog by remember { mutableStateOf<String?>(null) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showMembersSheet by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    // Auto-scroll to bottom on new messages
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("#$channel") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // Members button
                    IconButton(onClick = { showMembersSheet = true }) {
                        Icon(Icons.Default.People, contentDescription = "Members")
                    }
                    // Overflow menu
                    if (channel != "general") {
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Leave channel", color = Color(0xFFFF3B30)) },
                                    leadingIcon = { Icon(Icons.Default.ExitToApp, contentDescription = null, tint = Color(0xFFFF3B30)) },
                                    onClick = {
                                        showMenu = false
                                        showLeaveDialog = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message #$channel") },
                        singleLine = true
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            if (inputText.isNotBlank()) {
                                viewModel.sendChannelMessage(inputText.trim(), channel.takeIf { it != "general" })
                                inputText = ""
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        }
    ) { padding ->
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "No messages yet in #$channel",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(messages) { msg ->
                    ChatBubble(
                        message = msg,
                        isMe = msg.senderPeerID == myPeerID,
                        onBlockUser = { peerID -> showBlockDialog = peerID }
                    )
                }
            }
        }
    }

    // Block confirmation dialog
    showBlockDialog?.let { peerID ->
        val nickname = peerNicknames[peerID] ?: peerID.take(8)
        AlertDialog(
            onDismissRequest = { showBlockDialog = null },
            title = { Text("Block $nickname?") },
            text = { Text("Messages from this user will be hidden in all channels and DMs. You can unblock them from the Nearby screen.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.blockUser(peerID)
                    showBlockDialog = null
                }) { Text("Block", color = Color(0xFFFF3B30)) }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = null }) { Text("Cancel") }
            }
        )
    }

    // Leave channel confirmation dialog
    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = { Text("Leave #$channel?") },
            text = { Text("You will stop receiving messages from this channel. You can rejoin later.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.leaveChannel(channel)
                    showLeaveDialog = false
                    onBack()
                }) { Text("Leave", color = Color(0xFFFF3B30)) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Members bottom sheet
    if (showMembersSheet) {
        val members = viewModel.getChannelMembers(channel)
        // Filter to only currently-connected peers (and yourself)
        val onlineMembers = members.filter { it == myPeerID || connectedPeers.contains(it) }

        ModalBottomSheet(
            onDismissRequest = { showMembersSheet = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 32.dp)
            ) {
                Text(
                    "Members in #$channel",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                if (onlineMembers.isEmpty()) {
                    Text(
                        "No members online",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    onlineMembers.forEach { peerID ->
                        val nickname = if (peerID == myPeerID) "You"
                            else peerNicknames[peerID] ?: peerID.take(8)
                        val isOnline = connectedPeers.contains(peerID)

                        ListItem(
                            headlineContent = { Text(nickname) },
                            supportingContent = {
                                Text(
                                    if (peerID == myPeerID) "You" else if (isOnline) "Online" else "Offline",
                                    fontSize = 12.sp,
                                    color = if (isOnline || peerID == myPeerID) Online else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}
