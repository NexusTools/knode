package com.nexustools.knode.webauthn

/**
 * Assertion response (`AuthenticatorAssertionResponse`) returned by `navigator.credentials.get`.
 */
data class WebAuthnAssertionResponse(
    override val clientDataJSON: ByteArray,
    val authenticatorData: ByteArray,
    val signature: ByteArray,
    val userHandle: ByteArray? = null
) : WebAuthnAuthenticatorResponse {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnAssertionResponse) return false
        return clientDataJSON.contentEquals(other.clientDataJSON) &&
            authenticatorData.contentEquals(other.authenticatorData) &&
            signature.contentEquals(other.signature) &&
            ((userHandle == null && other.userHandle == null) ||
                (userHandle != null && other.userHandle != null && userHandle.contentEquals(other.userHandle)))
    }

    override fun hashCode(): Int {
        var result = clientDataJSON.contentHashCode()
        result = 31 * result + authenticatorData.contentHashCode()
        result = 31 * result + signature.contentHashCode()
        result = 31 * result + (userHandle?.contentHashCode() ?: 0)
        return result
    }
}
