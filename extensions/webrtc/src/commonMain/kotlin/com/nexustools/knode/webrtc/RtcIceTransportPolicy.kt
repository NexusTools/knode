package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceTransportPolicy` controlling candidate selection.
 */
enum class RtcIceTransportPolicy(val wireValue: String) {
    ALL("all"),
    RELAY("relay");

    companion object {
        fun fromWireValue(value: String): RtcIceTransportPolicy = when (value.trim().lowercase()) {
            "relay" -> RELAY
            else -> ALL
        }
    }
}
