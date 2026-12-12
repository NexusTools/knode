package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.android.AndroidWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = AndroidWebAuthnProvider()
}
