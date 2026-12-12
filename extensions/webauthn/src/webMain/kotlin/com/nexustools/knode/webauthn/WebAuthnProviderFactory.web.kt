package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.web.WebWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = WebWebAuthnProvider()
}
