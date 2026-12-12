package com.nexustools.knode.webrtc

/**
 * Structured RFC 4566 / RFC 8829 (JSEP) Session Description Protocol document.
 */
data class SdpDocument(
    val version: Int = 0,
    val originUsername: String = "-",
    val sessionId: String = "0",
    val sessionVersion: Long = 2L,
    val originAddress: String = "127.0.0.1",
    val sessionName: String = "-",
    val timing: String = "0 0",
    val connectionAddress: String? = null,
    val bundleMids: List<String> = emptyList(),
    val msidSemantic: String = "WMS *",
    val sessionIceUfrag: String? = null,
    val sessionIcePwd: String? = null,
    val sessionFingerprintAlgorithm: String? = null,
    val sessionFingerprintValue: String? = null,
    val mediaSections: List<SdpMediaSection> = emptyList(),
    val extraSessionAttributes: List<String> = emptyList()
) {
    fun toSdpString(): String = SdpParser.serialize(this)
}
