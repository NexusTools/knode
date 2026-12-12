package com.nexustools.knode.webauthn

/**
 * User account metadata (`PublicKeyCredentialUserEntity`) for WebAuthn credential creation.
 */
data class WebAuthnUserEntity(
    val id: ByteArray,
    val name: String,
    val displayName: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnUserEntity) return false
        return id.contentEquals(other.id) &&
            name == other.name &&
            displayName == other.displayName
    }

    override fun hashCode(): Int {
        var result = id.contentHashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + displayName.hashCode()
        return result
    }
}
