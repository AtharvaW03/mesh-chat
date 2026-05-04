package com.meshchat.android.ble

import android.bluetooth.*
import android.content.Context
import android.util.Log
import com.meshchat.android.model.RoutedPacket
import com.meshchat.android.protocol.MeshPacket
import kotlinx.coroutines.*

/**
 * Power-optimized Bluetooth connection manager.
 * Coordinates GATT server, client, and power management components.
 */
class BluetoothConnectionManager(
    private val context: Context,
    private val myPeerID: String,
    private val fragmentManager: FragmentManager? = null
) : PowerManagerDelegate {

    companion object {
        private const val TAG = "BluetoothConnectionManager"
    }

    private val bluetoothManager: BluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private val powerManager = PowerManager(context.applicationContext)
    private val connectionScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val permissionManager = BluetoothPermissionManager(context)
    private val connectionTracker = BluetoothConnectionTracker(connectionScope, powerManager)
    private val packetBroadcaster = BluetoothPacketBroadcaster(connectionScope, connectionTracker, fragmentManager, myPeerID)

    private val componentDelegate = object : BluetoothConnectionManagerDelegate {
        override fun onPacketReceived(packet: MeshPacket, peerID: String, device: BluetoothDevice?) {
            device?.let { bluetoothDevice ->
                val currentRSSI = connectionTracker.getBestRSSI(bluetoothDevice.address)
                if (currentRSSI != null) {
                    delegate?.onRSSIUpdated(bluetoothDevice.address, currentRSSI)
                }
            }
            if (peerID == myPeerID) return
            delegate?.onPacketReceived(packet, peerID, device)
        }

        override fun onDeviceConnected(device: BluetoothDevice) {
            enforceStrictLimits()
            delegate?.onDeviceConnected(device)
        }

        override fun onDeviceDisconnected(device: BluetoothDevice) {
            delegate?.onDeviceDisconnected(device)
        }

        override fun onRSSIUpdated(deviceAddress: String, rssi: Int) {
            delegate?.onRSSIUpdated(deviceAddress, rssi)
        }
    }

    private val serverManager = BluetoothGattServerManager(
        context, connectionScope, connectionTracker, permissionManager, powerManager, componentDelegate, myPeerID
    )
    private val clientManager = BluetoothGattClientManager(
        context, connectionScope, connectionTracker, permissionManager, powerManager, componentDelegate
    )

    private var isActive = false
    var delegate: BluetoothConnectionManagerDelegate? = null
    val addressPeerMap get() = connectionTracker.addressPeerMap

    init {
        powerManager.delegate = this
    }

    private fun enforceStrictLimits() {
        if (!isActive) return
        try {
            val maxOverall = powerManager.getMaxConnections()
            val maxServer = maxOverall
            val maxClient = maxOverall
            val toEvict = connectionTracker.getConnectionsToEvict(maxOverall, maxServer, maxClient)
            if (toEvict.isNotEmpty()) {
                Log.i(TAG, "Enforcing limits (max: $maxOverall) - evicting ${toEvict.size} connections")
                toEvict.forEach { conn ->
                    if (conn.isClient) {
                        try { conn.gatt?.disconnect() } catch (_: Exception) { }
                    } else {
                        serverManager.disconnectDevice(conn.device)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error enforcing limits: ${e.message}")
        }
    }

    fun startServices(): Boolean {
        if (!permissionManager.hasBluetoothPermissions()) {
            Log.e(TAG, "Missing Bluetooth permissions")
            return false
        }
        if (bluetoothAdapter?.isEnabled != true) {
            Log.e(TAG, "Bluetooth is not enabled")
            return false
        }
        try {
            isActive = true
            connectionScope.launch {
                connectionTracker.start()
                powerManager.start()
                if (!serverManager.start()) {
                    Log.e(TAG, "Failed to start server manager")
                    this@BluetoothConnectionManager.isActive = false
                    return@launch
                }
                if (!clientManager.start()) {
                    Log.e(TAG, "Failed to start client manager")
                    this@BluetoothConnectionManager.isActive = false
                    return@launch
                }
                Log.i(TAG, "Bluetooth services started successfully")
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Bluetooth services: ${e.message}")
            isActive = false
            return false
        }
    }

    fun stopServices() {
        isActive = false
        connectionScope.launch {
            clientManager.stop()
            serverManager.stop()
            powerManager.stop()
            connectionTracker.stop()
            connectionScope.cancel()
        }
    }

    fun isReusable(): Boolean = connectionScope.isActive

    fun broadcastPacket(routed: RoutedPacket) {
        if (!isActive) return
        packetBroadcaster.broadcastPacket(routed, serverManager.getGattServer(), serverManager.getCharacteristic())
    }

    fun sendToPeer(peerID: String, routed: RoutedPacket): Boolean {
        if (!isActive) return false
        return packetBroadcaster.sendToPeer(peerID, routed, serverManager.getGattServer(), serverManager.getCharacteristic())
    }

    fun cancelTransfer(transferId: String): Boolean {
        return packetBroadcaster.cancelTransfer(transferId)
    }

    fun sendPacketToPeer(peerID: String, packet: MeshPacket): Boolean {
        if (!isActive) return false
        return packetBroadcaster.sendPacketToPeer(RoutedPacket(packet), peerID, serverManager.getGattServer(), serverManager.getCharacteristic())
    }

    fun startServer() { connectionScope.launch { serverManager.start() } }
    fun stopServer() { connectionScope.launch { serverManager.stop() } }
    fun startClient() { connectionScope.launch { clientManager.start() } }
    fun stopClient() { connectionScope.launch { clientManager.stop() } }

    fun setNicknameResolver(resolver: (String) -> String?) { packetBroadcaster.setNicknameResolver(resolver) }

    fun getConnectedDeviceEntries(): List<Triple<String, Boolean, Int?>> {
        return try {
            connectionTracker.getConnectedDevices().values.map { dc ->
                Triple(dc.device.address, dc.isClient, dc.rssi.takeIf { it != Int.MIN_VALUE })
            }
        } catch (e: Exception) { emptyList() }
    }

    fun getLocalAdapterAddress(): String? = try { bluetoothAdapter?.address } catch (_: Exception) { null }

    fun isClientConnection(address: String): Boolean? {
        return try { connectionTracker.getConnectedDevices()[address]?.isClient } catch (_: Exception) { null }
    }

    fun connectToAddress(address: String): Boolean = clientManager.connectToAddress(address)
    fun disconnectAddress(address: String) { connectionTracker.disconnectDevice(address) }

    fun disconnectAll() {
        connectionScope.launch {
            clientManager.stop()
            serverManager.stop()
            delay(200)
            if (isActive) {
                serverManager.start()
                clientManager.start()
            }
        }
    }

    fun getConnectedDeviceCount(): Int = connectionTracker.getConnectedDeviceCount()

    fun getDebugInfo(): String {
        return buildString {
            appendLine("=== Bluetooth Connection Manager ===")
            appendLine("Active: $isActive")
            appendLine("Bluetooth Enabled: ${bluetoothAdapter?.isEnabled}")
            appendLine("Has Permissions: ${permissionManager.hasBluetoothPermissions()}")
            appendLine()
            appendLine(powerManager.getPowerInfo())
            appendLine()
            appendLine(connectionTracker.getDebugInfo())
        }
    }

    override fun onPowerModeChanged(newMode: PowerManager.PowerMode) {
        connectionScope.launch {
            serverManager.restartAdvertising()
            clientManager.restartScanning()
            enforceStrictLimits()
        }
    }

    override fun onScanStateChanged(shouldScan: Boolean) {
        clientManager.onScanStateChanged(shouldScan)
    }
}

interface BluetoothConnectionManagerDelegate {
    fun onPacketReceived(packet: MeshPacket, peerID: String, device: BluetoothDevice?)
    fun onDeviceConnected(device: BluetoothDevice)
    fun onDeviceDisconnected(device: BluetoothDevice)
    fun onRSSIUpdated(deviceAddress: String, rssi: Int)
}
