package com.meshchat.android.ui.dm

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.android.ui.MeshViewModel
import com.meshchat.android.ui.components.ChatBubble

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DMChatScreen(
    viewModel: MeshViewModel,
    peerID: String,
    onBack: () -> Unit
) {
    val privateChats by viewModel.chatState.privateChats.collectAsState()
    val peerNicknames by viewModel.chatState.peerNicknames.collectAsState()
    val messages = privateChats[peerID] ?: emptyList()
    val nickname = peerNicknames[peerID] ?: peerID.take(8)
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val myPeerID = viewModel.meshService.collectAsState().value?.myPeerID

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(nickname) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding()) {
                val byteLen = inputText.toByteArray(Charsets.UTF_8).size
                val overLimit = byteLen > 255
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { new ->
                                inputText = if (new.toByteArray(Charsets.UTF_8).size <= 255) new
                                else inputText
                            },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Message $nickname") },
                            singleLine = true,
                            isError = overLimit
                        )
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                if (inputText.isNotBlank() && !overLimit) {
                                    viewModel.sendPrivateMessage(inputText.trim(), peerID)
                                    inputText = ""
                                }
                            },
                            enabled = inputText.isNotBlank() && !overLimit
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                    if (byteLen > 200) {
                        Text(
                            "$byteLen / 255 bytes",
                            fontSize = 11.sp,
                            color = if (overLimit) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, top = 2.dp)
                        )
                    }
                }
            }
        }
    ) { padding ->
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "Start of encrypted conversation with $nickname",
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
                        onBlockUser = null // Blocking in DMs done from Nearby screen
                    )
                }
            }
        }
    }
}
