package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.mingw.WindowsWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = WindowsWebAuthnProvider()
}
