package com.nexustools.knode.webrtc

/**
 * W3C `RTCBundlePolicy` specifying media BUNDLE negotiation behavior.
 */
enum class RtcBundlePolicy(val wireValue: String) {
    BALANCED("balanced"),
    MAX_COMPAT("max-compat"),
    MAX_BUNDLE("max-bundle");

    companion object {
        fun fromWireValue(value: String): RtcBundlePolicy = when (value.trim().lowercase()) {
            "balanced" -> BALANCED
            "max-compat" -> MAX_COMPAT
            "max-bundle" -> MAX_BUNDLE
            else -> BALANCED
        }
    }
}
