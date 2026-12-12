package com.nexustools.knode.webauthn

/**
 * Options (`PublicKeyCredentialCreationOptions`) for creating a new WebAuthn credential.
 */
data class WebAuthnCreateOptions(
    val rp: WebAuthnRpEntity,
    val user: WebAuthnUserEntity,
    val challenge: ByteArray,
    val pubKeyCredParams: List<WebAuthnPubKeyCredParam> = listOf(
        WebAuthnPubKeyCredParam(alg = -7),
        WebAuthnPubKeyCredParam(alg = -257)
    ),
    val timeoutMs: Long? = null,
    val excludeCredentials: List<WebAuthnCredentialDescriptor> = emptyList(),
    val authenticatorSelection: WebAuthnAuthenticatorSelection? = null,
    val attestation: String = "none",
    val origin: String? = null
) {
    fun validate(backendName: String = "webauthn") {
        if (rp.name.isBlank()) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.TYPE_ERROR,
                backendName = backendName,
                message = "WebAuthn rp.name must not be blank."
            )
        }
        if (user.id.isEmpty() || user.id.size > 64) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.TYPE_ERROR,
                backendName = backendName,
                message = "WebAuthn user.id must be between 1 and 64 bytes."
            )
        }
        if (user.name.isBlank()) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.TYPE_ERROR,
                backendName = backendName,
                message = "WebAuthn user.name must not be blank."
            )
        }
        if (challenge.isEmpty()) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.TYPE_ERROR,
                backendName = backendName,
                message = "WebAuthn challenge must not be empty."
            )
        }
        if (pubKeyCredParams.isEmpty()) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendName,
                message = "WebAuthn pubKeyCredParams must contain at least one algorithm."
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnCreateOptions) return false
        return rp == other.rp &&
            user == other.user &&
            challenge.contentEquals(other.challenge) &&
            pubKeyCredParams == other.pubKeyCredParams &&
            timeoutMs == other.timeoutMs &&
            excludeCredentials == other.excludeCredentials &&
            authenticatorSelection == other.authenticatorSelection &&
            attestation == other.attestation &&
            origin == other.origin
    }

    override fun hashCode(): Int {
        var result = rp.hashCode()
        result = 31 * result + user.hashCode()
        result = 31 * result + challenge.contentHashCode()
        result = 31 * result + pubKeyCredParams.hashCode()
        result = 31 * result + (timeoutMs?.hashCode() ?: 0)
        result = 31 * result + excludeCredentials.hashCode()
        result = 31 * result + (authenticatorSelection?.hashCode() ?: 0)
        result = 31 * result + attestation.hashCode()
        result = 31 * result + (origin?.hashCode() ?: 0)
        return result
    }
}
