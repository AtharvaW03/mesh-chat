package com.meshchat.android.ble

import android.bluetooth.*
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import com.meshchat.android.protocol.MeshPacket
import com.meshchat.android.AppConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/**
 * Manages GATT client operations, scanning, and client-side connections
 */
class BluetoothGattClientManager(
    private val context: Context,
    private val connectionScope: CoroutineScope,
    private val connectionTracker: BluetoothConnectionTracker,
    private val permissionManager: BluetoothPermissionManager,
    private val powerManager: PowerManager,
    private val delegate: BluetoothConnectionManagerDelegate?
) {

    companion object {
        private const val TAG = "BluetoothGattClientManager"
    }

    private val bluetoothManager: BluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter
    private val bleScanner: BluetoothLeScanner? = bluetoothAdapter?.bluetoothLeScanner

    fun connectToAddress(deviceAddress: String): Boolean {
        val device = bluetoothAdapter?.getRemoteDevice(deviceAddress)
        return if (device != null) {
            val rssi = connectionTracker.getBestRSSI(deviceAddress) ?: -50
            connectToDevice(device, rssi)
            true
        } else {
            false
        }
    }

    private var scanCallback: ScanCallback? = null
    private var lastScanStartTime = 0L
    private var lastScanStopTime = 0L
    private var isCurrentlyScanning = false
    private val scanRateLimit = 5000L
    private var rssiMonitoringJob: Job? = null
    private var isActive = false

    fun start(): Boolean {
        if (isActive) return true
        if (!permissionManager.hasBluetoothPermissions()) return false
        if (bluetoothAdapter?.isEnabled != true) return false
        if (bleScanner == null) return false

        isActive = true
        connectionScope.launch {
            if (powerManager.shouldUseDutyCycle()) {
                Log.i(TAG, "Using power-aware duty cycling")
            } else {
                startScanning()
            }
            startRSSIMonitoring()
        }
        return true
    }

    fun stop() {
        if (!isActive) {
            stopScanning()
            stopRSSIMonitoring()
            return
        }
        isActive = false
        connectionScope.launch {
            try {
                connectionTracker.getConnectedDevices().values.filter { it.isClient && it.gatt != null }.forEach { dc ->
                    try { dc.gatt?.disconnect() } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
            stopScanning()
            stopRSSIMonitoring()
        }
    }

    fun onScanStateChanged(shouldScan: Boolean) {
        if (shouldScan) startScanning() else stopScanning()
    }

    private fun startRSSIMonitoring() {
        rssiMonitoringJob?.cancel()
        rssiMonitoringJob = connectionScope.launch {
            while (isActive) {
                try {
                    connectionTracker.getConnectedDevices().values.filter { it.isClient && it.gatt != null }.forEach { deviceConn ->
                        try { deviceConn.gatt?.readRemoteRssi() } catch (_: Exception) { }
                    }
                    delay(AppConstants.Mesh.RSSI_UPDATE_INTERVAL_MS)
                } catch (_: Exception) {
                    delay(AppConstants.Mesh.RSSI_UPDATE_INTERVAL_MS)
                }
            }
        }
    }

    private fun stopRSSIMonitoring() {
        rssiMonitoringJob?.cancel()
        rssiMonitoringJob = null
    }

    @Suppress("DEPRECATION")
    private fun startScanning() {
        if (!permissionManager.hasBluetoothPermissions() || bleScanner == null || !isActive) return

        val currentTime = System.currentTimeMillis()
        if (isCurrentlyScanning) return

        val timeSinceLastStart = currentTime - lastScanStartTime
        if (timeSinceLastStart < scanRateLimit) {
            val remainingWait = scanRateLimit - timeSinceLastStart
            connectionScope.launch {
                delay(remainingWait)
                if (isActive && !isCurrentlyScanning) startScanning()
            }
            return
        }

        val scanFilter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(AppConstants.Mesh.Gatt.SERVICE_UUID))
            .build()

        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { handleScanResult(it) }
            }
            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan failed: $errorCode")
                isCurrentlyScanning = false
                lastScanStopTime = System.currentTimeMillis()
                if (errorCode == 6) {
                    connectionScope.launch {
                        delay(10000)
                        if (isActive) startScanning()
                    }
                }
            }
        }

        try {
            lastScanStartTime = currentTime
            isCurrentlyScanning = true
            bleScanner.startScan(listOf(scanFilter), powerManager.getScanSettings(), scanCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Exception starting scan: ${e.message}")
            isCurrentlyScanning = false
        }
    }

    @Suppress("DEPRECATION")
    private fun stopScanning() {
        if (!permissionManager.hasBluetoothPermissions() || bleScanner == null) return
        if (isCurrentlyScanning) {
            try {
                scanCallback?.let { bleScanner.stopScan(it) }
            } catch (_: Exception) { }
            isCurrentlyScanning = false
            lastScanStopTime = System.currentTimeMillis()
        }
    }

    private fun handleScanResult(result: ScanResult) {
        val device = result.device
        val rssi = result.rssi
        val deviceAddress = device.address
        val scanRecord = result.scanRecord

        val hasOurService = scanRecord?.serviceUuids?.any { it.uuid == AppConstants.Mesh.Gatt.SERVICE_UUID } == true
        if (!hasOurService) return

        val serviceData = scanRecord?.getServiceData(ParcelUuid(AppConstants.Mesh.Gatt.SERVICE_UUID))
        val peerID = if (serviceData != null && serviceData.size >= 8) {
            serviceData.joinToString("") { "%02x".format(it) }
        } else null

        if (peerID != null && connectionTracker.isPeerConnected(peerID)) return

        connectionTracker.updateScanRSSI(deviceAddress, rssi)

        if (rssi < powerManager.getRSSIThreshold()) return
        if (connectionTracker.isDeviceConnected(deviceAddress)) return
        if (!connectionTracker.isConnectionAttemptAllowed(deviceAddress)) return

        val maxOverall = powerManager.getMaxConnections()
        if (!connectionTracker.canConnectAsClient(maxOverall, maxOverall)) return

        if (connectionTracker.addPendingConnection(deviceAddress)) {
            connectToDevice(device, rssi, peerID)
        }
    }

    @Suppress("DEPRECATION")
    private fun connectToDevice(device: BluetoothDevice, rssi: Int, peerID: String? = null) {
        if (!permissionManager.hasBluetoothPermissions()) return

        val deviceAddress = device.address
        Log.i(TAG, "Connecting to MeshChat device: $deviceAddress (peerID: $peerID)")

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    connectionScope.launch {
                        delay(200)
                        gatt.requestMtu(517)
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectionTracker.cleanupDeviceConnection(deviceAddress)
                    connectionTracker.removePendingConnection(deviceAddress)
                    delegate?.onDeviceDisconnected(gatt.device)
                    connectionScope.launch {
                        delay(500)
                        try { gatt.close() } catch (_: Exception) { }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val deviceConn = BluetoothConnectionTracker.DeviceConnection(
                        device = gatt.device, gatt = gatt, rssi = rssi, isClient = true, peerID = peerID
                    )
                    connectionTracker.addDeviceConnection(deviceAddress, deviceConn)
                    gatt.discoverServices()
                } else {
                    gatt.disconnect()
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val service = gatt.getService(AppConstants.Mesh.Gatt.SERVICE_UUID)
                    val characteristic = service?.getCharacteristic(AppConstants.Mesh.Gatt.CHARACTERISTIC_UUID)
                    if (characteristic != null) {
                        connectionTracker.getDeviceConnection(deviceAddress)?.let { deviceConn ->
                            connectionTracker.updateDeviceConnection(deviceAddress, deviceConn.copy(characteristic = characteristic))
                        }
                        gatt.setCharacteristicNotification(characteristic, true)
                        val descriptor = characteristic.getDescriptor(AppConstants.Mesh.Gatt.DESCRIPTOR_UUID)
                        if (descriptor != null) {
                            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            gatt.writeDescriptor(descriptor)
                            connectionScope.launch {
                                delay(200)
                                delegate?.onDeviceConnected(device)
                            }
                        } else {
                            gatt.disconnect()
                        }
                    } else {
                        gatt.disconnect()
                    }
                } else {
                    gatt.disconnect()
                }
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val value = characteristic.value
                val packet = MeshPacket.fromBinaryData(value)
                if (packet != null) {
                    val peerID = packet.senderID.take(8).toByteArray().joinToString("") { "%02x".format(it) }
                    delegate?.onPacketReceived(packet, peerID, gatt.device)
                }
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    connectionTracker.getDeviceConnection(gatt.device.address)?.let { deviceConn ->
                        connectionTracker.updateDeviceConnection(gatt.device.address, deviceConn.copy(rssi = rssi))
                    }
                }
            }
        }

        try {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            Log.e(TAG, "Exception connecting to $deviceAddress: ${e.message}")
        }
    }

    fun restartScanning() {
        if (!isActive) return
        connectionScope.launch {
            stopScanning()
            delay(1000)
            if (!powerManager.shouldUseDutyCycle()) startScanning()
        }
    }
}
