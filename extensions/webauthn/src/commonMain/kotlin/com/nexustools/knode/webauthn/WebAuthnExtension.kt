package com.nexustools.knode.webauthn

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Top-level facade for `:extensions:webauthn`, delegating to [WebAuthnManager.shared].
 */
object WebAuthnExtension {
    private val lock = KNodePlatformLock()
    private var installedManager: WebAuthnManager? = null
    private var activeActivityProviderRef: (() -> Any?)? = null

    val manager: WebAuthnManager
        get() = lock.withLock { installedManager } ?: WebAuthnManager.shared

    var activeActivityProvider: (() -> Any?)?
        get() = lock.withLock { activeActivityProviderRef }
        set(value) {
            lock.withLock {
                activeActivityProviderRef = value
                Unit
            }
        }

    fun install(manager: WebAuthnManager = WebAuthnManager.shared): WebAuthnManager {
        lock.withLock {
            installedManager = manager
            Unit
        }
        return manager
    }

    fun setProviderOverride(provider: WebAuthnProvider?) {
        manager.setProviderOverride(provider)
    }

    suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean =
        manager.isUserVerifyingPlatformAuthenticatorAvailable()

    suspend fun isConditionalMediationAvailable(): Boolean =
        manager.isConditionalMediationAvailable()

    suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential =
        manager.create(options)

    suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential =
        manager.get(options)

    fun resetForTesting() {
        val current = lock.withLock {
            val prev = installedManager
            installedManager = null
            activeActivityProviderRef = null
            prev
        }
        current?.resetForTesting()
        WebAuthnManager.shared.resetForTesting()
    }
}
