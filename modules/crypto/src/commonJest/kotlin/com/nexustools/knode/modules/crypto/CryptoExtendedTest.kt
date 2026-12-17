package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.runtime.KNodeModuleId

private inline fun captureKNodeCode(block: () -> Unit): String? {
    return try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }
}

@JestSuite("CryptoExtended")
val cryptoExtendedSuite = jestSuite("CryptoExtended") {
    describe("CryptoExtended") {
        it("algorithmParserCoversDigestsCiphersPaddingAndCounters") {
            expect(CryptoAlgorithmParser.normalizeDigest("MD5")).toBe("md5")
            expect(CryptoAlgorithmParser.normalizeDigest("SHA_1")).toBe("sha1")
            expect(CryptoAlgorithmParser.normalizeDigest("RSA-SHA256")).toBe("sha256")
            expect(CryptoAlgorithmParser.normalizeDigest("sha-384")).toBe("sha384")
            expect(CryptoAlgorithmParser.normalizeDigest("rsa_sha512")).toBe("sha512")
            expect(captureKNodeCode { CryptoAlgorithmParser.normalizeDigest("blake2s") })
                .toBe("ERR_CRYPTO_HASH_UNKNOWN")

            expect(CryptoAlgorithmParser.digestBlockSize("md5")).toBe(64)
            expect(CryptoAlgorithmParser.digestBlockSize("sha1")).toBe(64)
            expect(CryptoAlgorithmParser.digestBlockSize("sha256")).toBe(64)
            expect(CryptoAlgorithmParser.digestBlockSize("sha384")).toBe(128)
            expect(CryptoAlgorithmParser.digestBlockSize("sha512")).toBe(128)

            val expectedSpecs = listOf(
                "aes-128-cbc" to Triple("aes", 16, "cbc"),
                "aes-192-cbc" to Triple("aes", 24, "cbc"),
                "aes-256-cbc" to Triple("aes", 32, "cbc"),
                "aes-128-ctr" to Triple("aes", 16, "ctr"),
                "aes-192-ctr" to Triple("aes", 24, "ctr"),
                "aes-256-ctr" to Triple("aes", 32, "ctr"),
                "aes-128-gcm" to Triple("aes", 16, "gcm"),
                "aes-192-gcm" to Triple("aes", 24, "gcm"),
                "aes-256-gcm" to Triple("aes", 32, "gcm"),
                "aes-128-ecb" to Triple("aes", 16, "ecb"),
                "aes-192-ecb" to Triple("aes", 24, "ecb"),
                "aes-256-ecb" to Triple("aes", 32, "ecb"),
                "chacha20-poly1305" to Triple("chacha20", 32, "poly1305")
            )
            for ((name, expected) in expectedSpecs) {
                val spec = CryptoAlgorithmParser.parseCipher(" ${name.uppercase()} ")
                expect(spec.canonicalName).toBe(name)
                expect(spec.family).toBe(expected.first)
                expect(spec.keyBytes).toBe(expected.second)
                expect(spec.mode).toBe(expected.third)
            }
            expect(captureKNodeCode { CryptoAlgorithmParser.parseCipher("des-ede3") })
                .toBe("ERR_CRYPTO_UNKNOWN_CIPHER")

            // PKCS#7 padding & unpadding
            val exactBlock = ByteArray(16) { it.toByte() }
            val paddedBlock = CryptoAlgorithmParser.pkcs7Pad(exactBlock, 16)
            expect(paddedBlock.size).toBe(32)
            expect(CryptoAlgorithmParser.pkcs7Unpad(paddedBlock, 16)).toEqual(exactBlock)

            val shortInput = byteArrayOf(1, 2, 3)
            expect(CryptoAlgorithmParser.pkcs7Unpad(CryptoAlgorithmParser.pkcs7Pad(shortInput, 16), 16))
                .toEqual(shortInput)

            expect { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(0)) }.toThrow(KNodeException::class)
            expect { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(15)) }.toThrow(KNodeException::class)
            expect { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(16) { 0 }) }.toThrow(KNodeException::class)
            expect { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(16) { 17 }) }.toThrow(KNodeException::class)
            val mismatchedPad = ByteArray(16) { 4 }.apply { this[13] = 9 }
            expect { CryptoAlgorithmParser.pkcs7Unpad(mismatchedPad) }.toThrow(KNodeException::class)

            // Counter increment
            val ctr = byteArrayOf(0x00, 0xFF.toByte(), 0xFF.toByte())
            CryptoAlgorithmParser.incrementCounterBe(ctr)
            expect(ctr).toEqual(byteArrayOf(0x01, 0x00, 0x00))
        }

        it("pemDerCodecCoversRsaEcDerRoundTripsAndErrors") {
            // PEM formatting with 64-char wrapping & CRLF parsing
            val sampleDer = ByteArray(150) { i -> (i * 3).toByte() }
            val pem = PemDerCodec.formatPem("TEST KEY", sampleDer)
            val parsed = PemDerCodec.parsePem(pem.replace("\n", "\r\n"))
            expect(parsed.label).toBe("TEST KEY")
            expect(parsed.der).toEqual(sampleDer)

            expect(captureKNodeCode { PemDerCodec.parsePem("not a pem block") }).toBe("ERR_CRYPTO_INVALID_KEY")

            // RSA SPKI & PKCS#8 DER build & extract
            val modulus = ByteArray(128) { i -> if (i == 0) 0x85.toByte() else (i + 1).toByte() }
            val exponent = byteArrayOf(0x01, 0x00, 0x01)
            val spkiDer = PemDerCodec.buildRsaSpkiDer(modulus, exponent)
            val spkiPem = PemDerCodec.formatPem("PUBLIC KEY", spkiDer)
            expect(PemDerCodec.isRsaPem(spkiPem)).toBe(true)
            val spkiComps = PemDerCodec.extractRsaPublicComponents(spkiPem)
            expect(spkiComps.modulusBe).toEqual(modulus)
            expect(spkiComps.exponentBe).toEqual(exponent)

            val p = ByteArray(64) { 0x11 }
            val q = ByteArray(64) { 0x22 }
            val d = ByteArray(128) { 0x33 }
            val dp = ByteArray(64) { 0x44 }
            val dq = ByteArray(64) { 0x55 }
            val qInv = ByteArray(64) { 0x66 }
            val pkcs8Der = PemDerCodec.buildRsaPkcs8Der(modulus, exponent, p, q, d, dp, dq, qInv)
            val pkcs8Pem = PemDerCodec.formatPem("PRIVATE KEY", pkcs8Der)
            expect(PemDerCodec.isRsaPem(pkcs8Pem)).toBe(true)
            val privComps = PemDerCodec.extractRsaPrivateComponents(pkcs8Pem)
            expect(privComps.modulusBe).toEqual(modulus)
            expect(privComps.exponentBe).toEqual(exponent)
            expect(privComps.pBe).toEqual(p)
            expect(privComps.qBe).toEqual(q)

            val pubFromPriv = PemDerCodec.extractRsaPublicComponents(pkcs8Pem)
            expect(pubFromPriv.modulusBe).toEqual(modulus)

            // Unsupported RSA PEM labels
            val certPem = PemDerCodec.formatPem("CERTIFICATE", byteArrayOf(0x30, 0x00))
            expect(PemDerCodec.isRsaPem(certPem)).toBe(false)
            expect { PemDerCodec.extractRsaPublicComponents(certPem) }.toThrow(KNodeException::class)
            expect { PemDerCodec.extractRsaPrivateComponents(spkiPem) }.toThrow(KNodeException::class)

            // EC curves P-256, P-384, P-521
            expect(PemDerCodec.normalizeCurveName("P-256")).toBe("secp256r1")
            expect(PemDerCodec.normalizeCurveName("p384")).toBe("secp384r1")
            expect(PemDerCodec.normalizeCurveName("P-521")).toBe("secp521r1")
            expect(PemDerCodec.curveCoordSize("p256")).toBe(32)
            expect(PemDerCodec.curveCoordSize("p384")).toBe(48)
            expect(PemDerCodec.curveCoordSize("p521")).toBe(66)
            expect(captureKNodeCode { PemDerCodec.normalizeCurveName("secp128r1") })
                .toBe("ERR_CRYPTO_INVALID_CURVE")
            expect(captureKNodeCode { PemDerCodec.curveOidBytes("unknown") })
                .toBe("ERR_CRYPTO_INVALID_CURVE")

            for ((curve, coordLen) in listOf("secp256r1" to 32, "secp384r1" to 48, "secp521r1" to 66)) {
                val x = ByteArray(coordLen) { (it + 1).toByte() }
                val y = ByteArray(coordLen) { (it + 2).toByte() }
                val dEc = ByteArray(coordLen) { (it + 3).toByte() }
                val ecPubPem = PemDerCodec.formatPem("PUBLIC KEY", PemDerCodec.buildEcSpkiDer(curve, x, y))
                val ecPrivPem = PemDerCodec.formatPem("PRIVATE KEY", PemDerCodec.buildEcPkcs8Der(curve, x, y, dEc))
                expect(PemDerCodec.isRsaPem(ecPubPem)).toBe(false)
                expect(PemDerCodec.isRsaPem(ecPrivPem)).toBe(false)

                val pubExtracted = PemDerCodec.extractEcComponents(ecPubPem)
                expect(pubExtracted.curveName).toBe(curve)
                expect(pubExtracted.xBe).toEqual(x)
                expect(pubExtracted.yBe).toEqual(y)

                val privExtracted = PemDerCodec.extractEcComponents(ecPrivPem)
                expect(privExtracted.curveName).toBe(curve)
                expect(privExtracted.xBe).toEqual(x)
                expect(privExtracted.yBe).toEqual(y)
                expect(privExtracted.dBe).toEqual(dEc)
            }

            // Invalid EC PEM label and truncated DER
            expect { PemDerCodec.extractEcComponents(certPem) }.toThrow(KNodeException::class)
            val truncatedPem = PemDerCodec.formatPem("PUBLIC KEY", ByteArray(0))
            expect { PemDerCodec.extractRsaPublicComponents(truncatedPem) }.toThrow(KNodeException::class)

            // ECDSA P1363 <-> DER round-trip including high MSB bit (0x80)
            val rSig = ByteArray(32) { 0x80.toByte() }
            val sSig = ByteArray(32) { 0x05 }
            val p1363 = rSig + sSig
            val derSig = PemDerCodec.ecdsaP1363ToDer(p1363)
            expect(PemDerCodec.ecdsaDerToP1363(derSig, 32)).toEqual(p1363)

            // padLeft branches
            expect(PemDerCodec.padLeft(byteArrayOf(1, 2), 4)).toEqual(byteArrayOf(0, 0, 1, 2))
            expect(PemDerCodec.padLeft(byteArrayOf(1, 2, 3, 4), 2)).toEqual(byteArrayOf(3, 4))
        }

        it("hashesHmacsCiphersKdfsRngAndAsymmetricErrorPaths") {
            try {
                KNodeCrypto.getHashes()
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.CRYPTO)
                return@it
            }

            // Supported hashes & ciphers lists
            val hashes = KNodeCrypto.getHashes()
            expect(hashes.containsAll(listOf("md5", "sha1", "sha256", "sha384", "sha512"))).toBe(true)
            val ciphers = KNodeCrypto.getCiphers()
            expect(ciphers.containsAll(listOf("aes-128-cbc", "aes-256-gcm", "aes-128-ecb"))).toBe(true)

            // Known vectors for md5, sha1, sha384, sha512 for "abc"
            expect(KNodeCrypto.createHash("md5").update("abc").digest(KNodeBufferEncoding.HEX))
                .toBe("900150983cd24fb0d6963f7d28e17f72")
            expect(KNodeCrypto.createHash("sha1").update("abc").digest(KNodeBufferEncoding.HEX))
                .toBe("a9993e364706816aba3e25717850c26c9cd0d89d")
            expect(KNodeCrypto.createHash("sha384").update("abc").digest(KNodeBufferEncoding.HEX))
                .toBe("cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7")
            expect(KNodeCrypto.createHash("sha512").update("abc").digest(KNodeBufferEncoding.HEX))
                .toBe("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f")

            // Finalized hash & hmac errors
            val finalizedHash = KNodeCrypto.createHash("sha256").update("x")
            finalizedHash.digest()
            expect(captureKNodeCode { finalizedHash.update("y") }).toBe("ERR_CRYPTO_HASH_FINALIZED")
            expect(captureKNodeCode { finalizedHash.digest() }).toBe("ERR_CRYPTO_HASH_FINALIZED")
            expect(captureKNodeCode { finalizedHash.copy() }).toBe("ERR_CRYPTO_HASH_FINALIZED")

            val hmac = KNodeCrypto.createHmac("sha1", KNodeBuffer.EMPTY).update("data")
            expect(hmac.digest().length).toBe(20)
            expect(captureKNodeCode { hmac.update("more") }).toBe("ERR_CRYPTO_HASH_FINALIZED")
            expect(captureKNodeCode { hmac.digest() }).toBe("ERR_CRYPTO_HASH_FINALIZED")

            // AES-256-CBC with setAutoPadding(false) on exact 16-byte block & invalid block error
            val key32 = KNodeCrypto.randomBytes(32)
            val iv16 = KNodeCrypto.randomBytes(16)
            val exact16 = KNodeBuffer.from("0123456789ABCDEF")
            val cbcNoPad = KNodeCrypto.createCipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
            val cbcCt = KNodeBuffer.concat(listOf(cbcNoPad.update(exact16), cbcNoPad.final()))
            expect(cbcCt.length).toBe(16)
            val decNoPad = KNodeCrypto.createDecipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
            expect(KNodeBuffer.concat(listOf(decNoPad.update(cbcCt), decNoPad.final())).toString()).toBe("0123456789ABCDEF")

            val badNoPad = KNodeCrypto.createCipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
            expect {
                badNoPad.update(KNodeBuffer.from("short"))
                badNoPad.final()
            }.toThrow(KNodeException::class)

            // AES-192-ECB round-trip
            val key24 = KNodeCrypto.randomBytes(24)
            val ecbEnc = KNodeCrypto.createCipheriv("aes-192-ecb", key24, KNodeBuffer.EMPTY)
            val ecbCt = KNodeBuffer.concat(listOf(ecbEnc.update(KNodeBuffer.from("ECB payload!")), ecbEnc.final()))
            val ecbDec = KNodeCrypto.createDecipheriv("aes-192-ecb", key24, KNodeBuffer.EMPTY)
            expect(KNodeBuffer.concat(listOf(ecbDec.update(ecbCt), ecbDec.final())).toString()).toBe("ECB payload!")

            // Invalid key length & cipher state errors
            expect(
                captureKNodeCode {
                    KNodeCrypto.createCipheriv("aes-256-gcm", KNodeBuffer.alloc(16), KNodeBuffer.alloc(12))
                }
            ).toBe("ERR_CRYPTO_INVALID_KEYLEN")
            val gcmEnc = KNodeCrypto.createCipheriv("aes-128-gcm", KNodeCrypto.randomBytes(16), KNodeCrypto.randomBytes(12), authTagLength = 12)
            expect(captureKNodeCode { gcmEnc.getAuthTag() }).toBe("ERR_CRYPTO_INVALID_STATE")
            gcmEnc.update(KNodeBuffer.from("data"))
            val ct12 = gcmEnc.final()
            val tag12 = gcmEnc.getAuthTag()
            expect(tag12.length).toBe(12)
            expect(captureKNodeCode { gcmEnc.update(KNodeBuffer.from("x")) }).toBe("ERR_CRYPTO_INVALID_STATE")
            expect(captureKNodeCode { gcmEnc.final() }).toBe("ERR_CRYPTO_INVALID_STATE")

            // Missing/wrong-length IV rejection (CBC, CTR require 16 bytes; GCM requires non-empty)
            expect(
                captureKNodeCode {
                    val c = KNodeCrypto.createCipheriv("aes-128-cbc", KNodeCrypto.randomBytes(16), KNodeCrypto.randomBytes(8))
                    c.update(KNodeBuffer.from("0123456789ABCDEF"))
                    c.final()
                }
            ).toBe("ERR_CRYPTO_INVALID_IV")
            expect(
                captureKNodeCode {
                    val c = KNodeCrypto.createCipheriv("aes-128-ctr", KNodeCrypto.randomBytes(16), KNodeBuffer.EMPTY)
                    c.update(KNodeBuffer.from("hello"))
                    c.final()
                }
            ).toBe("ERR_CRYPTO_INVALID_IV")
            expect(
                captureKNodeCode {
                    val c = KNodeCrypto.createCipheriv("aes-128-gcm", KNodeCrypto.randomBytes(16), KNodeBuffer.EMPTY)
                    c.update(KNodeBuffer.from("hello"))
                    c.final()
                }
            ).toBe("ERR_CRYPTO_INVALID_IV")

            // Incremental streaming update() output before final()
            val streamKey = KNodeCrypto.randomBytes(16)
            val streamIv = KNodeCrypto.randomBytes(16)
            val cbcStream = KNodeCrypto.createCipheriv("aes-128-cbc", streamKey, streamIv)
            val cbcUpdateOut = cbcStream.update(KNodeBuffer.from("0123456789ABCDEF"))
            expect(cbcUpdateOut.length).toBe(16)
            val cbcFull = KNodeBuffer.concat(listOf(cbcUpdateOut, cbcStream.final()))
            val cbcStreamDec = KNodeCrypto.createDecipheriv("aes-128-cbc", streamKey, streamIv)
            expect(KNodeBuffer.concat(listOf(cbcStreamDec.update(cbcFull), cbcStreamDec.final())).toString())
                .toBe("0123456789ABCDEF")

            val ctrStream = KNodeCrypto.createCipheriv("aes-128-ctr", streamKey, streamIv)
            val ctrPart1 = ctrStream.update(KNodeBuffer.from("hello "))
            val ctrPart2 = ctrStream.update(KNodeBuffer.from("streaming ctr!"))
            expect(ctrPart1.length).toBe(6)
            expect(ctrPart2.length).toBe(14)
            val ctrFull = KNodeBuffer.concat(listOf(ctrPart1, ctrPart2, ctrStream.final()))
            val ctrDec = KNodeCrypto.createDecipheriv("aes-128-ctr", streamKey, streamIv)
            expect(KNodeBuffer.concat(listOf(ctrDec.update(ctrFull), ctrDec.final())).toString())
                .toBe("hello streaming ctr!")

            // Decipher missing authTag throws
            val missingTagDec = KNodeCrypto.createDecipheriv("aes-128-gcm", KNodeCrypto.randomBytes(16), KNodeCrypto.randomBytes(12), authTagLength = 12)
            missingTagDec.update(ct12)
            expect { missingTagDec.final() }.toThrow(KNodeException::class)

            // RNG bounds & edge cases
            expect(KNodeCrypto.randomBytes(0).length).toBe(0)
            expect(captureKNodeCode { KNodeCrypto.randomBytes(-1) }).toBe("ERR_OUT_OF_RANGE")
            expect(captureKNodeCode { KNodeCrypto.randomInt(5, 5) }).toBe("ERR_OUT_OF_RANGE")
            expect(captureKNodeCode { KNodeCrypto.randomInt(10, 5) }).toBe("ERR_OUT_OF_RANGE")

            // timingSafeEqual length mismatch
            expect(captureKNodeCode { KNodeCrypto.timingSafeEqual(KNodeBuffer.from("ab"), KNodeBuffer.from("abc")) })
                .toBe("ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH")

            // KDF edge cases & errors
            expect(KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, 0, "sha256").length).toBe(0)
            expect(
                captureKNodeCode {
                    KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 0, 16, "sha256")
                }
            ).toBe("ERR_OUT_OF_RANGE")
            expect(
                captureKNodeCode {
                    KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, -1, "sha256")
                }
            ).toBe("ERR_OUT_OF_RANGE")
            // Non-ASCII password + empty salt exercises byte-level PBKDF2 fallback
            val nonAsciiPbkdf = KNodeCrypto.pbkdf2Sync(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 0x80.toByte())), KNodeBuffer.EMPTY, 2, 48, "sha256")
            expect(nonAsciiPbkdf.length).toBe(48)

            expect(KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 0).length).toBe(0)
            expect(
                captureKNodeCode {
                    KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), -1)
                }
            ).toBe("ERR_OUT_OF_RANGE")
            expect(
                captureKNodeCode {
                    KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 16, KNodeScryptOptions(cost = 3))
                }
            ).toBe("ERR_CRYPTO_SCRYPT_INVALID_PARAMETER")
            expect(
                captureKNodeCode {
                    KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 16, KNodeScryptOptions(cost = 16384, blockSize = 8, parallelization = 1, maxmem = 1024))
                }
            ).toBe("ERR_CRYPTO_SCRYPT_INVALID_PARAMETER")

            expect(KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, 0).length).toBe(0)
            expect(
                captureKNodeCode {
                    KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, -1)
                }
            ).toBe("ERR_OUT_OF_RANGE")
            expect(
                captureKNodeCode {
                    KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, 255 * 32 + 1)
                }
            ).toBe("ERR_CRYPTO_INVALID_KEYLEN")

            // Async randomBytesAsync, pbkdf2, scrypt, hkdf, webcrypto.digest, Ed25519 keypair + sign/verify
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var randAsyncZero: KNodeBuffer? = null
            var randAsync16: KNodeBuffer? = null
            var randNegErr: Throwable? = null
            var pbkdfAsync: KNodeBuffer? = null
            var scryptAsync: KNodeBuffer? = null
            var hkdfAsync: KNodeBuffer? = null
            var webDigest: KNodeBuffer? = null
            var edPair: KNodeCryptoKeyPair? = null
            var badKeyTypeErr: Throwable? = null
            var asyncErr: Throwable? = null
            try {
                loop.withCurrent {
                    KNodeCrypto.randomBytesAsync(0).then { randAsyncZero = it }.catchError { asyncErr = it }
                    KNodeCrypto.randomBytesAsync(16).then { randAsync16 = it }.catchError { asyncErr = it }
                    KNodeCrypto.randomBytesAsync(-5).catchError { randNegErr = it; KNodeBuffer.EMPTY }
                    KNodeCrypto.pbkdf2(KNodeBuffer.from("pw"), KNodeBuffer.from("salt"), 2, 16, "sha512").then { pbkdfAsync = it }.catchError { asyncErr = it }
                    KNodeCrypto.scrypt(KNodeBuffer.from("pw"), KNodeBuffer.from("salt"), 16, KNodeScryptOptions(cost = 16, blockSize = 1, parallelization = 1)).then { scryptAsync = it }.catchError { asyncErr = it }
                    KNodeCrypto.hkdf("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.from("info"), 32).then { hkdfAsync = it }.catchError { asyncErr = it }
                    KNodeCrypto.webcrypto.digest("SHA-256", KNodeBuffer.from("abc")).then { webDigest = it }.catchError { asyncErr = it }
                    KNodeCrypto.generateKeyPair("ed25519").then { edPair = it }.catchError { asyncErr = it }
                    KNodeCrypto.generateKeyPair("unknown-algo").catchError { badKeyTypeErr = it; KNodeCryptoKeyPair("", "") }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            expect(asyncErr).toBeNull()
            expect(randAsyncZero?.length).toBe(0)
            expect(randAsync16?.length).toBe(16)
            expect((randNegErr as? KNodeException)?.code).toBe("ERR_OUT_OF_RANGE")
            expect(pbkdfAsync?.length).toBe(16)
            expect(scryptAsync?.length).toBe(16)
            expect(hkdfAsync?.length).toBe(32)
            expect(webDigest?.toString(KNodeBufferEncoding.HEX))
                .toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            expect((badKeyTypeErr as? KNodeException)?.code).toBe("ERR_CRYPTO_INVALID_KEYTYPE")

            val ed = edPair!!
            val msg = KNodeBuffer.from("ed25519 signed message")
            val edSig = KNodeCrypto.sign(null, msg, ed.privateKeyPem)
            expect(KNodeCrypto.verify(null, msg, ed.publicKeyPem, edSig)).toBe(true)
            expect(KNodeCrypto.verify(null, KNodeBuffer.from("altered"), ed.publicKeyPem, edSig)).toBe(false)
            expect(KNodeCrypto.webcrypto.randomUUID().length).toBe(36)
        }
    }
}
