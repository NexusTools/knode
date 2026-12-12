package com.nexustools.knode.webrtc

/**
 * Decoded IP address and port from a STUN `XOR-MAPPED-ADDRESS` or `MAPPED-ADDRESS` attribute.
 */
data class StunXorAddress(
    val address: String,
    val port: Int,
    val family: Int = 1
)
