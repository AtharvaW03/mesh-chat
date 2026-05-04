package com.meshchat.android.ui.channels

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.meshchat.android.ui.MeshViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChannelListScreen(
    viewModel: MeshViewModel,
    onChannelClick: (String) -> Unit
) {
    val joinedChannels by viewModel.chatState.joinedChannels.collectAsState()
    val unreadMessages by viewModel.chatState.unreadChannelMessages.collectAsState()
    var showJoinDialog by remember { mutableStateOf(false) }
    var newChannelName by remember { mutableStateOf("") }
    var showLeaveDialog by remember { mutableStateOf<String?>(null) }

    // Always include "general"
    val channels = (setOf("general") + joinedChannels).toList().sorted()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Channels") })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showJoinDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Join channel")
            }
        }
    ) { padding ->
        if (channels.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("No channels yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(channels) { channel ->
                    val unread = unreadMessages[channel] ?: 0
                    ListItem(
                        headlineContent = { Text(channel) },
                        leadingContent = {
                            Icon(
                                Icons.Default.Tag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingContent = {
                            if (unread > 0) {
                                Badge { Text("$unread") }
                            }
                        },
                        modifier = Modifier.combinedClickable(
                            onClick = { onChannelClick(channel) },
                            onLongClick = { if (channel != "general") showLeaveDialog = channel }
                        )
                    )
                }
            }
        }
    }

    // Join channel dialog with optional password
    if (showJoinDialog) {
        AlertDialog(
            onDismissRequest = {
                showJoinDialog = false
                newChannelName = ""
            },
            title = { Text("Join Channel") },
            text = {
                OutlinedTextField(
                    value = newChannelName,
                    onValueChange = {
                        newChannelName = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '-' }
                    },
                    label = { Text("Channel name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newChannelName.isNotBlank()) {
                        viewModel.joinChannel(newChannelName)
                        showJoinDialog = false
                        newChannelName = ""
                    }
                }) { Text("Join") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showJoinDialog = false
                    newChannelName = ""
                }) { Text("Cancel") }
            }
        )
    }

    // Leave channel dialog
    showLeaveDialog?.let { ch ->
        AlertDialog(
            onDismissRequest = { showLeaveDialog = null },
            title = { Text("Leave #$ch?") },
            text = { Text("You will stop receiving messages from this channel. You can rejoin later.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.leaveChannel(ch)
                    showLeaveDialog = null
                }) { Text("Leave", color = Color(0xFFFF3B30)) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = null }) { Text("Cancel") }
            }
        )
    }
}
