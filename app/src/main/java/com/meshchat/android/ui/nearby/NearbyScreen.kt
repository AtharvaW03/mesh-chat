package com.meshchat.android.ui.nearby

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.android.ui.MeshViewModel
import com.meshchat.android.ui.theme.Online

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyScreen(
    viewModel: MeshViewModel,
    onMessagePeer: (String) -> Unit
) {
    val peers by viewModel.chatState.connectedPeers.collectAsState()
    val nicknames by viewModel.chatState.peerNicknames.collectAsState()
    val directMap by viewModel.chatState.peerDirect.collectAsState()
    val favorites by viewModel.chatState.favoritePeers.collectAsState()
    val blockedUsers by viewModel.chatState.blockedUsers.collectAsState()
    var showBlockDialog by remember { mutableStateOf<String?>(null) }
    var showUnblockDialog by remember { mutableStateOf<String?>(null) }
    var showUnblockFingerprintDialog by remember { mutableStateOf<Pair<String, String>?>(null) } // fingerprint to displayName

    // Get the full blocked list (includes offline users)
    val allBlockedUsers = remember(blockedUsers) { viewModel.getBlockedUsersList() }
    // Blocked fingerprints that have no currently-connected peerID (offline blocked users)
    val offlineBlockedUsers = allBlockedUsers.filter { (_, peerID, _) ->
        peerID == null || !peers.contains(peerID)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Nearby Peers") }) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            if (peers.isEmpty()) {
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Default.Bluetooth,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(12.dp))
                            Text("Scanning for peers...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Make sure Bluetooth is enabled on nearby devices",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(peers) { peerID ->
                    val nickname = nicknames[peerID] ?: peerID.take(8)
                    val isDirect = directMap[peerID] ?: false
                    val isFav = favorites.contains(peerID)
                    val isBlocked = blockedUsers.contains(peerID)

                    ListItem(
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(nickname)
                                if (isFav) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Default.Star,
                                        contentDescription = "Favorite",
                                        modifier = Modifier.size(16.dp),
                                        tint = Color(0xFFFFB300)
                                    )
                                }
                                if (isBlocked) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        Icons.Default.Block,
                                        contentDescription = "Blocked",
                                        modifier = Modifier.size(16.dp),
                                        tint = Color(0xFFFF3B30)
                                    )
                                }
                            }
                        },
                        supportingContent = {
                            Text(
                                if (isBlocked) "Blocked" else if (isDirect) "Direct connection" else "Via relay",
                                fontSize = 12.sp,
                                color = if (isBlocked) Color(0xFFFF3B30) else if (isDirect) Online else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        leadingContent = {
                            Icon(
                                if (isDirect) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                contentDescription = null,
                                tint = if (isDirect) Online else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingContent = {
                            Row {
                                // Favorite toggle
                                IconButton(onClick = {
                                    if (isFav) viewModel.removeFavorite(peerID) else viewModel.addFavorite(peerID)
                                }) {
                                    Icon(
                                        if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = if (isFav) "Unfavorite" else "Favorite",
                                        tint = if (isFav) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                // Block/unblock
                                IconButton(onClick = {
                                    if (isBlocked) showUnblockDialog = peerID else showBlockDialog = peerID
                                }) {
                                    Icon(
                                        Icons.Default.Block,
                                        contentDescription = if (isBlocked) "Unblock" else "Block",
                                        tint = if (isBlocked) Color(0xFFFF3B30) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                // Message
                                IconButton(onClick = { onMessagePeer(peerID) }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Chat,
                                        contentDescription = "Message",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    )
                }
            }

            // Blocked Users section (shows offline blocked users not in the peer list above)
            if (offlineBlockedUsers.isNotEmpty()) {
                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        "Blocked Users",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                items(offlineBlockedUsers) { (fingerprint, peerID, nickname) ->
                    val displayName = nickname ?: peerID?.take(8) ?: fingerprint.take(12)
                    ListItem(
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(displayName)
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.Block,
                                    contentDescription = "Blocked",
                                    modifier = Modifier.size(16.dp),
                                    tint = Color(0xFFFF3B30)
                                )
                            }
                        },
                        supportingContent = {
                            Text(
                                "Blocked · Offline",
                                fontSize = 12.sp,
                                color = Color(0xFFFF3B30)
                            )
                        },
                        leadingContent = {
                            Icon(
                                Icons.Default.Bluetooth,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            )
                        },
                        trailingContent = {
                            TextButton(onClick = {
                                showUnblockFingerprintDialog = fingerprint to displayName
                            }) {
                                Text("Unblock", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    )
                }
            }
        }

        // Block confirmation dialog
        showBlockDialog?.let { peerID ->
            val nickname = nicknames[peerID] ?: peerID.take(8)
            AlertDialog(
                onDismissRequest = { showBlockDialog = null },
                title = { Text("Block $nickname?") },
                text = { Text("Messages from this user will be hidden. You can unblock them later.") },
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

        // Unblock confirmation dialog (for online peers)
        showUnblockDialog?.let { peerID ->
            val nickname = nicknames[peerID] ?: peerID.take(8)
            AlertDialog(
                onDismissRequest = { showUnblockDialog = null },
                title = { Text("Unblock $nickname?") },
                text = { Text("You will start seeing messages from this user again.") },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.unblockUser(peerID)
                        showUnblockDialog = null
                    }) { Text("Unblock") }
                },
                dismissButton = {
                    TextButton(onClick = { showUnblockDialog = null }) { Text("Cancel") }
                }
            )
        }

        // Unblock confirmation dialog (for offline/fingerprint-based)
        showUnblockFingerprintDialog?.let { (fingerprint, displayName) ->
            AlertDialog(
                onDismissRequest = { showUnblockFingerprintDialog = null },
                title = { Text("Unblock $displayName?") },
                text = { Text("You will start seeing messages from this user again.") },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.unblockByFingerprint(fingerprint)
                        showUnblockFingerprintDialog = null
                    }) { Text("Unblock") }
                },
                dismissButton = {
                    TextButton(onClick = { showUnblockFingerprintDialog = null }) { Text("Cancel") }
                }
            )
        }
    }
}
