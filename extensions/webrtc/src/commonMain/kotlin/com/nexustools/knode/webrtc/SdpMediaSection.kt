package com.nexustools.knode.webrtc

/**
 * Single `m=` media section inside an [SdpDocument].
 */
data class SdpMediaSection(
    val kind: String,
    val port: Int,
    val protocol: String,
    val formats: List<String>,
    val connectionAddress: String? = "0.0.0.0",
    val mid: String? = null,
    val iceUfrag: String? = null,
    val icePwd: String? = null,
    val iceOptions: List<String> = emptyList(),
    val fingerprintAlgorithm: String? = null,
    val fingerprintValue: String? = null,
    val setup: String? = null,
    val direction: RtcRtpTransceiverDirection? = null,
    val rtcpMux: Boolean = false,
    val sctpPort: Int? = null,
    val maxMessageSize: Long? = null,
    val msid: String? = null,
    val rtpmaps: List<String> = emptyList(),
    val fmtps: List<String> = emptyList(),
    val ssrcs: List<String> = emptyList(),
    val candidates: List<RtcIceCandidate> = emptyList(),
    val endOfCandidates: Boolean = false,
    val extraAttributes: List<String> = emptyList()
)
