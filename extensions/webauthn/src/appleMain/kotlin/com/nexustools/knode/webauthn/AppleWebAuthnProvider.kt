@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.webauthn

import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import platform.AuthenticationServices.ASAuthorizationPlatformPublicKeyCredentialProvider
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthenticationWithBiometrics

/**
 * Apple (`macosArm64`, `iosArm64`, `iosSimulatorArm64`) [WebAuthnProvider] backed by
 * `AuthenticationServices` and `LocalAuthentication` (`LAContext`).
 * Because interactive `ASAuthorizationController` passkey ceremonies require an entitled host
 * application with an active window presentation anchor, [isSupported] honestly reports `false`
 * until presentation-anchor integration is provided.
 */
internal class AppleWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "apple-authentication-services"

    override val isSupported: Boolean = false

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean =
        KNodeIoDispatcher.shared.run {
            val providerAvailable =
                ASAuthorizationPlatformPublicKeyCredentialProvider("localhost").relyingPartyIdentifier == "localhost"
            if (!providerAvailable) return@run false
            val ctx = LAContext()
            ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthenticationWithBiometrics, error = null) ||
                ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null)
        }

    override suspend fun isConditionalMediationAvailable(): Boolean = false

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Apple ASAuthorizationController registration requires an entitled host app presentation anchor."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Apple ASAuthorizationController assertion requires an entitled host app presentation anchor."
        )
    }
}

internal actual fun createPlatformWebAuthnProvider(): WebAuthnProvider = AppleWebAuthnProvider()
