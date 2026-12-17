package com.nexustools.knode.webauthn

import android.content.ContextWrapper
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val androidWebAuthnProviderSuite = jestSuite("AndroidWebAuthnProvider") {

    afterEach {
        WebAuthnExtension.activeActivityProvider = null
    }

    it("exercises AndroidWebAuthnProvider state, context resolution, UVPAA checks, and unsupported operations") {
        val platformProvider = createPlatformWebAuthnProvider()
        expect(platformProvider.backendId).toBe("android-credential-manager")
        expect(platformProvider.isSupported).toBe(false)
        expect(platformProvider.isUserVerifyingPlatformAuthenticatorAvailable()).toBe(false)

        val withStubContext = AndroidWebAuthnProvider(activeActivityProvider = { ContextWrapper(null) })
        expect(withStubContext.isUserVerifyingPlatformAuthenticatorAvailable()).toBe(false)

        WebAuthnExtension.activeActivityProvider = { ContextWrapper(null) }
        expect(AndroidWebAuthnProvider().isUserVerifyingPlatformAuthenticatorAvailable()).toBe(false)

        val createOpts = WebAuthnCreateOptions(
            rp = WebAuthnRpEntity(name = "Acme", id = "acme.test"),
            user = WebAuthnUserEntity(id = byteArrayOf(1, 2), name = "u", displayName = "User"),
            challenge = byteArrayOf(3, 4)
        )
        expect.suspending { platformProvider.create(createOpts) }.rejects.toThrow(WebAuthnUnsupportedException::class)
        expect.suspending { platformProvider.get(WebAuthnGetOptions(challenge = byteArrayOf(3, 4))) }
            .rejects.toThrow(WebAuthnUnsupportedException::class)
    }
}
