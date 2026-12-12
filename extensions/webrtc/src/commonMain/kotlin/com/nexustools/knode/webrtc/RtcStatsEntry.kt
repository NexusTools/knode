package com.nexustools.knode.webrtc

/**
 * Single `RTCStats` dictionary entry inside an [RtcStatsReport].
 */
data class RtcStatsEntry(
    val id: String,
    val timestampMs: Double,
    val type: String,
    val values: Map<String, Any>
)
