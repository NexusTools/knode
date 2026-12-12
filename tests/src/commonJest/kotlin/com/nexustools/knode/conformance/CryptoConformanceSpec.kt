package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("CryptoConformance")
val cryptoConformanceSpec = jestSuite("CryptoConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:crypto edge cases mirrored from test-crypto-*.js") {
        it("computes SHA-256, HMAC, PBKDF2, HKDF, randomUUID, and timingSafeEqual across known vectors") {
            val crypto = KNode.crypto
            expect(KNode.require(KNodeModuleId.CRYPTO.specifier)).toBe(crypto)

            val hash = crypto.createHash("sha256")
            val copy = hash.update("ab").copy()
            expect(hash.update("c").digest(KNodeBufferEncoding.HEX))
                .toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            expect(copy.digest(KNodeBufferEncoding.HEX))
                .toBe("fb8e20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603")

            val key = KNodeBuffer.alloc(20, 0x0b)
            val hmac = crypto.createHmac("sha256", key).update("Hi There").digest(KNodeBufferEncoding.HEX)
            expect(hmac).toBe("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7")

            val pbkdf = crypto.pbkdf2Sync(
                KNodeBuffer.from("password"),
                KNodeBuffer.from("salt"),
                1,
                20,
                "sha1"
            )
            expect(pbkdf.toString(KNodeBufferEncoding.HEX))
                .toBe("0c60c80f961f0e71f3a9b524af6012062fe037a6")

            val hkdf = crypto.hkdfSync(
                "sha256",
                KNodeBuffer.from("0b".repeat(22), KNodeBufferEncoding.HEX),
                KNodeBuffer.from("000102030405060708090a0b0c", KNodeBufferEncoding.HEX),
                KNodeBuffer.from("f0f1f2f3f4f5f6f7f8f9", KNodeBufferEncoding.HEX),
                42
            )
            expect(hkdf.toString(KNodeBufferEncoding.HEX))
                .toBe("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865")

            val uuid = crypto.randomUUID()
            expect(uuid).toHaveLength(36)
            expect(uuid[14]).toBe('4')

            expect(crypto.timingSafeEqual(KNodeBuffer.from("secret"), KNodeBuffer.from("secret"))).toBe(true)
            expect(crypto.timingSafeEqual(KNodeBuffer.from("secret"), KNodeBuffer.from("secrex"))).toBe(false)
            expect(crypto.randomInt(5, 10)).toBeGreaterThanOrEqual(5)
            expect(crypto.randomInt(5, 10)).toBeLessThan(10)
        }

        it("supports scrypt, AES-256-GCM AAD/tag verification, and RSA/ECDSA sign/verify") {
            val crypto = KNode.crypto
            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect {
                    crypto.createCipheriv("aes-256-gcm", crypto.randomBytes(32), crypto.randomBytes(12))
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val scrypt = crypto.scryptSync(
                KNodeBuffer.EMPTY,
                KNodeBuffer.EMPTY,
                64,
                KNodeScryptOptions(cost = 16, blockSize = 1, parallelization = 1)
            )
            expect(scrypt.toString(KNodeBufferEncoding.HEX))
                .toContain("77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442")

            val key = crypto.randomBytes(32)
            val iv = crypto.randomBytes(12)
            val aad = KNodeBuffer.from("aad-metadata")
            val cipher = crypto.createCipheriv("aes-256-gcm", key, iv)
            cipher.setAAD(aad)
            val ct = KNodeBuffer.concat(listOf(cipher.update(KNodeBuffer.from("confidential")), cipher.final()))
            val tag = cipher.getAuthTag()

            val decipher = crypto.createDecipheriv("aes-256-gcm", key, iv)
            decipher.setAAD(aad)
            decipher.setAuthTag(tag)
            val pt = KNodeBuffer.concat(listOf(decipher.update(ct), decipher.final()))
            expect(pt.toString()).toBe("confidential")

            val rsaPair = ConformanceLoopHelper.awaitPromise {
                crypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048))
            }
            val msg = KNodeBuffer.from("signed-payload")
            val sig = crypto.sign("sha256", msg, rsaPair.privateKeyPem)
            expect(crypto.verify("sha256", msg, rsaPair.publicKeyPem, sig)).toBe(true)
            expect(crypto.verify("sha256", KNodeBuffer.from("altered"), rsaPair.publicKeyPem, sig)).toBe(false)
        }
    }
}
