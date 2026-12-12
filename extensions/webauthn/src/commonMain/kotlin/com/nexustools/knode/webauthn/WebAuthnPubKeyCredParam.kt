package com.nexustools.knode.webauthn

/**
 * COSE key algorithm preference (`PublicKeyCredentialParameters`) for WebAuthn credential creation.
 */
data class WebAuthnPubKeyCredParam(
    val type: String = "public-key",
    val alg: Int
)
