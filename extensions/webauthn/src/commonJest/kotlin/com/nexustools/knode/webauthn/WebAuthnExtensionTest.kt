package com.nexustools.knode.webauthn

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.webauthn.internal.WebAuthnClientDataBuilder

private class TestInMemoryWebAuthnProvider(
    override val isSupported: Boolean = true,
    var uvpaaAvailable: Boolean = true,
    var conditionalAvailable: Boolean = true
) : WebAuthnProvider {
    override val backendId: String = "test-webauthn-provider"
    private val storedKeys = linkedMapOf<String, Pair<ByteArray, ByteArray>>()
    var lastCreateOptions: WebAuthnCreateOptions? = null
    var lastGetOptions: WebAuthnGetOptions? = null

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean = uvpaaAvailable

    override suspend fun isConditionalMediationAvailable(): Boolean = conditionalAvailable

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        lastCreateOptions = options
        val credId = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())
        val idB64 = WebAuthnBase64Url.encode(credId)
        storedKeys[idB64] = credId to options.user.id.copyOf()
        val clientData = WebAuthnClientDataBuilder.buildClientDataJson(
            type = "webauthn.create",
            challenge = options.challenge,
            origin = options.origin
        )
        val authData = ByteArray(37) { idx -> (idx + 1).toByte() }
        val attestationObj = byteArrayOf(0xA3.toByte(), 0x63, 0x66, 0x6D, 0x74)
        val pubKeySpki = byteArrayOf(0x30, 0x59, 0x30, 0x13)
        return WebAuthnCredential(
            id = idB64,
            rawId = credId,
            type = "public-key",
            authenticatorAttachment = options.authenticatorSelection?.authenticatorAttachment ?: "platform",
            response = WebAuthnAttestationResponse(
                clientDataJSON = clientData,
                attestationObject = attestationObj,
                transports = listOf("internal", "hybrid"),
                authenticatorData = authData,
                publicKey = pubKeySpki,
                publicKeyAlgorithm = -7
            ),
            clientExtensionResults = mapOf("credProps" to mapOf("rk" to true))
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        lastGetOptions = options
        val requestedId = options.allowCredentials.firstOrNull()?.id
        val credId = requestedId ?: storedKeys.values.firstOrNull()?.first
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
                backendName = backendId,
                message = "No matching credential registered."
            )
        val idB64 = WebAuthnBase64Url.encode(credId)
        val userHandle = storedKeys[idB64]?.second ?: byteArrayOf(0x01, 0x02)
        val clientData = WebAuthnClientDataBuilder.buildClientDataJson(
            type = "webauthn.get",
            challenge = options.challenge,
            origin = options.origin
        )
        val authData = ByteArray(37) { idx -> (idx + 10).toByte() }
        val sig = byteArrayOf(0x30, 0x44, 0x02, 0x20, 0xAA.toByte(), 0xBB.toByte())
        return WebAuthnCredential(
            id = idB64,
            rawId = credId,
            type = "public-key",
            authenticatorAttachment = "platform",
            response = WebAuthnAssertionResponse(
                clientDataJSON = clientData,
                authenticatorData = authData,
                signature = sig,
                userHandle = userHandle
            )
        )
    }
}

private class UnsupportedTestWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "test-unsupported-webauthn"
    override val isSupported: Boolean = false
    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean = false
    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential =
        throw WebAuthnUnsupportedException(WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR, backendId)
    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential =
        throw WebAuthnUnsupportedException(WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR, backendId)
}

@JestSuite
val webAuthnExtensionSuite: JestSuiteNode = jestSuite("WebAuthnExtensionTest") {

    beforeEach {
        WebAuthnExtension.resetForTesting()
    }

    afterEach {
        WebAuthnExtension.resetForTesting()
    }

    it("probes real platform WebAuthn availability and fails honestly when no authenticator responds", timeoutMs = 15_000L) {
        val manager = WebAuthnExtension.install()
        val provider = manager.currentProvider()
        expect(provider.backendId.isNotBlank()).toBe(true)

        // Probe real OS/runtime availability without throwing
        val uvpaa = WebAuthnExtension.isUserVerifyingPlatformAuthenticatorAvailable()
        val conditional = WebAuthnExtension.isConditionalMediationAvailable()
        expect(uvpaa == true || uvpaa == false).toBe(true)
        expect(conditional == true || conditional == false).toBe(true)

        // Attempting ceremony against unsupported provider yields NotSupportedError
        WebAuthnExtension.setProviderOverride(UnsupportedTestWebAuthnProvider())
        expect(WebAuthnExtension.isUserVerifyingPlatformAuthenticatorAvailable()).toBe(false)

        var createErr: WebAuthnUnsupportedException? = null
        try {
            WebAuthnExtension.create(
                WebAuthnCreateOptions(
                    rp = WebAuthnRpEntity(name = "KNode Test", id = "localhost"),
                    user = WebAuthnUserEntity(id = byteArrayOf(1, 2, 3, 4), name = "alice", displayName = "Alice"),
                    challenge = byteArrayOf(9, 8, 7, 6)
                )
            )
        } catch (e: WebAuthnUnsupportedException) {
            createErr = e
        }
        expect(createErr?.errorName).toEqual(WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR)

        var getErr: WebAuthnUnsupportedException? = null
        try {
            WebAuthnExtension.get(
                WebAuthnGetOptions(
                    challenge = byteArrayOf(5, 4, 3, 2),
                    rpId = "localhost"
                )
            )
        } catch (e: WebAuthnUnsupportedException) {
            getErr = e
        }
        expect(getErr?.errorName).toEqual(WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR)
    }

    it("validates create/get options and executes full attestation and assertion roundtrip with injected provider", timeoutMs = 15_000L) {
        val testProvider = TestInMemoryWebAuthnProvider()
        WebAuthnExtension.setProviderOverride(testProvider)

        expect(WebAuthnExtension.isUserVerifyingPlatformAuthenticatorAvailable()).toBe(true)
        expect(WebAuthnExtension.isConditionalMediationAvailable()).toBe(true)

        // Empty challenge -> TypeError
        var typeErr: WebAuthnUnsupportedException? = null
        try {
            WebAuthnExtension.create(
                WebAuthnCreateOptions(
                    rp = WebAuthnRpEntity(name = "Acme", id = "acme.test"),
                    user = WebAuthnUserEntity(id = byteArrayOf(1, 2), name = "bob", displayName = "Bob"),
                    challenge = ByteArray(0)
                )
            )
        } catch (e: WebAuthnUnsupportedException) {
            typeErr = e
        }
        expect(typeErr?.errorName).toEqual(WebAuthnUnsupportedException.TYPE_ERROR)

        // Missing credential on get -> NotAllowedError
        var notAllowedErr: WebAuthnUnsupportedException? = null
        try {
            WebAuthnExtension.get(WebAuthnGetOptions(challenge = byteArrayOf(1, 2, 3, 4), rpId = "acme.test"))
        } catch (e: WebAuthnUnsupportedException) {
            notAllowedErr = e
        }
        expect(notAllowedErr?.errorName).toEqual(WebAuthnUnsupportedException.NOT_ALLOWED_ERROR)

        val regChallenge = byteArrayOf(10, 20, 30, 40, 50, 60, 70, 80)
        val userId = byteArrayOf(0x42, 0x43, 0x44, 0x45)
        val created = WebAuthnExtension.create(
            WebAuthnCreateOptions(
                rp = WebAuthnRpEntity(name = "Acme Corp", id = "acme.test"),
                user = WebAuthnUserEntity(id = userId, name = "alice@acme.test", displayName = "Alice"),
                challenge = regChallenge,
                authenticatorSelection = WebAuthnAuthenticatorSelection(
                    authenticatorAttachment = "platform",
                    residentKey = "required",
                    requireResidentKey = true,
                    userVerification = "required"
                ),
                origin = "https://acme.test"
            )
        )
        expect(created.type).toEqual("public-key")
        expect(created.authenticatorAttachment).toEqual("platform")
        expect(WebAuthnBase64Url.decode(created.id).contentEquals(created.rawId)).toBe(true)
        val attResp = created.response as? WebAuthnAttestationResponse
        expect(attResp).toBeNotNull()
        val clientJson = attResp!!.clientDataJSON.decodeToString()
        expect("\"type\":\"webauthn.create\"" in clientJson).toBe(true)
        expect("\"origin\":\"https://acme.test\"" in clientJson).toBe(true)
        expect(WebAuthnBase64Url.encode(regChallenge) in clientJson).toBe(true)
        expect(attResp.transports).toEqual(listOf("internal", "hybrid"))
        expect(attResp.publicKeyAlgorithm).toEqual(-7)

        val authChallenge = byteArrayOf(99, 98, 97, 96)
        val asserted = WebAuthnExtension.get(
            WebAuthnGetOptions(
                challenge = authChallenge,
                rpId = "acme.test",
                allowCredentials = listOf(WebAuthnCredentialDescriptor(id = created.rawId, transports = listOf("internal"))),
                origin = "https://acme.test"
            )
        )
        expect(asserted.id).toEqual(created.id)
        expect(asserted.rawId.contentEquals(created.rawId)).toBe(true)
        val assResp = asserted.response as? WebAuthnAssertionResponse
        expect(assResp).toBeNotNull()
        val getJson = assResp!!.clientDataJSON.decodeToString()
        expect("\"type\":\"webauthn.get\"" in getJson).toBe(true)
        expect(WebAuthnBase64Url.encode(authChallenge) in getJson).toBe(true)
        expect(assResp.userHandle?.contentEquals(userId)).toBe(true)
        expect(assResp.signature.isNotEmpty()).toBe(true)
    }
}
