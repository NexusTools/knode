package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CryptoExtendedTest {
    @Test
    fun algorithmParserCoversDigestsCiphersPaddingAndCounters() {
        assertEquals("md5", CryptoAlgorithmParser.normalizeDigest("MD5"))
        assertEquals("sha1", CryptoAlgorithmParser.normalizeDigest("SHA_1"))
        assertEquals("sha256", CryptoAlgorithmParser.normalizeDigest("RSA-SHA256"))
        assertEquals("sha384", CryptoAlgorithmParser.normalizeDigest("sha-384"))
        assertEquals("sha512", CryptoAlgorithmParser.normalizeDigest("rsa_sha512"))
        assertEquals(
            "ERR_CRYPTO_HASH_UNKNOWN",
            assertFailsWith<KNodeException> { CryptoAlgorithmParser.normalizeDigest("blake2s") }.code
        )

        assertEquals(64, CryptoAlgorithmParser.digestBlockSize("md5"))
        assertEquals(64, CryptoAlgorithmParser.digestBlockSize("sha1"))
        assertEquals(64, CryptoAlgorithmParser.digestBlockSize("sha256"))
        assertEquals(128, CryptoAlgorithmParser.digestBlockSize("sha384"))
        assertEquals(128, CryptoAlgorithmParser.digestBlockSize("sha512"))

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
            assertEquals(name, spec.canonicalName)
            assertEquals(expected.first, spec.family)
            assertEquals(expected.second, spec.keyBytes)
            assertEquals(expected.third, spec.mode)
        }
        assertEquals(
            "ERR_CRYPTO_UNKNOWN_CIPHER",
            assertFailsWith<KNodeException> { CryptoAlgorithmParser.parseCipher("des-ede3") }.code
        )

        // PKCS#7 padding & unpadding
        val exactBlock = ByteArray(16) { it.toByte() }
        val paddedBlock = CryptoAlgorithmParser.pkcs7Pad(exactBlock, 16)
        assertEquals(32, paddedBlock.size)
        assertContentEquals(exactBlock, CryptoAlgorithmParser.pkcs7Unpad(paddedBlock, 16))

        val shortInput = byteArrayOf(1, 2, 3)
        assertContentEquals(shortInput, CryptoAlgorithmParser.pkcs7Unpad(CryptoAlgorithmParser.pkcs7Pad(shortInput, 16), 16))

        assertFailsWith<KNodeException> { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(0)) }
        assertFailsWith<KNodeException> { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(15)) }
        assertFailsWith<KNodeException> { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(16) { 0 }) }
        assertFailsWith<KNodeException> { CryptoAlgorithmParser.pkcs7Unpad(ByteArray(16) { 17 }) }
        val mismatchedPad = ByteArray(16) { 4 }.apply { this[13] = 9 }
        assertFailsWith<KNodeException> { CryptoAlgorithmParser.pkcs7Unpad(mismatchedPad) }

        // Counter increment
        val ctr = byteArrayOf(0x00, 0xFF.toByte(), 0xFF.toByte())
        CryptoAlgorithmParser.incrementCounterBe(ctr)
        assertContentEquals(byteArrayOf(0x01, 0x00, 0x00), ctr)
    }

    @Test
    fun pemDerCodecCoversRsaEcDerRoundTripsAndErrors() {
        // PEM formatting with 64-char wrapping & CRLF parsing
        val sampleDer = ByteArray(150) { i -> (i * 3).toByte() }
        val pem = PemDerCodec.formatPem("TEST KEY", sampleDer)
        val parsed = PemDerCodec.parsePem(pem.replace("\n", "\r\n"))
        assertEquals("TEST KEY", parsed.label)
        assertContentEquals(sampleDer, parsed.der)

        assertEquals(
            "ERR_CRYPTO_INVALID_KEY",
            assertFailsWith<KNodeException> { PemDerCodec.parsePem("not a pem block") }.code
        )

        // RSA SPKI & PKCS#8 DER build & extract
        val modulus = ByteArray(128) { i -> if (i == 0) 0x85.toByte() else (i + 1).toByte() }
        val exponent = byteArrayOf(0x01, 0x00, 0x01)
        val spkiDer = PemDerCodec.buildRsaSpkiDer(modulus, exponent)
        val spkiPem = PemDerCodec.formatPem("PUBLIC KEY", spkiDer)
        assertTrue(PemDerCodec.isRsaPem(spkiPem))
        val spkiComps = PemDerCodec.extractRsaPublicComponents(spkiPem)
        assertContentEquals(modulus, spkiComps.modulusBe)
        assertContentEquals(exponent, spkiComps.exponentBe)

        val p = ByteArray(64) { 0x11 }
        val q = ByteArray(64) { 0x22 }
        val d = ByteArray(128) { 0x33 }
        val dp = ByteArray(64) { 0x44 }
        val dq = ByteArray(64) { 0x55 }
        val qInv = ByteArray(64) { 0x66 }
        val pkcs8Der = PemDerCodec.buildRsaPkcs8Der(modulus, exponent, p, q, d, dp, dq, qInv)
        val pkcs8Pem = PemDerCodec.formatPem("PRIVATE KEY", pkcs8Der)
        assertTrue(PemDerCodec.isRsaPem(pkcs8Pem))
        val privComps = PemDerCodec.extractRsaPrivateComponents(pkcs8Pem)
        assertContentEquals(modulus, privComps.modulusBe)
        assertContentEquals(exponent, privComps.exponentBe)
        assertContentEquals(p, privComps.pBe)
        assertContentEquals(q, privComps.qBe)

        val pubFromPriv = PemDerCodec.extractRsaPublicComponents(pkcs8Pem)
        assertContentEquals(modulus, pubFromPriv.modulusBe)

        // Unsupported RSA PEM labels
        val certPem = PemDerCodec.formatPem("CERTIFICATE", byteArrayOf(0x30, 0x00))
        assertFalse(PemDerCodec.isRsaPem(certPem))
        assertFailsWith<KNodeException> { PemDerCodec.extractRsaPublicComponents(certPem) }
        assertFailsWith<KNodeException> { PemDerCodec.extractRsaPrivateComponents(spkiPem) }

        // EC curves P-256, P-384, P-521
        assertEquals("secp256r1", PemDerCodec.normalizeCurveName("P-256"))
        assertEquals("secp384r1", PemDerCodec.normalizeCurveName("p384"))
        assertEquals("secp521r1", PemDerCodec.normalizeCurveName("P-521"))
        assertEquals(32, PemDerCodec.curveCoordSize("p256"))
        assertEquals(48, PemDerCodec.curveCoordSize("p384"))
        assertEquals(66, PemDerCodec.curveCoordSize("p521"))
        assertEquals(
            "ERR_CRYPTO_INVALID_CURVE",
            assertFailsWith<KNodeException> { PemDerCodec.normalizeCurveName("secp128r1") }.code
        )
        assertEquals(
            "ERR_CRYPTO_INVALID_CURVE",
            assertFailsWith<KNodeException> { PemDerCodec.curveOidBytes("unknown") }.code
        )

        for ((curve, coordLen) in listOf("secp256r1" to 32, "secp384r1" to 48, "secp521r1" to 66)) {
            val x = ByteArray(coordLen) { (it + 1).toByte() }
            val y = ByteArray(coordLen) { (it + 2).toByte() }
            val dEc = ByteArray(coordLen) { (it + 3).toByte() }
            val ecPubPem = PemDerCodec.formatPem("PUBLIC KEY", PemDerCodec.buildEcSpkiDer(curve, x, y))
            val ecPrivPem = PemDerCodec.formatPem("PRIVATE KEY", PemDerCodec.buildEcPkcs8Der(curve, x, y, dEc))
            assertFalse(PemDerCodec.isRsaPem(ecPubPem))
            assertFalse(PemDerCodec.isRsaPem(ecPrivPem))

            val pubExtracted = PemDerCodec.extractEcComponents(ecPubPem)
            assertEquals(curve, pubExtracted.curveName)
            assertContentEquals(x, pubExtracted.xBe)
            assertContentEquals(y, pubExtracted.yBe)

            val privExtracted = PemDerCodec.extractEcComponents(ecPrivPem)
            assertEquals(curve, privExtracted.curveName)
            assertContentEquals(x, privExtracted.xBe)
            assertContentEquals(y, privExtracted.yBe)
            assertContentEquals(dEc, privExtracted.dBe)
        }

        // Invalid EC PEM label and truncated DER
        assertFailsWith<KNodeException> { PemDerCodec.extractEcComponents(certPem) }
        val truncatedPem = PemDerCodec.formatPem("PUBLIC KEY", ByteArray(0))
        assertFailsWith<KNodeException> { PemDerCodec.extractRsaPublicComponents(truncatedPem) }

        // ECDSA P1363 <-> DER round-trip including high MSB bit (0x80)
        val rSig = ByteArray(32) { 0x80.toByte() }
        val sSig = ByteArray(32) { 0x05 }
        val p1363 = rSig + sSig
        val derSig = PemDerCodec.ecdsaP1363ToDer(p1363)
        assertContentEquals(p1363, PemDerCodec.ecdsaDerToP1363(derSig, 32))

        // padLeft branches
        assertContentEquals(byteArrayOf(0, 0, 1, 2), PemDerCodec.padLeft(byteArrayOf(1, 2), 4))
        assertContentEquals(byteArrayOf(3, 4), PemDerCodec.padLeft(byteArrayOf(1, 2, 3, 4), 2))
    }

    @Test
    fun hashesHmacsCiphersKdfsRngAndAsymmetricErrorPaths() {
        try {
            KNodeCrypto.getHashes()
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.CRYPTO, err.moduleId)
            return
        }

        // Supported hashes & ciphers lists
        val hashes = KNodeCrypto.getHashes()
        assertTrue(hashes.containsAll(listOf("md5", "sha1", "sha256", "sha384", "sha512")))
        val ciphers = KNodeCrypto.getCiphers()
        assertTrue(ciphers.containsAll(listOf("aes-128-cbc", "aes-256-gcm", "aes-128-ecb")))

        // Known vectors for md5, sha1, sha384, sha512 for "abc"
        assertEquals("900150983cd24fb0d6963f7d28e17f72", KNodeCrypto.createHash("md5").update("abc").digest(KNodeBufferEncoding.HEX))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", KNodeCrypto.createHash("sha1").update("abc").digest(KNodeBufferEncoding.HEX))
        assertEquals(
            "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
            KNodeCrypto.createHash("sha384").update("abc").digest(KNodeBufferEncoding.HEX)
        )
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            KNodeCrypto.createHash("sha512").update("abc").digest(KNodeBufferEncoding.HEX)
        )

        // Finalized hash & hmac errors
        val finalizedHash = KNodeCrypto.createHash("sha256").update("x")
        finalizedHash.digest()
        assertEquals("ERR_CRYPTO_HASH_FINALIZED", assertFailsWith<KNodeException> { finalizedHash.update("y") }.code)
        assertEquals("ERR_CRYPTO_HASH_FINALIZED", assertFailsWith<KNodeException> { finalizedHash.digest() }.code)
        assertEquals("ERR_CRYPTO_HASH_FINALIZED", assertFailsWith<KNodeException> { finalizedHash.copy() }.code)

        val hmac = KNodeCrypto.createHmac("sha1", KNodeBuffer.EMPTY).update("data")
        assertEquals(20, hmac.digest().length)
        assertEquals("ERR_CRYPTO_HASH_FINALIZED", assertFailsWith<KNodeException> { hmac.update("more") }.code)
        assertEquals("ERR_CRYPTO_HASH_FINALIZED", assertFailsWith<KNodeException> { hmac.digest() }.code)

        // AES-256-CBC with setAutoPadding(false) on exact 16-byte block & invalid block error
        val key32 = KNodeCrypto.randomBytes(32)
        val iv16 = KNodeCrypto.randomBytes(16)
        val exact16 = KNodeBuffer.from("0123456789ABCDEF")
        val cbcNoPad = KNodeCrypto.createCipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
        val cbcCt = KNodeBuffer.concat(listOf(cbcNoPad.update(exact16), cbcNoPad.final()))
        assertEquals(16, cbcCt.length)
        val decNoPad = KNodeCrypto.createDecipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
        assertEquals("0123456789ABCDEF", KNodeBuffer.concat(listOf(decNoPad.update(cbcCt), decNoPad.final())).toString())

        val badNoPad = KNodeCrypto.createCipheriv("aes-256-cbc", key32, iv16).setAutoPadding(false)
        assertFailsWith<KNodeException> {
            badNoPad.update(KNodeBuffer.from("short"))
            badNoPad.final()
        }

        // AES-192-ECB round-trip
        val key24 = KNodeCrypto.randomBytes(24)
        val ecbEnc = KNodeCrypto.createCipheriv("aes-192-ecb", key24, KNodeBuffer.EMPTY)
        val ecbCt = KNodeBuffer.concat(listOf(ecbEnc.update(KNodeBuffer.from("ECB payload!")), ecbEnc.final()))
        val ecbDec = KNodeCrypto.createDecipheriv("aes-192-ecb", key24, KNodeBuffer.EMPTY)
        assertEquals("ECB payload!", KNodeBuffer.concat(listOf(ecbDec.update(ecbCt), ecbDec.final())).toString())

        // Invalid key length & cipher state errors
        assertEquals(
            "ERR_CRYPTO_INVALID_KEYLEN",
            assertFailsWith<KNodeException> {
                KNodeCrypto.createCipheriv("aes-256-gcm", KNodeBuffer.alloc(16), KNodeBuffer.alloc(12))
            }.code
        )
        val gcmEnc = KNodeCrypto.createCipheriv("aes-128-gcm", KNodeCrypto.randomBytes(16), KNodeCrypto.randomBytes(12), authTagLength = 12)
        assertEquals("ERR_CRYPTO_INVALID_STATE", assertFailsWith<KNodeException> { gcmEnc.getAuthTag() }.code)
        gcmEnc.update(KNodeBuffer.from("data"))
        val ct12 = gcmEnc.final()
        val tag12 = gcmEnc.getAuthTag()
        assertEquals(12, tag12.length)
        assertEquals("ERR_CRYPTO_INVALID_STATE", assertFailsWith<KNodeException> { gcmEnc.update(KNodeBuffer.from("x")) }.code)
        assertEquals("ERR_CRYPTO_INVALID_STATE", assertFailsWith<KNodeException> { gcmEnc.final() }.code)

        // Decipher missing authTag throws
        val missingTagDec = KNodeCrypto.createDecipheriv("aes-128-gcm", KNodeCrypto.randomBytes(16), KNodeCrypto.randomBytes(12), authTagLength = 12)
        missingTagDec.update(ct12)
        assertFailsWith<KNodeException> { missingTagDec.final() }

        // RNG bounds & edge cases
        assertEquals(0, KNodeCrypto.randomBytes(0).length)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> { KNodeCrypto.randomBytes(-1) }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> { KNodeCrypto.randomInt(5, 5) }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> { KNodeCrypto.randomInt(10, 5) }.code)

        // timingSafeEqual length mismatch
        assertEquals(
            "ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH",
            assertFailsWith<KNodeException> { KNodeCrypto.timingSafeEqual(KNodeBuffer.from("ab"), KNodeBuffer.from("abc")) }.code
        )

        // KDF edge cases & errors
        assertEquals(0, KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, 0, "sha256").length)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 0, 16, "sha256")
        }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            KNodeCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, -1, "sha256")
        }.code)
        // Non-ASCII password + empty salt exercises byte-level PBKDF2 fallback
        val nonAsciiPbkdf = KNodeCrypto.pbkdf2Sync(KNodeBuffer.from(byteArrayOf(0xFF.toByte(), 0x80.toByte())), KNodeBuffer.EMPTY, 2, 48, "sha256")
        assertEquals(48, nonAsciiPbkdf.length)

        assertEquals(0, KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 0).length)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), -1)
        }.code)
        assertEquals("ERR_CRYPTO_SCRYPT_INVALID_PARAMETER", assertFailsWith<KNodeException> {
            KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 16, KNodeScryptOptions(cost = 3))
        }.code)
        assertEquals("ERR_CRYPTO_SCRYPT_INVALID_PARAMETER", assertFailsWith<KNodeException> {
            KNodeCrypto.scryptSync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 16, KNodeScryptOptions(cost = 16384, blockSize = 8, parallelization = 1, maxmem = 1024))
        }.code)

        assertEquals(0, KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, 0).length)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, -1)
        }.code)
        assertEquals("ERR_CRYPTO_INVALID_KEYLEN", assertFailsWith<KNodeException> {
            KNodeCrypto.hkdfSync("sha256", KNodeBuffer.from("ikm"), KNodeBuffer.EMPTY, KNodeBuffer.EMPTY, 255 * 32 + 1)
        }.code)

        // Async randomBytesAsync, pbkdf2, scrypt, hkdf, webcrypto.digest, Ed25519 keypair + sign/verify
        val loop = KNodeEventLoop.current()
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
        assertNull(asyncErr)
        assertEquals(0, randAsyncZero?.length)
        assertEquals(16, randAsync16?.length)
        assertEquals("ERR_OUT_OF_RANGE", (randNegErr as? KNodeException)?.code)
        assertEquals(16, pbkdfAsync?.length)
        assertEquals(16, scryptAsync?.length)
        assertEquals(32, hkdfAsync?.length)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", webDigest?.toString(KNodeBufferEncoding.HEX))
        assertEquals("ERR_CRYPTO_INVALID_KEYTYPE", (badKeyTypeErr as? KNodeException)?.code)

        val ed = edPair!!
        val msg = KNodeBuffer.from("ed25519 signed message")
        val edSig = KNodeCrypto.sign(null, msg, ed.privateKeyPem)
        assertTrue(KNodeCrypto.verify(null, msg, ed.publicKeyPem, edSig))
        assertFalse(KNodeCrypto.verify(null, KNodeBuffer.from("altered"), ed.publicKeyPem, edSig))
        assertEquals(36, KNodeCrypto.webcrypto.randomUUID().length)
    }
}
