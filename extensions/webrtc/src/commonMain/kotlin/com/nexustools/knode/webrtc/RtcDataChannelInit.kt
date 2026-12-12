package com.nexustools.knode.webrtc

/**
 * W3C `RTCDataChannelInit` options for `createDataChannel`.
 */
data class RtcDataChannelInit(
    val ordered: Boolean = true,
    val maxPacketLifeTime: Int? = null,
    val maxRetransmits: Int? = null,
    val protocol: String = "",
    val negotiated: Boolean = false,
    val id: Int? = null
)
