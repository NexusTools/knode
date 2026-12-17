package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import javax.crypto.Cipher

private inline fun captureJvmCryptoCode(block: () -> Unit): String? {
    return try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }
}

@JestSuite("JvmCryptoExtended")
val jvmCryptoExtendedSuite = jestSuite("JvmCryptoExtended") {
    describe("JvmCryptoExtended") {
        it("jvmBackendCoversChaCha20Poly1305AllAesModesAndKeyFormats") {
            val module = KNodeCrypto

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
                expect(tag.length).toBe(16)

                val dec = module.createDecipheriv("chacha20-poly1305", key, iv)
                dec.setAAD(aad)
                dec.setAuthTag(tag)
                expect(KNodeBuffer.concat(listOf(dec.update(ct), dec.final())).toString()).toBe("chacha secret")

                val badTag = KNodeBuffer.from(tag.toByteArray().apply { this[0] = (this[0].toInt() xor 1).toByte() })
                val badDec = module.createDecipheriv("chacha20-poly1305", key, iv)
                badDec.setAAD(aad)
                badDec.setAuthTag(badTag)
                badDec.update(ct)
                expect(captureJvmCryptoCode { badDec.final() }).toBe("ERR_OSSL_BAD_DECRYPT")
            }

            // Cipher state errors on JvmCipherEngine
            val cbcEnc = module.createCipheriv("aes-128-cbc", module.randomBytes(16), module.randomBytes(16))
            cbcEnc.update(KNodeBuffer.from("hello"))
            expect(captureJvmCryptoCode { cbcEnc.setAAD(KNodeBuffer.from("aad")) }).toBe("ERR_CRYPTO_INVALID_STATE")
            cbcEnc.final()
            expect(captureJvmCryptoCode { cbcEnc.getAuthTag() }).toBe("ERR_CRYPTO_INVALID_STATE")

            // Unsupported PBKDF2 digest
            expect(
                captureJvmCryptoCode {
                    PlatformCrypto.pbkdf2Sync(KNodeBuffer.from("p"), KNodeBuffer.from("s"), 1, 16, "md5")
                }
            ).toBe("ERR_CRYPTO_INVALID_DIGEST")

            // EC P-384 and P-521 keypairs + sign/verify
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var p384: KNodeCryptoKeyPair? = null
            var p521: KNodeCryptoKeyPair? = null
            var rsa: KNodeCryptoKeyPair? = null
            try {
                loop.withCurrent {
                    module.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "secp384r1")).then { p384 = it }
                    module.generateKeyPair("ec", KNodeKeyPairOptions(namedCurve = "secp521r1")).then { p521 = it }
                    module.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).then { rsa = it }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }

            val resolvedP384 = checkNotNull(p384)
            val resolvedP521 = checkNotNull(p521)
            val resolvedRsa = checkNotNull(rsa)

            val msg = KNodeBuffer.from("jvm-crypto-payload")
            val sig384 = module.sign("sha384", msg, resolvedP384.privateKeyPem)
            expect(module.verify("sha384", msg, resolvedP384.publicKeyPem, sig384)).toBe(true)
            expect(module.verify("sha384", msg, resolvedP384.publicKeyPem, KNodeBuffer.from("corrupt-der"))).toBe(false)

            val sig521 = module.sign("sha512", msg, resolvedP521.privateKeyPem)
            expect(module.verify("sha512", msg, resolvedP521.publicKeyPem, sig521)).toBe(true)

            // RSA PKCS#1 ("RSA PUBLIC KEY" & "RSA PRIVATE KEY") loading, sign, & verification
            val rsaPubComps = PemDerCodec.extractRsaPublicComponents(resolvedRsa.publicKeyPem)
            val rsaPrivComps = PemDerCodec.extractRsaPrivateComponents(resolvedRsa.privateKeyPem)
            expect(rsaPrivComps.modulusBe.contentEquals(rsaPubComps.modulusBe)).toBe(true)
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
            expect(pkcs8Comps.modulusBe.isNotEmpty()).toBe(true)
            // Test RSA PUBLIC KEY (PKCS#1) via KeyFactory + verify
            val rsaPublicKey = kf.generatePublic(java.security.spec.X509EncodedKeySpec(PemDerCodec.parsePem(resolvedRsa.publicKeyPem).der))
            val pkcs1PubKeySpec = kf.getKeySpec(rsaPublicKey, java.security.spec.RSAPublicKeySpec::class.java)
            expect(pkcs1PubKeySpec.modulus.bitLength()).toBeGreaterThanOrEqual(2048)

            val rsaSig = module.sign("sha256", msg, resolvedRsa.privateKeyPem)
            expect(module.verify("sha256", msg, resolvedRsa.publicKeyPem, rsaSig)).toBe(true)

            // Invalid IV length fails on cipher initialization
            expect {
                val badIvCipher = module.createCipheriv("aes-128-cbc", module.randomBytes(16), KNodeBuffer.alloc(4))
                badIvCipher.update(KNodeBuffer.from("hello"))
                badIvCipher.final()
            }.toThrow(Throwable::class)

            // Unsupported PEM format errors
            val badPem = PemDerCodec.formatPem("CERTIFICATE", byteArrayOf(0x30, 0x00))
            expect(captureJvmCryptoCode { module.sign("sha256", msg, badPem) }).toBe("ERR_CRYPTO_INVALID_KEY")
            expect(captureJvmCryptoCode { module.verify("sha256", msg, badPem, rsaSig) }).toBe("ERR_CRYPTO_INVALID_KEY")

            // Non-ASCII PBKDF2 password fallback & empty salt fallback, Hash.copy(), Hash/Hmac encoding overloads, and PKCS#1 RSA sign/verify
            val nonAsciiPbkdf2 = PlatformCrypto.pbkdf2Sync(
                KNodeBuffer.from("pässwörd-🔑"),
                KNodeBuffer.EMPTY,
                2,
                32,
                "sha256"
            )
            expect(nonAsciiPbkdf2.length).toBe(32)
            expect(module.pbkdf2Sync(KNodeBuffer.from("pässwörd-🔑"), KNodeBuffer.EMPTY, 2, 32, "sha256").toByteArray().contentEquals(nonAsciiPbkdf2.toByteArray())).toBe(true)

            val h1 = module.createHash("sha256")
            h1.update("part1", com.nexustools.knode.buffer.KNodeBufferEncoding.UTF8)
            val h2 = h1.copy()
            h1.update(KNodeBuffer.from("-A"))
            h2.update(KNodeBuffer.from("-B"))
            expect(h1.digest(com.nexustools.knode.buffer.KNodeBufferEncoding.HEX) != h2.digest(com.nexustools.knode.buffer.KNodeBufferEncoding.HEX)).toBe(true)

            val hm = module.createHmac("sha256", KNodeBuffer.from("hmac-secret"))
            hm.update("payload", com.nexustools.knode.buffer.KNodeBufferEncoding.UTF8)
            val hmacHex = hm.digest(com.nexustools.knode.buffer.KNodeBufferEncoding.HEX)
            expect(hmacHex.length).toBe(64)

            // RSA PKCS#1 "RSA PRIVATE KEY" and "RSA PUBLIC KEY" PEMs extracted cleanly from SPKI/PKCS#8 DER
            fun derBounds(data: ByteArray, offset: Int): Pair<Int, Int> {
                val lenByte = data[offset + 1].toInt() and 0xFF
                val start: Int
                val len: Int
                if (lenByte < 0x80) {
                    len = lenByte
                    start = offset + 2
                } else {
                    val count = lenByte and 0x7F
                    var acc = 0
                    for (i in 0 until count) {
                        acc = (acc shl 8) or (data[offset + 2 + i].toInt() and 0xFF)
                    }
                    len = acc
                    start = offset + 2 + count
                }
                return start to (start + len)
            }
            val spkiDer = PemDerCodec.parsePem(resolvedRsa.publicKeyPem).der
            val (spkiStart, _) = derBounds(spkiDer, 0)
            val (_, algEnd) = derBounds(spkiDer, spkiStart)
            val (bitStart, bitEnd) = derBounds(spkiDer, algEnd)
            val pkcs1PubDer = spkiDer.copyOfRange(bitStart + 1, bitEnd)
            val pkcs1PubPem = PemDerCodec.formatPem("RSA PUBLIC KEY", pkcs1PubDer)

            val (p8Start, _) = derBounds(pkcs8Bytes, 0)
            val (_, verEnd) = derBounds(pkcs8Bytes, p8Start)
            val (_, privAlgEnd) = derBounds(pkcs8Bytes, verEnd)
            val (octStart, octEnd) = derBounds(pkcs8Bytes, privAlgEnd)
            val pkcs1PrivDer = pkcs8Bytes.copyOfRange(octStart, octEnd)
            val pkcs1PrivPem = PemDerCodec.formatPem("RSA PRIVATE KEY", pkcs1PrivDer)

            val pkcs1Sig = module.sign("sha256", msg, pkcs1PrivPem)
            expect(module.verify("sha256", msg, pkcs1PubPem, pkcs1Sig)).toBe(true)
        }
    }
}
