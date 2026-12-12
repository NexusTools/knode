package com.nexustools.knode.webrtc

/**
 * Decoded RFC 4960 SCTP packet containing common header fields and chunk list.
 */
data class SctpPacket(
    val sourcePort: Int,
    val destinationPort: Int,
    val verificationTag: Long,
    val checksumValid: Boolean,
    val chunks: List<SctpChunk>
)
