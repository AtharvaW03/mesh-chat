package com.meshchat.android.service

import android.content.Context
import android.util.Log
import com.meshchat.android.ble.BluetoothMeshService

/**
 * Process-wide holder to share a single BluetoothMeshService instance
 * between the foreground service and UI (MainActivity/ViewModels).
 */
object MeshServiceHolder {
    private const val TAG = "MeshServiceHolder"
    @Volatile
    var meshService: BluetoothMeshService? = null
        private set

    @Synchronized
    fun getOrCreate(context: Context): BluetoothMeshService {
        val existing = meshService
        if (existing != null) {
            return try {
                if (existing.isReusable()) {
                    Log.d(TAG, "Reusing existing BluetoothMeshService instance")
                    existing
                } else {
                    Log.w(TAG, "Existing BluetoothMeshService not reusable; replacing with a fresh instance")
                    try { existing.stopServices() } catch (e: Exception) {
                        Log.w(TAG, "Error while stopping non-reusable instance: ${e.message}")
                    }
                    val created = BluetoothMeshService(context.applicationContext)
                    Log.i(TAG, "Created new BluetoothMeshService (replacement)")
                    meshService = created
                    created
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error checking service reusability; creating new instance: ${e.message}")
                val created = BluetoothMeshService(context.applicationContext)
                meshService = created
                created
            }
        }
        val created = BluetoothMeshService(context.applicationContext)
        Log.i(TAG, "Created new BluetoothMeshService (no existing instance)")
        meshService = created
        return created
    }

    @Synchronized
    fun attach(service: BluetoothMeshService) {
        Log.d(TAG, "Attaching BluetoothMeshService to holder")
        meshService = service
    }

    @Synchronized
    fun clear() {
        Log.d(TAG, "Clearing BluetoothMeshService from holder")
        meshService = null
    }
}
