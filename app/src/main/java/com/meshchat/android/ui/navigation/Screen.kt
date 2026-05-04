package com.meshchat.android.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.People
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(val route: String, val label: String, val icon: ImageVector) {
    object Channels : Screen("channels", "Channels", Icons.Default.Forum)
    object DMs : Screen("dms", "DMs", Icons.AutoMirrored.Filled.Chat)
    object Nearby : Screen("nearby", "Nearby", Icons.Default.People)
    object Diagnostics : Screen("diagnostics", "Diagnostics", Icons.Default.Info)
}

val bottomNavItems = listOf(Screen.Channels, Screen.DMs, Screen.Nearby, Screen.Diagnostics)
