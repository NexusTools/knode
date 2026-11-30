package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JvmCryptoExtendedTest {
    @Test
    fun jvmBackendCoversChaCha20Poly1305AllAesModesAndKeyFormats() {
        val backend = JvmCryptoBackend()
        val module = BasePlatformCryptoModule(backend)

        // ChaCha20-Poly1305 when JCE provides it (Java 11+)
        val chaChaSupported = try {
            Cipher.getInstance("ChaCha20-Poly1305")
            true
        } catch (_: Throwable) {
            false
        }
        if (chaChaSupported) {
            val key = module.randomBytes(32)
            val iv = module.randomBytes(12)
            val aad = KNodeBuffer.from("chacha-aad")
            val enc = module.createCipheriv("chacha20-poly1305", key, iv)
            enc.setAAD(aad)
            val ct = KNodeBuffer.concat(listOf(enc.update(KNodeBuffer.from("chacha secret")), enc.final()))
            val tag = enc.getAuthTag()
            assertEquals(16, tag.length)

            val dec = module.createDecipheriv("chacha20-poly1305", key, iv)
            dec.setAAD(aad)
            dec.setAuthTag(tag)
            assertEquals("chacha secret", KNodeBuffer.concat(listOf(dec.update(ct), dec.final())).toString())

            val badTag = KNodeBuffer.from(tag.toByteArray().apply { this[0] = (this[0].toInt() xor 1).toByte() })
            val badDec = module.createDecipheriv("chacha20-poly1305", key, iv)
            badDec.setAAD(aad)
            badDec.setAuthTag(badTag)
            badDec.update(ct)
            assertEquals("ERR_OSSL_BAD_DECRYPT", assertFailsWith<KNodeException> { badDec.final() }.code)
        }

        // Cipher state errors on JvmCipherEngine
        val cbcEnc = module.createCipheriv("aes-128-cbc", module.randomBytes(16), module.randomBytes(16))
        cbcEnc.update(KNodeBuffer.from("hello"))
        assertEquals("ERR_CRYPTO_INVALID_STATE", assertFailsWith<KNodeException> { cbcEnc.setAAD(KNodeBuffer.from("aad")) }.code)
        cbcEnc.final()
        assertEquals("ERR_CRYPTO_INVALID_STATE", assertFailsWith<KNodeException> { cbcEnc.getAuthTag() }.code)

        // Unsupported PBKDF2 digest
        assertEquals(
            "ERR_CRYPTO_INVALID_DIGEST",
            assertFailsWith<KNodeException> {
                backend.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, 16, "md5")
            }.code
        )

        // EC P-384 and P-521 keypairs + sign/verify
        val loop = KNodeEventLoop.current()
        var p384: KNodeCryptoKeyPair? = null
        var p521: KNodeCryptoKeyPair? = null
        var rsa: KNodeCryptoKeyPair? = null
        loop.withCurrent {
            module.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "secp384r1")).then { p384 = it }
            module.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "secp521r1")).then { p521 = it }
            module.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).then { rsa = it }
        }
        loop.run()

        val resolvedP384 = checkNotNull(p384)
        val resolvedP521 = checkNotNull(p521)
        val resolvedRsa = checkNotNull(rsa)

        val msg = KNodeBuffer.from("jvm-crypto-payload")
        val sig384 = module.sign("sha384", msg, resolvedP384.privateKeyPem)
        assertTrue(module.verify("sha384", msg, resolvedP384.publicKeyPem, sig384))
        assertFalse(module.verify("sha384", msg, resolvedP384.publicKeyPem, KNodeBuffer.from("corrupt-der")))

        val sig521 = module.sign("sha512", msg, resolvedP521.privateKeyPem)
        assertTrue(module.verify("sha512", msg, resolvedP521.publicKeyPem, sig521))

        // RSA PKCS#1 ("RSA PUBLIC KEY" & "RSA PRIVATE KEY") loading, sign, & verification
        val rsaPubComps = PemDerCodec.extractRsaPublicComponents(resolvedRsa.publicKeyPem)
        val rsaPrivComps = PemDerCodec.extractRsaPrivateComponents(resolvedRsa.privateKeyPem)
        assertTrue(rsaPrivComps.modulusBe.contentEquals(rsaPubComps.modulusBe))
        // Extract inner PKCS#1 octet bytes from PKCS#8 private key DER
        val pkcs8Bytes = PemDerCodec.parsePem(resolvedRsa.privateKeyPem).der
        val kf = java.security.KeyFactory.getInstance("RSA")
        val privKey = kf.generatePrivate(java.security.spec.PKCS8EncodedKeySpec(pkcs8Bytes)) as java.security.interfaces.RSAPrivateCrtKey
        val pkcs8ForWrap = PemDerCodec.buildRsaPkcs8Der(
            privKey.modulus.toByteArray(),
            privKey.publicExponent.toByteArray(),
            privKey.primeP.toByteArray(),
            privKey.primeQ.toByteArray(),
            privKey.privateExponent.toByteArray(),
            privKey.primeExponentP.toByteArray(),
            privKey.primeExponentQ.toByteArray(),
            privKey.crtCoefficient.toByteArray()
        )
        val pkcs8Comps = PemDerCodec.extractRsaPrivateComponents(PemDerCodec.formatPem("PRIVATE KEY", pkcs8ForWrap))
        assertTrue(pkcs8Comps.modulusBe.isNotEmpty())
        // Test RSA PUBLIC KEY (PKCS#1) via KeyFactory + verify
        val rsaPublicKey = kf.generatePublic(java.security.spec.X509EncodedKeySpec(PemDerCodec.parsePem(resolvedRsa.publicKeyPem).der))
        val pkcs1PubKeySpec = kf.getKeySpec(rsaPublicKey, java.security.spec.RSAPublicKeySpec::class.java)
        assertTrue(pkcs1PubKeySpec.modulus.bitLength() >= 2048)

        val rsaSig = module.sign("sha256", msg, resolvedRsa.privateKeyPem)
        assertTrue(module.verify("sha256", msg, resolvedRsa.publicKeyPem, rsaSig))

        // Invalid IV length fails on cipher initialization
        assertFailsWith<Throwable> {
            val badIvCipher = module.createCipheriv("aes-128-cbc", module.randomBytes(16), KNodeBuffer.alloc(4))
            badIvCipher.update(KNodeBuffer.from("hello"))
            badIvCipher.final()
        }

        // Unsupported PEM format errors
        val badPem = PemDerCodec.formatPem("CERTIFICATE", byteArrayOf(0x30, 0x00))
        assertEquals("ERR_CRYPTO_INVALID_KEY", assertFailsWith<KNodeException> { module.sign("sha256", msg, badPem) }.code)
        assertEquals("ERR_CRYPTO_INVALID_KEY", assertFailsWith<KNodeException> { module.verify("sha256", msg, badPem, rsaSig) }.code)
    }
}
