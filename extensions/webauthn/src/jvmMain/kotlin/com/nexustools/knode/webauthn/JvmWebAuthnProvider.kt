package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException

/**
 * JVM desktop [WebAuthnProvider].
 * Interactive WebAuthn registration and assertion ceremonies require native platform bindings
 * or an injected custom [WebAuthnProvider], so [isSupported] honestly reports `false`.
 */
internal class JvmWebAuthnProvider : WebAuthnProvider {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()

    override val backendId: String = when {
        "win" in osName -> "jvm-windows-webauthn"
        "linux" in osName -> "jvm-linux-fido2"
        "mac" in osName || "darwin" in osName -> "jvm-macos-webauthn"
        else -> "jvm-generic"
    }

    override val isSupported: Boolean = false

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean = false

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Interactive WebAuthn registration is not supported on $backendId without a native backend or injected WebAuthnProvider."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Interactive WebAuthn assertion is not supported on $backendId without a native backend or injected WebAuthnProvider."
        )
    }
}

internal actual fun createPlatformWebAuthnProvider(): WebAuthnProvider = JvmWebAuthnProvider()
