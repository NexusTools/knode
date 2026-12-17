package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("Ed25519Codec")
val ed25519CodecSuite = jestSuite("Ed25519Codec") {
    describe("Ed25519Codec") {
        it("generatesSignsVerifiesAndRejectsInvalidEd25519Inputs") {
            val sha512Available = try {
                KNodeCrypto.createHash("sha512").update(KNodeBuffer.EMPTY).digest()
                true
            } catch (_: KNodeException) {
                false
            }
            if (!sha512Available) return@it

            val sha512: (ByteArray) -> ByteArray = { input ->
                KNodeCrypto.createHash("sha512").update(KNodeBuffer.wrap(input)).digest().toByteArray()
            }

            // Invalid seed size throws IllegalArgumentException
            expect {
                Ed25519Codec.generateKeyPairPem(ByteArray(16), sha512)
            }.toThrow(IllegalArgumentException::class)

            val seed1 = ByteArray(32) { i -> ((i * 17 + 5) and 0xFF).toByte() }
            val (pubPem1, privPem1) = Ed25519Codec.generateKeyPairPem(seed1, sha512)
            expect(Ed25519Codec.isEd25519Pem(pubPem1)).toBe(true)
            expect(Ed25519Codec.isEd25519Pem(privPem1)).toBe(true)

            // Non-Ed25519 PEM checks
            val rsaLabelPem = PemDerCodec.formatPem("RSA PRIVATE KEY", byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x00))
            expect(Ed25519Codec.isEd25519Pem(rsaLabelPem)).toBe(false)
            val otherOidPub = PemDerCodec.formatPem("PUBLIC KEY", byteArrayOf(0x30, 0x05, 0x06, 0x03, 0x01, 0x02, 0x03))
            expect(Ed25519Codec.isEd25519Pem(otherOidPub)).toBe(false)

            // Sign and verify across empty, 1-byte, and multi-block messages
            val messages = listOf(
                ByteArray(0),
                byteArrayOf(0x72),
                ByteArray(200) { i -> ((i * 31 + 11) and 0xFF).toByte() }
            )
            for (msg in messages) {
                val sig = Ed25519Codec.signPem(msg, privPem1, sha512)
                expect(sig.size).toBe(64)
                expect(Ed25519Codec.verifyPem(msg, pubPem1, sig, sha512)).toBe(true)

                // Cross-verify against platform KNodeCrypto.sign/verify
                val nativeSig = KNodeCrypto.sign(null, KNodeBuffer.wrap(msg), privPem1)
                expect(Ed25519Codec.verifyPem(msg, pubPem1, nativeSig.toByteArray(), sha512)).toBe(true)
                expect(KNodeCrypto.verify(null, KNodeBuffer.wrap(msg), pubPem1, KNodeBuffer.wrap(sig))).toBe(true)

                // Tampered message fails verification
                val tamperedMsg = msg + byteArrayOf(0x01)
                expect(Ed25519Codec.verifyPem(tamperedMsg, pubPem1, sig, sha512)).toBe(false)
            }

            val baseMsg = "ed25519-edge-cases".encodeToByteArray()
            val validSig = Ed25519Codec.signPem(baseMsg, privPem1, sha512)

            // Invalid signature length
            expect(Ed25519Codec.verifyPem(baseMsg, pubPem1, validSig.copyOf(63), sha512)).toBe(false)

            // Non-canonical S >= L (all 0xFF bytes in s[32..63])
            val nonCanonicalSig = validSig.copyOf().apply {
                for (i in 32 until 64) this[i] = 0xFF.toByte()
            }
            expect(Ed25519Codec.verifyPem(baseMsg, pubPem1, nonCanonicalSig, sha512)).toBe(false)

            // Equal to L (isCanonicalScalarLE returns false when s == L)
            val lBytes = intArrayOf(
                0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58,
                0xd6, 0x9c, 0xf7, 0xa2, 0xde, 0xf9, 0xde, 0x14,
                0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0x10
            )
            val equalLSig = validSig.copyOf().apply {
                for (i in 0 until 32) this[32 + i] = lBytes[i].toByte()
            }
            expect(Ed25519Codec.verifyPem(baseMsg, pubPem1, equalLSig, sha512)).toBe(false)

            // Corrupted R point triggers unpackPoint failure or point check failure
            var sawInvalidPoint = false
            for (y0 in 0..16) {
                val badRSig = validSig.copyOf()
                badRSig[0] = y0.toByte()
                for (k in 1 until 32) badRSig[k] = 0
                if (!Ed25519Codec.verifyPem(baseMsg, pubPem1, badRSig, sha512)) {
                    sawInvalidPoint = true
                }
            }
            expect(sawInvalidPoint).toBe(true)

            // Bit-flipped valid signature
            val flippedSig = validSig.copyOf().apply { this[10] = (this[10].toInt() xor 0x04).toByte() }
            expect(Ed25519Codec.verifyPem(baseMsg, pubPem1, flippedSig, sha512)).toBe(false)

            // Invalid public keys during verifyPem
            expect(Ed25519Codec.verifyPem(baseMsg, "not-a-pem", validSig, sha512)).toBe(false)
            expect(Ed25519Codec.verifyPem(baseMsg, privPem1, validSig, sha512)).toBe(false)
            expect(Ed25519Codec.verifyPem(baseMsg, otherOidPub, validSig, sha512)).toBe(false)
            val badPointPub = PemDerCodec.formatPem(
                "PUBLIC KEY",
                byteArrayOf(0x30, 0x2A, 0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x03, 0x21, 0x00) +
                    ByteArray(32).apply { this[0] = 5 }
            )
            expect(Ed25519Codec.verifyPem(baseMsg, badPointPub, validSig, sha512)).toBe(false)

            // Private key decoding: fallback tail >= 32 bytes without 0x04 0x20 header, plus invalid/truncated keys
            val fallbackPrivDer = byteArrayOf(0x30, 0x2C, 0x06, 0x03, 0x2B, 0x65, 0x70) + seed1
            val fallbackPrivPem = PemDerCodec.formatPem("PRIVATE KEY", fallbackPrivDer)
            val fallbackSig = Ed25519Codec.signPem(baseMsg, fallbackPrivPem, sha512)
            expect(Ed25519Codec.verifyPem(baseMsg, pubPem1, fallbackSig, sha512)).toBe(true)

            var badPrivCode: String? = null
            try {
                Ed25519Codec.signPem(baseMsg, pubPem1, sha512)
            } catch (err: KNodeException) {
                badPrivCode = err.code
            }
            expect(badPrivCode).toBe("ERR_CRYPTO_INVALID_KEY")

            val truncatedPrivPem = PemDerCodec.formatPem("PRIVATE KEY", byteArrayOf(0x06, 0x03, 0x2B, 0x65, 0x70, 1, 2))
            var truncCode: String? = null
            try {
                Ed25519Codec.signPem(baseMsg, truncatedPrivPem, sha512)
            } catch (err: KNodeException) {
                truncCode = err.code
            }
            expect(truncCode).toBe("ERR_CRYPTO_INVALID_KEY")
        }
    }
}
