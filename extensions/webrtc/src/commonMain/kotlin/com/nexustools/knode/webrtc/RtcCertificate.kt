package com.nexustools.knode.webrtc

/**
 * W3C `RTCCertificate` containing an X.509 PEM/DER certificate, key pair, and DTLS fingerprint.
 */
data class RtcCertificate(
    val algorithm: String,
    val fingerprintAlgorithm: String,
    val fingerprint: String,
    val certificatePem: String,
    val certificateDer: ByteArray,
    val privateKeyPem: String,
    val publicKeyPem: String,
    val expiresEpochMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RtcCertificate) return false
        return algorithm == other.algorithm &&
            fingerprintAlgorithm == other.fingerprintAlgorithm &&
            fingerprint == other.fingerprint &&
            certificatePem == other.certificatePem &&
            certificateDer.contentEquals(other.certificateDer) &&
            privateKeyPem == other.privateKeyPem &&
            publicKeyPem == other.publicKeyPem &&
            expiresEpochMs == other.expiresEpochMs
    }

    override fun hashCode(): Int {
        var result = algorithm.hashCode()
        result = 31 * result + fingerprintAlgorithm.hashCode()
        result = 31 * result + fingerprint.hashCode()
        result = 31 * result + certificateDer.contentHashCode()
        result = 31 * result + expiresEpochMs.hashCode()
        return result
    }
}
