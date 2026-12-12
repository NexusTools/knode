package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.jvm.JvmWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = JvmWebAuthnProvider()
}
