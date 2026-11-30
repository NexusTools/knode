package com.nexustools.knode.modules.crypto

import com.nexustools.knode.exception.KNodeException

/**
 * Pure Kotlin RFC 8032 Ed25519 key generation, PKCS#8 / SPKI DER encoding/decoding,
 * signing, and signature verification backed by any caller-supplied SHA-512 primitive.
 */
internal object Ed25519Codec {
    private val SPKI_PREFIX = byteArrayOf(
        0x30, 0x2A,
        0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70,
        0x03, 0x21, 0x00
    )

    private val PKCS8_PREFIX = byteArrayOf(
        0x30, 0x2E,
        0x02, 0x01, 0x00,
        0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70,
        0x04, 0x22, 0x04, 0x20
    )

    private val ED25519_OID_BYTES = byteArrayOf(0x06, 0x03, 0x2B, 0x65, 0x70)

    private val D = longArrayOf(
        0x78a3L, 0x1359L, 0x4dcaL, 0x75ebL, 0xd8abL, 0x4141L, 0x0a4dL, 0x0070L,
        0xe898L, 0x7779L, 0x4079L, 0x8cc7L, 0xfe73L, 0x2b6fL, 0x6ceeL, 0x5203L
    )
    private val D2 = longArrayOf(
        0xf159L, 0x26b2L, 0x9b94L, 0xebd6L, 0xb156L, 0x8283L, 0x149aL, 0x00e0L,
        0xd130L, 0xeef3L, 0x80f2L, 0x198eL, 0xfce7L, 0x56dfL, 0xd9dcL, 0x2406L
    )
    private val BX = longArrayOf(
        0xd51aL, 0x8f25L, 0x2d60L, 0xc956L, 0xa7b2L, 0x9525L, 0xc760L, 0x692cL,
        0xdc5cL, 0xfdd6L, 0xe231L, 0xc0a4L, 0x53feL, 0xcd6eL, 0x36d3L, 0x2169L
    )
    private val BY = longArrayOf(
        0x6658L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L,
        0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L, 0x6666L
    )
    private val SQRT_M1 = longArrayOf(
        0xa0b0L, 0x4a0eL, 0x1b27L, 0xc4eeL, 0xe478L, 0xad2fL, 0x1806L, 0x2f43L,
        0xd7a7L, 0x3dfbL, 0x0099L, 0x2b4dL, 0xdf0bL, 0x4fc1L, 0x2480L, 0x2b83L
    )
    private val GF0 = LongArray(16)
    private val GF1 = LongArray(16).apply { this[0] = 1L }
    private val L = intArrayOf(
        0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58,
        0xd6, 0x9c, 0xf7, 0xa2, 0xde, 0xf9, 0xde, 0x14,
        0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0x10
    )

    fun isEd25519Pem(pem: String): Boolean {
        val block = PemDerCodec.parsePem(pem)
        if (block.label != "PUBLIC KEY" && block.label != "PRIVATE KEY") return false
        return containsSubarray(block.der, ED25519_OID_BYTES)
    }

    fun generateKeyPairPem(
        randomSeed: ByteArray,
        sha512: (ByteArray) -> ByteArray
    ): Pair<String, String> {
        require(randomSeed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val h = sha512(randomSeed)
        clampScalar(h)
        val pubPt = scalarBase(h)
        val pubBytes = packPoint(pubPt)
        val spkiDer = SPKI_PREFIX + pubBytes
        val pkcs8Der = PKCS8_PREFIX + randomSeed
        return PemDerCodec.formatPem("PUBLIC KEY", spkiDer) to
            PemDerCodec.formatPem("PRIVATE KEY", pkcs8Der)
    }

    fun signPem(
        message: ByteArray,
        privateKeyPem: String,
        sha512: (ByteArray) -> ByteArray
    ): ByteArray {
        val seed = extractPrivateSeed(privateKeyPem)
        val h = sha512(seed)
        clampScalar(h)
        val pubBytes = packPoint(scalarBase(h))

        val rInput = ByteArray(32 + message.size)
        h.copyInto(rInput, 0, 32, 64)
        message.copyInto(rInput, 32)
        val rReduced = reduceScalar(sha512(rInput))

        val rPt = scalarBase(rReduced)
        val rBytes = packPoint(rPt)

        val kInput = ByteArray(64 + message.size)
        rBytes.copyInto(kInput, 0)
        pubBytes.copyInto(kInput, 32)
        message.copyInto(kInput, 64)
        val kReduced = reduceScalar(sha512(kInput))

        val x = LongArray(64)
        for (i in 0 until 32) {
            x[i] = (rReduced[i].toInt() and 0xFF).toLong()
        }
        for (i in 0 until 32) {
            val ki = (kReduced[i].toInt() and 0xFF).toLong()
            for (j in 0 until 32) {
                x[i + j] += ki * (h[j].toInt() and 0xFF).toLong()
            }
        }
        val sBytes = modL(x)

        val sig = ByteArray(64)
        rBytes.copyInto(sig, 0, 0, 32)
        sBytes.copyInto(sig, 32, 0, 32)
        return sig
    }

    fun verifyPem(
        message: ByteArray,
        publicKeyPem: String,
        signature: ByteArray,
        sha512: (ByteArray) -> ByteArray
    ): Boolean {
        if (signature.size != 64) return false
        val pubBytes = extractPublicKeyBytes(publicKeyPem) ?: return false
        if (!isCanonicalScalarLE(signature, 32)) return false
        val aPt = unpackPoint(pubBytes) ?: return false
        val rCheckPt = unpackPoint(signature.copyOfRange(0, 32)) ?: return false

        val kInput = ByteArray(64 + message.size)
        signature.copyInto(kInput, 0, 0, 32)
        pubBytes.copyInto(kInput, 32)
        message.copyInto(kInput, 64)
        val kReduced = reduceScalar(sha512(kInput))

        val sBytes = signature.copyOfRange(32, 64)
        val lhs = packPoint(scalarBase(sBytes))
        val kA = scalarMult(aPt, kReduced)
        val rhsPt = Array(4) { LongArray(16) }
        addPoints(rhsPt, rCheckPt, kA)
        val rhs = packPoint(rhsPt)

        var diff = 0
        for (i in 0 until 32) {
            diff = diff or ((lhs[i].toInt() xor rhs[i].toInt()) and 0xFF)
        }
        return diff == 0
    }

    private fun extractPrivateSeed(pem: String): ByteArray {
        val block = PemDerCodec.parsePem(pem)
        val der = block.der
        if (block.label != "PRIVATE KEY" || !containsSubarray(der, ED25519_OID_BYTES)) {
            throw KNodeException("Invalid Ed25519 private key", code = "ERR_CRYPTO_INVALID_KEY")
        }
        // RFC 8410 OneAsymmetricKey: OCTET STRING wrapping OCTET STRING(32) at tail
        if (der.size >= 34 && der[der.size - 34] == 0x04.toByte() && der[der.size - 33] == 0x20.toByte()) {
            return der.copyOfRange(der.size - 32, der.size)
        }
        if (der.size >= 32) {
            return der.copyOfRange(der.size - 32, der.size)
        }
        throw KNodeException("Truncated Ed25519 private key", code = "ERR_CRYPTO_INVALID_KEY")
    }

    private fun extractPublicKeyBytes(pem: String): ByteArray? {
        val block = try {
            PemDerCodec.parsePem(pem)
        } catch (_: KNodeException) {
            return null
        }
        val der = block.der
        if (block.label != "PUBLIC KEY" || !containsSubarray(der, ED25519_OID_BYTES) || der.size < 32) {
            return null
        }
        return der.copyOfRange(der.size - 32, der.size)
    }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        for (i in 0..haystack.size - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private fun clampScalar(h: ByteArray) {
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = ((h[31].toInt() and 127) or 64).toByte()
    }

    private fun isCanonicalScalarLE(buf: ByteArray, offset: Int): Boolean {
        for (i in 31 downTo 0) {
            val s = buf[offset + i].toInt() and 0xFF
            val l = L[i]
            if (s < l) return true
            if (s > l) return false
        }
        return false
    }

    private fun reduceScalar(hash64: ByteArray): ByteArray {
        val x = LongArray(64)
        for (i in 0 until 64) {
            x[i] = (hash64[i].toInt() and 0xFF).toLong()
        }
        return modL(x).copyOfRange(0, 32)
    }

    private fun modL(x: LongArray): ByteArray {
        for (i in 63 downTo 32) {
            var carry = 0L
            for (j in i - 32 until i - 12) {
                x[j] += carry - 16L * x[i] * L[j - (i - 32)]
                carry = (x[j] + 128L) shr 8
                x[j] -= carry shl 8
            }
            x[i - 12] += carry
            x[i] = 0L
        }
        var carry = 0L
        for (j in 0 until 32) {
            x[j] += carry - (x[31] shr 4) * L[j]
            carry = x[j] shr 8
            x[j] = x[j] and 255L
        }
        for (j in 0 until 32) {
            x[j] -= carry * L[j]
        }
        val r = ByteArray(32)
        for (i in 0 until 32) {
            x[i + 1] += x[i] shr 8
            r[i] = (x[i] and 255L).toByte()
        }
        return r
    }

    private fun unpack25519(o: LongArray, n: ByteArray) {
        for (i in 0 until 16) {
            o[i] = ((n[2 * i].toInt() and 0xFF) + ((n[2 * i + 1].toInt() and 0xFF) shl 8)).toLong()
        }
        o[15] = o[15] and 0x7fffL
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) {
                o[i + 1] += c - 1L
            } else {
                o[0] += (c - 1L) * 38L
            }
            o[i] -= c shl 16
        }
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Int) {
        val c = ((b - 1) and -1).inv().toLong()
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun pack25519(o: ByteArray, n: LongArray) {
        val m = LongArray(16)
        val t = n.copyOf()
        car25519(t)
        car25519(t)
        car25519(t)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffedL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffffL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xffffL
            }
            m[15] = t[15] - 0x7fffL - ((m[14] shr 16) and 1L)
            val b = ((m[15] shr 16) and 1L).toInt()
            m[14] = m[14] and 0xffffL
            sel25519(t, m, 1 - b)
        }
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xffL).toByte()
            o[2 * i + 1] = ((t[i] shr 8) and 0xffL).toByte()
        }
    }

    private fun A(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun Z(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun M(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            val ai = a[i]
            for (j in 0 until 16) {
                t[i + j] += ai * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38L * t[i + 16]
        }
        for (i in 0 until 16) {
            o[i] = t[i]
        }
        car25519(o)
        car25519(o)
    }

    private fun S(o: LongArray, a: LongArray) {
        M(o, a, a)
    }

    private fun inv25519(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 253 downTo 0) {
            S(c, c)
            if (a != 2 && a != 4) M(c, c, i)
        }
        c.copyInto(o)
    }

    private fun pow2523(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 250 downTo 0) {
            S(c, c)
            if (a != 1) M(c, c, i)
        }
        c.copyInto(o)
    }

    private fun set25519(r: LongArray, a: LongArray) {
        a.copyInto(r)
    }

    private fun cswapPoints(p: Array<LongArray>, q: Array<LongArray>, b: Int) {
        for (i in 0 until 4) sel25519(p[i], q[i], b)
    }

    private fun addPoints(out: Array<LongArray>, p: Array<LongArray>, q: Array<LongArray>) {
        val a = LongArray(16)
        val b = LongArray(16)
        val c = LongArray(16)
        val d = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)
        val g = LongArray(16)
        val h = LongArray(16)
        val t = LongArray(16)

        Z(a, p[1], p[0])
        Z(t, q[1], q[0])
        M(a, a, t)
        A(b, p[0], p[1])
        A(t, q[0], q[1])
        M(b, b, t)
        M(c, p[3], q[3])
        M(c, c, D2)
        M(d, p[2], q[2])
        A(d, d, d)
        Z(e, b, a)
        Z(f, d, c)
        A(g, d, c)
        A(h, b, a)

        M(out[0], e, f)
        M(out[1], h, g)
        M(out[2], g, f)
        M(out[3], e, h)
    }

    private fun scalarMult(q: Array<LongArray>, s: ByteArray): Array<LongArray> {
        val p = Array(4) { LongArray(16) }
        val r = Array(4) { i -> q[i].copyOf() }
        set25519(p[0], GF0)
        set25519(p[1], GF1)
        set25519(p[2], GF1)
        set25519(p[3], GF0)
        for (i in 255 downTo 0) {
            val b = ((s[i ushr 3].toInt() ushr (i and 7)) and 1)
            cswapPoints(p, r, b)
            addPoints(r, r, p)
            addPoints(p, p, p)
            cswapPoints(p, r, b)
        }
        return p
    }

    private fun scalarBase(s: ByteArray): Array<LongArray> {
        val q = Array(4) { LongArray(16) }
        set25519(q[0], BX)
        set25519(q[1], BY)
        set25519(q[2], GF1)
        M(q[3], BX, BY)
        return scalarMult(q, s)
    }

    private fun packPoint(p: Array<LongArray>): ByteArray {
        val tx = LongArray(16)
        val ty = LongArray(16)
        val zi = LongArray(16)
        inv25519(zi, p[2])
        M(tx, p[0], zi)
        M(ty, p[1], zi)
        val out = ByteArray(32)
        pack25519(out, ty)
        val px = ByteArray(32)
        pack25519(px, tx)
        out[31] = (out[31].toInt() xor ((px[0].toInt() and 1) shl 7)).toByte()
        return out
    }

    private fun parityBit(fe: LongArray): Int {
        val d = ByteArray(32)
        pack25519(d, fe)
        return d[0].toInt() and 1
    }

    private fun neq25519(a: LongArray, b: LongArray): Int {
        val c = ByteArray(32)
        val d = ByteArray(32)
        pack25519(c, a)
        pack25519(d, b)
        var diff = 0
        for (i in 0 until 32) {
            diff = diff or ((c[i].toInt() xor d[i].toInt()) and 0xFF)
        }
        return if (diff != 0) 1 else 0
    }

    private fun unpackPoint(p: ByteArray): Array<LongArray>? {
        val r = Array(4) { LongArray(16) }
        val t = LongArray(16)
        val chk = LongArray(16)
        val num = LongArray(16)
        val den = LongArray(16)
        val den2 = LongArray(16)
        val den4 = LongArray(16)
        val den6 = LongArray(16)

        set25519(r[2], GF1)
        unpack25519(r[1], p)
        // Reject non-canonical y >= p (except bit 255 which holds x sign)
        val canonicalY = ByteArray(32)
        pack25519(canonicalY, r[1])
        for (i in 0 until 32) {
            val orig = if (i == 31) p[i].toInt() and 0x7F else p[i].toInt() and 0xFF
            if ((canonicalY[i].toInt() and 0xFF) != orig) return null
        }

        S(num, r[1])
        M(den, num, D)
        Z(num, num, r[2])
        A(den, r[2], den)

        S(den2, den)
        S(den4, den2)
        M(den6, den4, den2)
        M(t, den6, num)
        M(t, t, den)

        pow2523(t, t)
        M(t, t, num)
        M(t, t, den)
        M(t, t, den)
        M(r[0], t, den)

        S(chk, r[0])
        M(chk, chk, den)
        if (neq25519(chk, num) != 0) {
            M(r[0], r[0], SQRT_M1)
        }
        S(chk, r[0])
        M(chk, chk, den)
        if (neq25519(chk, num) != 0) {
            return null
        }
        val expectedParity = (p[31].toInt() ushr 7) and 1
        if (neq25519(r[0], GF0) == 0 && expectedParity == 1) {
            return null
        }
        if (parityBit(r[0]) != expectedParity) {
            Z(r[0], GF0, r[0])
        }
        M(r[3], r[0], r[1])
        return r
    }
}
