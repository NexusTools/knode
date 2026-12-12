package com.nexustools.knode.webauthn

/**
 * Resolved WebAuthn credential (`PublicKeyCredential`) returned from registration or authentication.
 */
data class WebAuthnCredential(
    val id: String,
    val rawId: ByteArray,
    val type: String = "public-key",
    val authenticatorAttachment: String? = null,
    val response: WebAuthnAuthenticatorResponse,
    val clientExtensionResults: Map<String, Any?> = emptyMap()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnCredential) return false
        return id == other.id &&
            rawId.contentEquals(other.rawId) &&
            type == other.type &&
            authenticatorAttachment == other.authenticatorAttachment &&
            response == other.response &&
            clientExtensionResults == other.clientExtensionResults
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + rawId.contentHashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + (authenticatorAttachment?.hashCode() ?: 0)
        result = 31 * result + response.hashCode()
        result = 31 * result + clientExtensionResults.hashCode()
        return result
    }
}
