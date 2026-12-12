package com.nexustools.knode.webauthn

/**
 * Attestation response (`AuthenticatorAttestationResponse`) returned by `navigator.credentials.create`.
 */
data class WebAuthnAttestationResponse(
    override val clientDataJSON: ByteArray,
    val attestationObject: ByteArray,
    val transports: List<String> = emptyList(),
    val authenticatorData: ByteArray? = null,
    val publicKey: ByteArray? = null,
    val publicKeyAlgorithm: Int? = null
) : WebAuthnAuthenticatorResponse {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnAttestationResponse) return false
        return clientDataJSON.contentEquals(other.clientDataJSON) &&
            attestationObject.contentEquals(other.attestationObject) &&
            transports == other.transports &&
            ((authenticatorData == null && other.authenticatorData == null) ||
                (authenticatorData != null && other.authenticatorData != null && authenticatorData.contentEquals(other.authenticatorData))) &&
            ((publicKey == null && other.publicKey == null) ||
                (publicKey != null && other.publicKey != null && publicKey.contentEquals(other.publicKey))) &&
            publicKeyAlgorithm == other.publicKeyAlgorithm
    }

    override fun hashCode(): Int {
        var result = clientDataJSON.contentHashCode()
        result = 31 * result + attestationObject.contentHashCode()
        result = 31 * result + transports.hashCode()
        result = 31 * result + (authenticatorData?.contentHashCode() ?: 0)
        result = 31 * result + (publicKey?.contentHashCode() ?: 0)
        result = 31 * result + (publicKeyAlgorithm ?: 0)
        return result
    }
}
