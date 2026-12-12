package com.nexustools.knode.webrtc

/**
 * Top-level facade for `:extensions:webrtc`, delegating to [WebRtcPeerManager.shared].
 */
object WebRtcExtension {
    val manager: WebRtcPeerManager
        get() = WebRtcPeerManager.shared

    fun createPeerConnection(configuration: RtcConfiguration = RtcConfiguration()): RtcPeerConnection =
        manager.createPeerConnection(configuration)

    fun generateCertificateSync(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate = manager.generateCertificateSync(algorithm, namedCurve)

    suspend fun generateCertificate(
        algorithm: String = "ECDSA",
        namedCurve: String = "P-256"
    ): RtcCertificate = manager.generateCertificate(algorithm, namedCurve)
}
