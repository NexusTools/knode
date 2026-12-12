package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceServer` configuration entry for STUN/TURN URIs and optional credentials.
 */
data class RtcIceServer(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
    val credentialType: String = "password"
)
