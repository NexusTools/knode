package com.nexustools.knode.webrtc

/**
 * W3C `RTCStatsReport` mapping stats identifiers to [RtcStatsEntry] snapshots.
 */
class RtcStatsReport(
    val entries: Map<String, RtcStatsEntry>
) {
    val size: Int get() = entries.size

    operator fun get(id: String): RtcStatsEntry? = entries[id]

    fun containsKey(id: String): Boolean = id in entries
}
