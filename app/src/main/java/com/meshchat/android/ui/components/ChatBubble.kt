package com.meshchat.android.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meshchat.android.model.DeliveryStatus
import com.meshchat.android.model.MeshMessage
import com.meshchat.android.ui.theme.Primary
import com.meshchat.android.ui.theme.Online
import com.meshchat.android.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm", Locale.US)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(
    message: MeshMessage,
    isMe: Boolean,
    onBlockUser: ((String) -> Unit)? = null
) {
    var showMenu by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMe) Alignment.End else Alignment.Start
    ) {
        if (!isMe) {
            Text(
                text = message.sender,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Box {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isMe)
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                else
                    MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { showMenu = true }
                    )
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(
                        text = message.content,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = timeFormat.format(message.timestamp),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isMe && message.isPrivate) {
                            DeliveryIndicator(message.deliveryStatus)
                        }
                    }
                }
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Copy message") },
                    leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                    onClick = {
                        clipboardManager.setText(AnnotatedString(message.content))
                        showMenu = false
                    }
                )
                if (!isMe && message.senderPeerID != null && onBlockUser != null) {
                    DropdownMenuItem(
                        text = { Text("Block ${message.sender}", color = Color(0xFFFF3B30)) },
                        leadingIcon = { Icon(Icons.Default.Block, contentDescription = null, tint = Color(0xFFFF3B30)) },
                        onClick = {
                            showMenu = false
                            onBlockUser(message.senderPeerID!!)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeliveryIndicator(status: DeliveryStatus?) {
    when (status) {
        is DeliveryStatus.Sending -> {
            // No icon while sending
        }
        is DeliveryStatus.Sent -> {
            Icon(
                Icons.Default.Check,
                contentDescription = "Sent",
                modifier = Modifier.size(14.dp),
                tint = Muted
            )
        }
        is DeliveryStatus.Delivered -> {
            Icon(
                Icons.Default.DoneAll,
                contentDescription = "Delivered",
                modifier = Modifier.size(14.dp),
                tint = Online
            )
        }
        is DeliveryStatus.Read -> {
            Icon(
                Icons.Default.DoneAll,
                contentDescription = "Read",
                modifier = Modifier.size(14.dp),
                tint = Primary
            )
        }
        is DeliveryStatus.Failed, null -> {
            // No indicator
        }
    }
}
