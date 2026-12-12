package com.nexustools.knode.webauthn

/**
 * Common sealed base for WebAuthn authenticator responses ([WebAuthnAttestationResponse] and
 * [WebAuthnAssertionResponse]).
 */
sealed interface WebAuthnAuthenticatorResponse {
    val clientDataJSON: ByteArray
}
