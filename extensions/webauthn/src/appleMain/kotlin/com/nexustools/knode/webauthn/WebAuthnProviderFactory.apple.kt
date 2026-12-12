package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.apple.AppleWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = AppleWebAuthnProvider()
}
