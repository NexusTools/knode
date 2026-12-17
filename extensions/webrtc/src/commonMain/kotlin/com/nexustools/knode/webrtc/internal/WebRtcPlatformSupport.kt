package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.webrtc.RtcConfiguration

internal expect fun webRtcCurrentEpochMs(): Long

internal expect fun ensureWebRtcKNodeModulesRegistered()

internal expect fun webRtcRandomUuid(): String

internal expect fun webRtcGenerateKeyPairSync(
    type: String,
    namedCurve: String?,
    modulusLength: Int?
): KNodeCryptoKeyPair

internal expect fun webRtcCreateBrowserPeerDriver(
    configuration: RtcConfiguration,
    listener: WebRtcBrowserPeerListener
): WebRtcBrowserPeerDriver?

internal expect suspend fun webRtcGenerateBrowserCertificate(
    algorithm: String,
    namedCurve: String
): RtcCertificate?
