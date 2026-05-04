package com.meshchat.android.util

import android.content.Context
import android.util.Log
import com.meshchat.android.model.MeshFilePacket
import com.meshchat.android.model.MeshMessageType
import java.io.File
import java.util.UUID

/**
 * File utility functions for saving and managing received files.
 */
object FileUtils {

    private const val TAG = "FileUtils"

    fun saveIncomingFile(context: Context, file: MeshFilePacket): String {
        return try {
            val dir = File(context.cacheDir, "meshchat_files")
            if (!dir.exists()) dir.mkdirs()
            val safeFileName = file.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val uniqueName = "${UUID.randomUUID().toString().take(8)}_$safeFileName"
            val outFile = File(dir, uniqueName)
            outFile.writeBytes(file.content)
            Log.d(TAG, "Saved incoming file: ${outFile.absolutePath} (${file.content.size} bytes)")
            outFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save incoming file: ${e.message}")
            "error:${e.message}"
        }
    }

    fun messageTypeForMime(mimeType: String): MeshMessageType {
        return when {
            mimeType.startsWith("image/") -> MeshMessageType.Image
            mimeType.startsWith("audio/") -> MeshMessageType.Audio
            else -> MeshMessageType.File
        }
    }
}
