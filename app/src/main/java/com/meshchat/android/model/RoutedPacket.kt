package com.meshchat.android.model

import com.meshchat.android.protocol.MeshPacket

/**
 * Represents a routed packet with additional metadata.
 * Used for processing and routing packets in the mesh network.
 */
data class RoutedPacket(
    val packet: MeshPacket,
    val peerID: String? = null,
    val relayAddress: String? = null,
    val transferId: String? = null
)
