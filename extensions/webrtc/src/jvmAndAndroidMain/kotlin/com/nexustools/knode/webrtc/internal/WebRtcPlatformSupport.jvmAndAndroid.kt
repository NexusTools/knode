package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.webrtc.WebRtcException
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec

internal actual fun webRtcGenerateKeyPairSync(
    type: String,
    namedCurve: String?,
    modulusLength: Int?
): KNodeCryptoKeyPair {
    val pair = when (type.lowercase()) {
        "ec" -> {
            val jcaCurve = when (namedCurve) {
                null, "prime256v1", "secp256r1", "P-256" -> "secp256r1"
                "secp384r1", "P-384" -> "secp384r1"
                "secp521r1", "P-521" -> "secp521r1"
                else -> namedCurve
            }
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec(jcaCurve), SecureRandom())
            generator.generateKeyPair()
        }
        "rsa" -> {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(modulusLength ?: 2048, SecureRandom())
            generator.generateKeyPair()
        }
        else -> throw WebRtcException(
            message = "Unsupported synchronous key type '$type'",
            code = "ERR_WEBRTC_UNSUPPORTED_ALGORITHM"
        )
    }
    return KNodeCryptoKeyPair(
        publicKeyPem = encodePemBlock("PUBLIC KEY", pair.public.encoded),
        privateKeyPem = encodePemBlock("PRIVATE KEY", pair.private.encoded)
    )
}

private fun encodePemBlock(label: String, der: ByteArray): String {
    val b64 = KNodeBuffer.wrap(der).toString(KNodeBufferEncoding.BASE64)
    val sb = StringBuilder(b64.length + 64)
    sb.append("-----BEGIN ").append(label).append("-----\n")
    var idx = 0
    while (idx < b64.length) {
        val end = minOf(idx + 64, b64.length)
        sb.append(b64, idx, end).append('\n')
        idx = end
    }
    sb.append("-----END ").append(label).append("-----\n")
    return sb.toString()
}
