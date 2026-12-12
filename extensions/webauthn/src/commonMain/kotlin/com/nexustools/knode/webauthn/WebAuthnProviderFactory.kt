package com.nexustools.knode.webauthn

/**
 * Resolves the native [WebAuthnProvider] implementation for the active platform target.
 */
expect object WebAuthnProviderFactory {
    fun createDefaultProvider(): WebAuthnProvider
}
