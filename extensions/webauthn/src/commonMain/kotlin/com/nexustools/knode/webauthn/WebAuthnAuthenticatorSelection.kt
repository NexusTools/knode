package com.nexustools.knode.webauthn

/**
 * Authenticator selection criteria (`AuthenticatorSelectionCriteria`) for credential creation.
 */
data class WebAuthnAuthenticatorSelection(
    val authenticatorAttachment: String? = null,
    val residentKey: String? = null,
    val requireResidentKey: Boolean = false,
    val userVerification: String? = "preferred"
)
