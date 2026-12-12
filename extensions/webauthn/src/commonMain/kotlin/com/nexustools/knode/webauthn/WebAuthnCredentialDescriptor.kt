package com.nexustools.knode.webauthn

/**
 * Descriptor (`PublicKeyCredentialDescriptor`) referencing an existing credential by raw ID.
 */
data class WebAuthnCredentialDescriptor(
    val type: String = "public-key",
    val id: ByteArray,
    val transports: List<String> = emptyList()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnCredentialDescriptor) return false
        return type == other.type &&
            id.contentEquals(other.id) &&
            transports == other.transports
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + id.contentHashCode()
        result = 31 * result + transports.hashCode()
        return result
    }
}
