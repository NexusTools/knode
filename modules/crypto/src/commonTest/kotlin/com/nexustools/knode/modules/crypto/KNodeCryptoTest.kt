package com.nexustools.knode.modules.crypto

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeCryptoTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun digestHmacCiphersKdfsAndSignaturesWorkAcrossKnownVectors() {
        val hash = try {
            KNodeCrypto.createHash("sha256")
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.CRYPTO, err.moduleId)
            return
        }

        // NIST FIPS 180-4 / Node.js known SHA-256 vector for "abc"
        val copied = hash.update("ab").copy()
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hash.update("c").digest(KNodeBufferEncoding.HEX)
        )
        assertEquals(
            "fb8e20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603",
            copied.digest(KNodeBufferEncoding.HEX)
        )

        // RFC 4231 HMAC-SHA256 Test Case 1: key = 20 x 0x0b, data = "Hi There"
        val key = KNodeBuffer.alloc(20, 0x0b)
        val hmacHex = KNodeCrypto.createHmac("sha256", key).update("Hi There").digest(KNodeBufferEncoding.HEX)
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", hmacHex)

        // RFC 6070 PBKDF2-HMAC-SHA1("password", "salt", 1, 20)
        val pbkdf = KNodeCrypto.pbkdf2Sync(
            KNodeBuffer.from("password"),
            KNodeBuffer.from("salt"),
            1,
            20,
            "sha1"
        )
        assertEquals("0c60c80f961f0e71f3a9b524af6012062fe037a6", pbkdf.toString(KNodeBufferEncoding.HEX))

        // RFC 5869 Test Case 1 HKDF-SHA256
        val hkdf = KNodeCrypto.hkdfSync(
            "sha256",
            KNodeBuffer.from("0b".repeat(22), KNodeBufferEncoding.HEX),
            KNodeBuffer.from("000102030405060708090a0b0c", KNodeBufferEncoding.HEX),
            KNodeBuffer.from("f0f1f2f3f4f5f6f7f8f9", KNodeBufferEncoding.HEX),
            42
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            hkdf.toString(KNodeBufferEncoding.HEX)
        )

        // RFC 7914 Scrypt("", "", 16, 1, 1, 64)
        val scrypt = KNodeCrypto.scryptSync(
            KNodeBuffer.EMPTY,
            KNodeBuffer.EMPTY,
            64,
            KNodeScryptOptions(cost = 16, blockSize = 1, parallelization = 1)
        )
        assertTrue(
            scrypt.toString(KNodeBufferEncoding.HEX).startsWith("77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442")
        )

        // AES-256-GCM encrypt + AAD + decrypt + tampered tag rejection
        val aesKey = KNodeCrypto.randomBytes(32)
        val iv = KNodeCrypto.randomBytes(12)
        val aad = KNodeBuffer.from("header-aad")
        val cipher = KNodeCrypto.createCipheriv("aes-256-gcm", aesKey, iv)
        cipher.setAAD(aad)
        val c1 = cipher.update(KNodeBuffer.from("Secret payload "))
        val c2 = cipher.final()
        val ciphertext = KNodeBuffer.concat(listOf(c1, c2))
        val tag = cipher.getAuthTag()

        val decipher = KNodeCrypto.createDecipheriv("aes-256-gcm", aesKey, iv)
        decipher.setAAD(aad)
        decipher.setAuthTag(tag)
        val p1 = decipher.update(ciphertext)
        val p2 = decipher.final()
        assertEquals("Secret payload ", KNodeBuffer.concat(listOf(p1, p2)).toString())

        val badTag = KNodeBuffer.from(tag.toByteArray().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() })
        val badDecipher = KNodeCrypto.createDecipheriv("aes-256-gcm", aesKey, iv)
        badDecipher.setAAD(aad)
        badDecipher.setAuthTag(badTag)
        badDecipher.update(ciphertext)
        assertFailsWith<Throwable> { badDecipher.final() }

        // AES-128-CBC & AES-128-CTR round-trip
        val k128 = KNodeCrypto.randomBytes(16)
        val iv16 = KNodeCrypto.randomBytes(16)
        val cbcEnc = KNodeCrypto.createCipheriv("aes-128-cbc", k128, iv16)
        val cbcCt = KNodeBuffer.concat(listOf(cbcEnc.update(KNodeBuffer.from("Hello CBC mode!")), cbcEnc.final()))
        val cbcDec = KNodeCrypto.createDecipheriv("aes-128-cbc", k128, iv16)
        assertEquals("Hello CBC mode!", KNodeBuffer.concat(listOf(cbcDec.update(cbcCt), cbcDec.final())).toString())

        val ctrEnc = KNodeCrypto.createCipheriv("aes-128-ctr", k128, iv16)
        val ctrCt = KNodeBuffer.concat(listOf(ctrEnc.update(KNodeBuffer.from("Hello CTR stream")), ctrEnc.final()))
        val ctrDec = KNodeCrypto.createDecipheriv("aes-128-ctr", k128, iv16)
        assertEquals("Hello CTR stream", KNodeBuffer.concat(listOf(ctrDec.update(ctrCt), ctrDec.final())).toString())

        // Random & timingSafeEqual & webcrypto
        val uuid = KNodeCrypto.randomUUID()
        assertEquals(36, uuid.length)
        assertEquals('4', uuid[14])
        assertTrue(KNodeCrypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc")))
        assertFalse(KNodeCrypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abd")))
        val rInt = KNodeCrypto.randomInt(10, 20)
        assertTrue(rInt in 10 until 20)
        val webRand = KNodeCrypto.webcrypto.getRandomValues(KNodeBuffer.alloc(16))
        assertNotEquals(KNodeBuffer.alloc(16), webRand)

        // Asymmetric RSA + ECDSA key generation, sign, and verify
        val loop = KNodeEventLoop.current()
        var rsaPair: KNodeCryptoKeyPair? = null
        var ecPair: KNodeCryptoKeyPair? = null
        var asyncErr: Throwable? = null
        loop.withCurrent {
            KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
                .then { rsaPair = it }
                .catchError { asyncErr = it }
            KNodeCrypto.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "prime256v1"))
                .then { ecPair = it }
                .catchError { asyncErr = it }
        }
        loop.run()
        asyncErr?.let { throw it }

        val resolvedRsa = rsaPair!!
        val resolvedEc = ecPair!!
        val payload = KNodeBuffer.from("message to sign")
        val rsaSig = KNodeCrypto.sign("sha256", payload, resolvedRsa.privateKeyPem)
        assertTrue(KNodeCrypto.verify("sha256", payload, resolvedRsa.publicKeyPem, rsaSig))
        assertFalse(KNodeCrypto.verify("sha256", KNodeBuffer.from("tampered"), resolvedRsa.publicKeyPem, rsaSig))

        val ecSig = KNodeCrypto.sign("sha256", payload, resolvedEc.privateKeyPem)
        assertTrue(KNodeCrypto.verify("sha256", payload, resolvedEc.publicKeyPem, ecSig))
        assertFalse(KNodeCrypto.verify("sha256", KNodeBuffer.from("tampered"), resolvedEc.publicKeyPem, ecSig))

        KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
        assertSame(KNodeCrypto, KNode.crypto)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.CRYPTO))
    }
}
