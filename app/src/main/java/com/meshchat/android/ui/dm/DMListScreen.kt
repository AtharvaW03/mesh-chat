package com.meshchat.android.ui.dm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.android.ui.MeshViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DMListScreen(
    viewModel: MeshViewModel,
    onPeerClick: (String) -> Unit
) {
    val privateChats by viewModel.chatState.privateChats.collectAsState()
    val unreadPeers by viewModel.chatState.unreadPrivateMessages.collectAsState()
    val peerNicknames by viewModel.chatState.peerNicknames.collectAsState()
    val favorites by viewModel.chatState.favoritePeers.collectAsState()
    val blockedUsers by viewModel.chatState.blockedUsers.collectAsState()

    // Show peers that have conversations, sorted by most recent. Filter blocked.
    val conversations = privateChats.entries
        .filter { !blockedUsers.contains(it.key) }
        .sortedByDescending { it.value.lastOrNull()?.timestamp?.time ?: 0L }
        .map { it.key }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Direct Messages") }) }
    ) { padding ->
        if (conversations.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No conversations yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tap a peer in Nearby to start a DM",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(conversations) { peerID ->
                    val nickname = peerNicknames[peerID] ?: peerID.take(8)
                    val lastMsg = privateChats[peerID]?.lastOrNull()
                    val hasUnread = unreadPeers.contains(peerID)
                    val isFav = favorites.contains(peerID)

                    ListItem(
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    nickname,
                                    style = if (hasUnread) MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ) else MaterialTheme.typography.bodyLarge
                                )
                                if (isFav) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Default.Star,
                                        contentDescription = "Favorite",
                                        modifier = Modifier.size(16.dp),
                                        tint = Color(0xFFFFB300)
                                    )
                                }
                            }
                        },
                        supportingContent = {
                            lastMsg?.let {
                                Text(
                                    it.content.take(50),
                                    maxLines = 1,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        trailingContent = {
                            if (hasUnread) {
                                Badge { Text("") }
                            }
                        },
                        modifier = Modifier.clickable { onPeerClick(peerID) }
                    )
                }
            }
        }
    }
}
