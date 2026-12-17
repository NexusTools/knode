package com.nexustools.knode.webauthn

/**
 * Platform backend contract for WebAuthn / FIDO2 / Passkey credential creation and assertions.
 */
interface WebAuthnProvider {
    val backendId: String
    val isSupported: Boolean

    suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean

    suspend fun isConditionalMediationAvailable(): Boolean = false

    suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential

    suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential

    fun dispose() {}
}

internal expect fun createPlatformWebAuthnProvider(): WebAuthnProvider
