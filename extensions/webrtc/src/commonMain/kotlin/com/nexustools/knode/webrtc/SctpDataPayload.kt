package com.nexustools.knode.webrtc

/**
 * Decoded SCTP `DATA` chunk payload with TSN, stream identifier, sequence number, and WebRTC PPID.
 */
data class SctpDataPayload(
    val tsn: Long,
    val streamId: Int,
    val streamSequence: Int,
    val ppid: Long,
    val unordered: Boolean,
    val beginning: Boolean,
    val ending: Boolean,
    val userData: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SctpDataPayload) return false
        return tsn == other.tsn &&
            streamId == other.streamId &&
            streamSequence == other.streamSequence &&
            ppid == other.ppid &&
            unordered == other.unordered &&
            beginning == other.beginning &&
            ending == other.ending &&
            userData.contentEquals(other.userData)
    }

    override fun hashCode(): Int {
        var result = tsn.hashCode()
        result = 31 * result + streamId
        result = 31 * result + streamSequence
        result = 31 * result + ppid.hashCode()
        result = 31 * result + userData.contentHashCode()
        return result
    }
}
