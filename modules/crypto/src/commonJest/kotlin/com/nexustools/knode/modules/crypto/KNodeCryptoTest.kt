package com.nexustools.knode.modules.crypto

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeCrypto")
val knodeCryptoSuite = jestSuite("KNodeCrypto") {
    describe("KNodeCrypto") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("digestHmacCiphersKdfsAndSignaturesWorkAcrossKnownVectors") {
            val hash = try {
                KNodeCrypto.createHash("sha256")
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.CRYPTO)
                return@it
            }

            // NIST FIPS 180-4 / Node.js known SHA-256 vector for "abc"
            val copied = hash.update("ab").copy()
            expect(hash.update("c").digest(KNodeBufferEncoding.HEX))
                .toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            expect(copied.digest(KNodeBufferEncoding.HEX))
                .toBe("fb8e20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603")

            // RFC 4231 HMAC-SHA256 Test Case 1: key = 20 x 0x0b, data = "Hi There"
            val key = KNodeBuffer.alloc(20, 0x0b)
            val hmacHex = KNodeCrypto.createHmac("sha256", key).update("Hi There").digest(KNodeBufferEncoding.HEX)
            expect(hmacHex).toBe("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7")

            // RFC 6070 PBKDF2-HMAC-SHA1("password", "salt", 1, 20)
            val pbkdf = KNodeCrypto.pbkdf2Sync(
                KNodeBuffer.from("password"),
                KNodeBuffer.from("salt"),
                1,
                20,
                "sha1"
            )
            expect(pbkdf.toString(KNodeBufferEncoding.HEX)).toBe("0c60c80f961f0e71f3a9b524af6012062fe037a6")

            // RFC 5869 Test Case 1 HKDF-SHA256
            val hkdf = KNodeCrypto.hkdfSync(
                "sha256",
                KNodeBuffer.from("0b".repeat(22), KNodeBufferEncoding.HEX),
                KNodeBuffer.from("000102030405060708090a0b0c", KNodeBufferEncoding.HEX),
                KNodeBuffer.from("f0f1f2f3f4f5f6f7f8f9", KNodeBufferEncoding.HEX),
                42
            )
            expect(hkdf.toString(KNodeBufferEncoding.HEX))
                .toBe("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865")

            // RFC 7914 Scrypt("", "", 16, 1, 1, 64)
            val scrypt = KNodeCrypto.scryptSync(
                KNodeBuffer.EMPTY,
                KNodeBuffer.EMPTY,
                64,
                KNodeScryptOptions(cost = 16, blockSize = 1, parallelization = 1)
            )
            expect(
                scrypt.toString(KNodeBufferEncoding.HEX)
                    .startsWith("77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442")
            ).toBe(true)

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
            expect(KNodeBuffer.concat(listOf(p1, p2)).toString()).toBe("Secret payload ")

            val badTag = KNodeBuffer.from(tag.toByteArray().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() })
            val badDecipher = KNodeCrypto.createDecipheriv("aes-256-gcm", aesKey, iv)
            badDecipher.setAAD(aad)
            badDecipher.setAuthTag(badTag)
            badDecipher.update(ciphertext)
            expect { badDecipher.final() }.toThrow(Throwable::class)

            // AES-128-CBC & AES-128-CTR round-trip
            val k128 = KNodeCrypto.randomBytes(16)
            val iv16 = KNodeCrypto.randomBytes(16)
            val cbcEnc = KNodeCrypto.createCipheriv("aes-128-cbc", k128, iv16)
            val cbcCt = KNodeBuffer.concat(listOf(cbcEnc.update(KNodeBuffer.from("Hello CBC mode!")), cbcEnc.final()))
            val cbcDec = KNodeCrypto.createDecipheriv("aes-128-cbc", k128, iv16)
            expect(KNodeBuffer.concat(listOf(cbcDec.update(cbcCt), cbcDec.final())).toString()).toBe("Hello CBC mode!")

            val ctrEnc = KNodeCrypto.createCipheriv("aes-128-ctr", k128, iv16)
            val ctrCt = KNodeBuffer.concat(listOf(ctrEnc.update(KNodeBuffer.from("Hello CTR stream")), ctrEnc.final()))
            val ctrDec = KNodeCrypto.createDecipheriv("aes-128-ctr", k128, iv16)
            expect(KNodeBuffer.concat(listOf(ctrDec.update(ctrCt), ctrDec.final())).toString()).toBe("Hello CTR stream")

            // Random & timingSafeEqual & webcrypto
            val uuid = KNodeCrypto.randomUUID()
            expect(uuid.length).toBe(36)
            expect(uuid[14]).toBe('4')
            expect(KNodeCrypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abc"))).toBe(true)
            expect(KNodeCrypto.timingSafeEqual(KNodeBuffer.from("abc"), KNodeBuffer.from("abd"))).toBe(false)
            val rInt = KNodeCrypto.randomInt(10, 20)
            expect(rInt in 10 until 20).toBe(true)
            val webRand = KNodeCrypto.webcrypto.getRandomValues(KNodeBuffer.alloc(16))
            expect(webRand).not.toEqual(KNodeBuffer.alloc(16))

            // Asymmetric RSA + ECDSA key generation, sign, and verify
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var rsaPair: KNodeCryptoKeyPair? = null
            var ecPair: KNodeCryptoKeyPair? = null
            var asyncErr: Throwable? = null
            try {
                loop.withCurrent {
                    KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
                        .then { rsaPair = it }
                        .catchError { asyncErr = it }
                    KNodeCrypto.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "prime256v1"))
                        .then { ecPair = it }
                        .catchError { asyncErr = it }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            asyncErr?.let { throw it }

            val resolvedRsa = rsaPair!!
            val resolvedEc = ecPair!!
            val payload = KNodeBuffer.from("message to sign")
            val rsaSig = KNodeCrypto.sign("sha256", payload, resolvedRsa.privateKeyPem)
            expect(KNodeCrypto.verify("sha256", payload, resolvedRsa.publicKeyPem, rsaSig)).toBe(true)
            expect(KNodeCrypto.verify("sha256", KNodeBuffer.from("tampered"), resolvedRsa.publicKeyPem, rsaSig)).toBe(false)

            val ecSig = KNodeCrypto.sign("sha256", payload, resolvedEc.privateKeyPem)
            expect(KNodeCrypto.verify("sha256", payload, resolvedEc.publicKeyPem, ecSig)).toBe(true)
            expect(KNodeCrypto.verify("sha256", KNodeBuffer.from("tampered"), resolvedEc.publicKeyPem, ecSig)).toBe(false)

            KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
            expect(KNode.crypto).toBe(KNodeCrypto)
            expect(KNode.isModuleLoaded(KNodeModuleId.CRYPTO)).toBe(true)
        }
    }
}
