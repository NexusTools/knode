package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCryptoKeyPair

internal actual fun webRtcGenerateKeyPairSync(
    type: String,
    namedCurve: String?,
    modulusLength: Int?
): KNodeCryptoKeyPair {
    if (type.equals("ec", ignoreCase = true) &&
        (namedCurve == null || namedCurve == "prime256v1" || namedCurve == "secp256r1" || namedCurve == "P-256")
    ) {
        return EcP256KeyGen.generateKeyPairSync()
    }
    throw KNodeUnsupportedCapabilityException(
        capability = "webrtc.generateCertificateSync($type, $namedCurve)",
        message = "Synchronous native key generation supports ECDSA P-256 only; use suspend WebRtcExtension.generateCertificate() for '$type' ($namedCurve)"
    )
}
