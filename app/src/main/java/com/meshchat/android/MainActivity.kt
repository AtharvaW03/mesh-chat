package com.meshchat.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.meshchat.android.service.MeshForegroundService
import com.meshchat.android.ui.MeshViewModel
import com.meshchat.android.ui.navigation.MeshChatNavHost
import com.meshchat.android.ui.navigation.Screen
import com.meshchat.android.ui.navigation.bottomNavItems
import com.meshchat.android.ui.theme.MeshChatTheme

class MainActivity : ComponentActivity() {

    private var onPermissionsResult: ((Boolean) -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        onPermissionsResult?.invoke(allGranted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MeshChatTheme {
                val viewModel: MeshViewModel = viewModel()
                var permissionsGranted by remember { mutableStateOf(hasRequiredPermissions()) }

                if (!permissionsGranted) {
                    PermissionGate(
                        onRequestPermissions = {
                            onPermissionsResult = { granted -> permissionsGranted = granted }
                            permissionLauncher.launch(requiredPermissions())
                        }
                    )
                } else {
                    LaunchedEffect(Unit) {
                        viewModel.initMeshService()
                        MeshForegroundService.start(applicationContext)
                    }
                    MainScreen(viewModel)
                }
            }
        }
    }

    private fun hasRequiredPermissions(): Boolean {
        val perms = requiredPermissions()
        return perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun requiredPermissions(): Array<String> {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.toTypedArray()
    }
}

@Composable
private fun PermissionGate(onRequestPermissions: () -> Unit) {
    Scaffold { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MeshChat needs Bluetooth permissions to work")
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRequestPermissions) {
                    Text("Grant Permissions")
                }
            }
        }
    }
}

@Composable
private fun MainScreen(viewModel: MeshViewModel) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route

    // Only show bottom bar on top-level tabs
    val showBottomBar = currentRoute in bottomNavItems.map { it.route }

    val hasUnreadChannels by viewModel.chatState.hasUnreadChannels.collectAsState()
    val hasUnreadDMs by viewModel.chatState.hasUnreadPrivateMessages.collectAsState()

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomNavItems.forEach { screen ->
                        val selected = currentRoute == screen.route
                        val hasBadge = when (screen) {
                            Screen.Channels -> hasUnreadChannels
                            Screen.DMs -> hasUnreadDMs
                            else -> false
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (currentRoute != screen.route) {
                                    navController.navigate(screen.route) {
                                        popUpTo(navController.graph.startDestinationId) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                if (hasBadge) {
                                    BadgedBox(badge = { Badge() }) {
                                        Icon(screen.icon, contentDescription = screen.label)
                                    }
                                } else {
                                    Icon(screen.icon, contentDescription = screen.label)
                                }
                            },
                            label = { Text(screen.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            MeshChatNavHost(navController = navController, viewModel = viewModel)
        }
    }
}
