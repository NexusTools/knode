package com.nexustools.knode.webauthn

/**
 * Relying Party metadata (`PublicKeyCredentialRpEntity`) for WebAuthn registration ceremonies.
 */
data class WebAuthnRpEntity(
    val name: String,
    val id: String? = null
)
