package com.meshchat.android.service

import android.util.Log
import com.meshchat.android.noise.NoiseChannelEncryption

/**
 * Manages channel join/leave, passwords, and encryption keys.
 * Delegates encryption to NoiseChannelEncryption.
 */
class ChannelManager {

    companion object {
        private const val TAG = "ChannelManager"
    }

    private val channelEncryption = NoiseChannelEncryption()

    fun setChannelPassword(channel: String, password: String) {
        channelEncryption.setChannelPassword(password, channel)
        Log.d(TAG, "Set password for channel: $channel")
    }

    fun removeChannelPassword(channel: String) {
        channelEncryption.removeChannelPassword(channel)
        Log.d(TAG, "Removed password for channel: $channel")
    }

    fun hasPassword(channel: String): Boolean = channelEncryption.hasChannelKey(channel)

    fun encryptForChannel(message: String, channel: String): ByteArray? {
        return try {
            channelEncryption.encryptChannelMessage(message, channel)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encrypt for channel $channel: ${e.message}")
            null
        }
    }

    fun decryptFromChannel(encryptedData: ByteArray, channel: String): String? {
        return try {
            channelEncryption.decryptChannelMessage(encryptedData, channel)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt from channel $channel: ${e.message}")
            null
        }
    }

    fun clear() {
        channelEncryption.clear()
    }
}
