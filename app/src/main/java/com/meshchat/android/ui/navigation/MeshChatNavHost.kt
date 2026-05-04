package com.meshchat.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.meshchat.android.ui.MeshViewModel
import com.meshchat.android.ui.channels.ChannelListScreen
import com.meshchat.android.ui.channels.ChannelChatScreen
import com.meshchat.android.ui.dm.DMListScreen
import com.meshchat.android.ui.dm.DMChatScreen
import com.meshchat.android.ui.nearby.NearbyScreen
import com.meshchat.android.ui.diagnostics.DiagnosticsScreen

@Composable
fun MeshChatNavHost(
    navController: NavHostController,
    viewModel: MeshViewModel
) {
    NavHost(navController = navController, startDestination = Screen.Channels.route) {
        composable(Screen.Channels.route) {
            ChannelListScreen(
                viewModel = viewModel,
                onChannelClick = { channel ->
                    viewModel.selectChannel(channel)
                    navController.navigate("channel_chat/$channel")
                }
            )
        }
        composable("channel_chat/{channel}") { backStackEntry ->
            val channel = backStackEntry.arguments?.getString("channel") ?: "general"
            ChannelChatScreen(
                viewModel = viewModel,
                channel = channel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.DMs.route) {
            DMListScreen(
                viewModel = viewModel,
                onPeerClick = { peerID ->
                    viewModel.selectDMPeer(peerID)
                    navController.navigate("dm_chat/$peerID")
                }
            )
        }
        composable("dm_chat/{peerID}") { backStackEntry ->
            val peerID = backStackEntry.arguments?.getString("peerID") ?: return@composable
            DMChatScreen(
                viewModel = viewModel,
                peerID = peerID,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Nearby.route) {
            NearbyScreen(viewModel = viewModel, onMessagePeer = { peerID ->
                viewModel.selectDMPeer(peerID)
                navController.navigate("dm_chat/$peerID")
            })
        }
        composable(Screen.Diagnostics.route) {
            DiagnosticsScreen(viewModel = viewModel)
        }
    }
}
