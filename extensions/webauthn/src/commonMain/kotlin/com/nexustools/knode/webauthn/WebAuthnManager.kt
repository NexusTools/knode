package com.nexustools.knode.webauthn

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe coordinator for WebAuthn / Passkey operations across platforms, supporting
 * runtime [WebAuthnProvider] overrides for custom authenticators and deterministic testing.
 */
class WebAuthnManager(
    initialProvider: WebAuthnProvider? = null
) {
    private val lock = KNodePlatformLock()
    private var defaultProvider: WebAuthnProvider? = initialProvider
    private var providerOverride: WebAuthnProvider? = null

    val isSupported: Boolean
        get() = currentProvider().isSupported

    fun currentProvider(): WebAuthnProvider = lock.withLock {
        providerOverride ?: defaultProvider ?: WebAuthnProviderFactory.createDefaultProvider().also {
            defaultProvider = it
        }
    }

    fun setProviderOverride(provider: WebAuthnProvider?) {
        lock.withLock {
            providerOverride = provider
            Unit
        }
    }

    suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        val provider = currentProvider()
        if (!provider.isSupported) return false
        return provider.isUserVerifyingPlatformAuthenticatorAvailable()
    }

    suspend fun isConditionalMediationAvailable(): Boolean {
        val provider = currentProvider()
        if (!provider.isSupported) return false
        return provider.isConditionalMediationAvailable()
    }

    suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        val provider = currentProvider()
        options.validate(provider.backendId)
        if (!provider.isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = provider.backendId,
                message = "WebAuthn is not supported on backend '${provider.backendId}'."
            )
        }
        return provider.create(options)
    }

    suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        val provider = currentProvider()
        options.validate(provider.backendId)
        if (!provider.isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = provider.backendId,
                message = "WebAuthn is not supported on backend '${provider.backendId}'."
            )
        }
        return provider.get(options)
    }

    fun resetForTesting() {
        val toDispose = lock.withLock {
            val prev = providerOverride
            providerOverride = null
            prev
        }
        toDispose?.dispose()
    }

    companion object {
        val shared: WebAuthnManager by lazy { WebAuthnManager() }
    }
}
