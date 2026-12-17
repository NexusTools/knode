package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.webrtc.RtcCertificate
import com.nexustools.knode.webrtc.RtcConfiguration
import com.nexustools.knode.webrtc.WebRtcException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual fun ensureWebRtcKNodeModulesRegistered() {
    // Web targets rely on global browser WebRTC / WebCrypto APIs or Node crypto module.
}

internal actual fun webRtcRandomUuid(): String = webBridgeRandomUuid()

internal actual fun webRtcGenerateKeyPairSync(
    type: String,
    namedCurve: String?,
    modulusLength: Int?
): KNodeCryptoKeyPair {
    throw KNodeUnsupportedCapabilityException(
        capability = "webrtc.generateCertificateSync",
        message = "Synchronous key generation is unavailable on web targets; use suspend WebRtcExtension.generateCertificate()"
    )
}

internal actual fun webRtcCreateBrowserPeerDriver(
    configuration: RtcConfiguration,
    listener: WebRtcBrowserPeerListener
): WebRtcBrowserPeerDriver? {
    if (!webBridgeHasRtcPeerConnection()) {
        throw KNodeUnsupportedCapabilityException(
            capability = "RTCPeerConnection",
            message = "Browser RTCPeerConnection API is unavailable in this web runtime"
        )
    }
    return WebRtcBrowserPeerDriverImpl(configuration, listener)
}

internal actual suspend fun webRtcGenerateBrowserCertificate(
    algorithm: String,
    namedCurve: String
): RtcCertificate? {
    if (!webBridgeHasGenerateCertificate()) {
        if (!webBridgeHasRtcPeerConnection()) {
            throw KNodeUnsupportedCapabilityException(
                capability = "RTCPeerConnection.generateCertificate",
                message = "RTCPeerConnection.generateCertificate is unavailable in this web runtime"
            )
        }
        return null
    }
    return suspendCancellableCoroutine { cont ->
        webBridgeGenerateCertificate(
            algorithm = algorithm,
            namedCurve = namedCurve,
            onSuccess = { fpAlg, fp, expiresMs ->
                if (cont.isActive) {
                    cont.resume(
                        RtcCertificate(
                            algorithm = algorithm,
                            fingerprintAlgorithm = fpAlg,
                            fingerprint = fp,
                            certificatePem = "",
                            certificateDer = ByteArray(0),
                            privateKeyPem = "",
                            publicKeyPem = "",
                            expiresEpochMs = expiresMs.toLong()
                        )
                    )
                }
            },
            onError = { err ->
                if (cont.isActive) {
                    cont.resumeWithException(WebRtcException(err, code = "ERR_WEBRTC_CERTIFICATE"))
                }
            }
        )
    }
}
