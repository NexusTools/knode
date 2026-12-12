package com.nexustools.knode.webauthn

/**
 * Options (`PublicKeyCredentialRequestOptions` + mediation) for WebAuthn assertion requests.
 */
data class WebAuthnGetOptions(
    val challenge: ByteArray,
    val timeoutMs: Long? = null,
    val rpId: String? = null,
    val allowCredentials: List<WebAuthnCredentialDescriptor> = emptyList(),
    val userVerification: String? = "preferred",
    val mediation: String? = null,
    val origin: String? = null
) {
    fun validate(backendName: String = "webauthn") {
        if (challenge.isEmpty()) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.TYPE_ERROR,
                backendName = backendName,
                message = "WebAuthn assertion challenge must not be empty."
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WebAuthnGetOptions) return false
        return challenge.contentEquals(other.challenge) &&
            timeoutMs == other.timeoutMs &&
            rpId == other.rpId &&
            allowCredentials == other.allowCredentials &&
            userVerification == other.userVerification &&
            mediation == other.mediation &&
            origin == other.origin
    }

    override fun hashCode(): Int {
        var result = challenge.contentHashCode()
        result = 31 * result + (timeoutMs?.hashCode() ?: 0)
        result = 31 * result + (rpId?.hashCode() ?: 0)
        result = 31 * result + allowCredentials.hashCode()
        result = 31 * result + (userVerification?.hashCode() ?: 0)
        result = 31 * result + (mediation?.hashCode() ?: 0)
        result = 31 * result + (origin?.hashCode() ?: 0)
        return result
    }
}
