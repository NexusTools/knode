package com.nexustools.knode.webauthn

import com.nexustools.knode.webauthn.linux.LinuxWebAuthnProvider

actual object WebAuthnProviderFactory {
    actual fun createDefaultProvider(): WebAuthnProvider = LinuxWebAuthnProvider()
}
