package com.meshchat.android.crypto

import android.util.Log
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized peer fingerprint management.
 * Maps peer IDs to their Noise static key fingerprints (SHA-256).
 * Supports peer ID rotation by maintaining fingerprint -> peerID reverse lookup.
 */
class PeerFingerprintManager private constructor() {

    companion object {
        private const val TAG = "PeerFingerprintManager"

        @Volatile
        private var instance: PeerFingerprintManager? = null

        fun getInstance(): PeerFingerprintManager {
            return instance ?: synchronized(this) {
                instance ?: PeerFingerprintManager().also { instance = it }
            }
        }
    }

    // peerID -> fingerprint (hex string)
    private val peerToFingerprint = ConcurrentHashMap<String, String>()

    // fingerprint -> peerID (reverse lookup for peer ID rotation)
    private val fingerprintToPeer = ConcurrentHashMap<String, String>()

    /**
     * Store fingerprint for a peer after successful Noise handshake.
     * Calculates SHA-256 fingerprint from the remote static public key.
     */
    fun storeFingerprintForPeer(peerID: String, remoteStaticKey: ByteArray) {
        val fingerprint = calculateFingerprint(remoteStaticKey)
        peerToFingerprint[peerID] = fingerprint
        fingerprintToPeer[fingerprint] = peerID
        Log.d(TAG, "Stored fingerprint for $peerID: ${fingerprint.take(16)}...")
    }

    /**
     * Get fingerprint for a peer (returns null if unknown)
     */
    fun getFingerprintForPeer(peerID: String): String? {
        return peerToFingerprint[peerID]
    }

    /**
     * Get current peer ID for a fingerprint (returns null if not currently online)
     */
    fun getPeerIDForFingerprint(fingerprint: String): String? {
        return fingerprintToPeer[fingerprint]
    }

    /**
     * Remove a peer's fingerprint mapping
     */
    fun removePeer(peerID: String) {
        val fingerprint = peerToFingerprint.remove(peerID)
        if (fingerprint != null) {
            fingerprintToPeer.remove(fingerprint)
        }
        Log.d(TAG, "Removed fingerprint mapping for $peerID")
    }

    /**
     * Update peer ID mapping for peer ID rotation.
     * Allows favorites/blocking to persist across peer ID changes.
     */
    fun updatePeerIDMapping(oldPeerID: String?, newPeerID: String, fingerprint: String) {
        oldPeerID?.let { old ->
            peerToFingerprint.remove(old)
        }
        peerToFingerprint[newPeerID] = fingerprint
        fingerprintToPeer[fingerprint] = newPeerID
        Log.d(TAG, "Updated peer ID mapping: ${oldPeerID ?: "null"} -> $newPeerID for fingerprint ${fingerprint.take(16)}...")
    }

    /**
     * Check if we have a fingerprint for a specific peer
     */
    fun hasFingerprintForPeer(peerID: String): Boolean {
        return peerToFingerprint.containsKey(peerID)
    }

    /**
     * Get all current peer ID to fingerprint mappings
     */
    fun getAllPeerFingerprints(): Map<String, String> {
        return peerToFingerprint.toMap()
    }

    /**
     * Clear all mappings
     */
    fun clear() {
        peerToFingerprint.clear()
        fingerprintToPeer.clear()
    }

    /** Alias for clear() */
    fun clearAllFingerprints() = clear()

    /**
     * Get debug information
     */
    fun getDebugInfo(): String {
        return buildString {
            appendLine("=== PeerFingerprintManager ===")
            appendLine("Tracked peers: ${peerToFingerprint.size}")
            peerToFingerprint.forEach { (peerID, fp) ->
                appendLine("  $peerID -> ${fp.take(16)}...")
            }
        }
    }

    private fun calculateFingerprint(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(publicKey)
        return hash.joinToString("") { "%02x".format(it) }
    }
}
