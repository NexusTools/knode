package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.modules.crypto.KNodeCrypto

/**
 * Constant-time RFC 7748 X25519 Elliptic Curve Diffie-Hellman key agreement over Curve25519.
 */
internal object X25519KeyExchange {
    private val BASEPOINT: ByteArray = ByteArray(32).apply { this[0] = 9 }
    private val CONST_121665: LongArray = LongArray(16).apply {
        this[0] = 0xDB41L
        this[1] = 1L
    }

    fun generateKeyPair(): Pair<ByteArray, ByteArray> {
        val priv = clampScalar(KNodeCrypto.randomBytes(32).toByteArray())
        val pub = scalarMultBase(priv)
        return priv to pub
    }

    fun clampScalar(raw: ByteArray): ByteArray {
        require(raw.size == 32) { "X25519 scalar must be 32 bytes" }
        val out = raw.copyOf()
        out[0] = (out[0].toInt() and 248).toByte()
        out[31] = ((out[31].toInt() and 127) or 64).toByte()
        return out
    }

    fun scalarMultBase(scalar: ByteArray): ByteArray = scalarMult(scalar, BASEPOINT)

    fun scalarMult(scalar: ByteArray, uCoord: ByteArray): ByteArray {
        require(scalar.size == 32) { "X25519 scalar must be 32 bytes" }
        require(uCoord.size == 32) { "X25519 u-coordinate must be 32 bytes" }
        val z = clampScalar(scalar)
        val x = unpack25519(uCoord)
        val a = LongArray(16).apply { this[0] = 1L }
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16).apply { this[0] = 1L }

        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() ushr (i and 7)) and 1).toLong()
            sel25519(a, b, r)
            sel25519(c, d, r)
            val e = add(a, c)
            val aSub = sub(a, c)
            val cAdd = add(b, d)
            val bSub = sub(b, d)
            val dSq = sq(e)
            val fSq = sq(aSub)
            val aMul = mul(cAdd, aSub)
            val cMul = mul(bSub, e)
            val eSum = add(aMul, cMul)
            val aDiff = sub(aMul, cMul)
            val bSq = sq(aDiff)
            val cDiff = sub(dSq, fSq)
            val aScaled = mul(cDiff, CONST_121665)
            val aAdded = add(aScaled, dSq)
            val cNext = mul(cDiff, aAdded)
            val aNext = mul(dSq, fSq)
            val dNext = mul(bSq, x)
            val bNext = sq(eSum)
            aNext.copyInto(a)
            bNext.copyInto(b)
            cNext.copyInto(c)
            dNext.copyInto(d)
            sel25519(a, b, r)
            sel25519(c, d, r)
        }
        return pack25519(mul(a, inv25519(c)))
    }

    fun isAllZero(bytes: ByteArray): Boolean {
        var acc = 0
        for (b in bytes) {
            acc = acc or (b.toInt() and 0xFF)
        }
        return acc == 0
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) {
                o[i + 1] += c - 1L
            } else {
                o[0] += 38L * (c - 1L)
            }
            o[i] -= c shl 16
        }
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Long) {
        val c = (b - 1L).inv()
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun unpack25519(n: ByteArray): LongArray {
        val o = LongArray(16)
        for (i in 0 until 16) {
            o[i] = (n[2 * i].toLong() and 0xFFL) + ((n[2 * i + 1].toLong() and 0xFFL) shl 8)
        }
        o[15] = o[15] and 0x7FFFL
        return o
    }

    private fun pack25519(n: LongArray): ByteArray {
        val t = n.copyOf()
        val m = LongArray(16)
        car25519(t)
        car25519(t)
        car25519(t)
        repeat(2) {
            m[0] = t[0] - 0xFFEDL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xFFFFL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xFFFFL
            }
            m[15] = t[15] - 0x7FFFL - ((m[14] shr 16) and 1L)
            val b = (m[15] shr 16) and 1L
            m[14] = m[14] and 0xFFFFL
            sel25519(t, m, 1L - b)
        }
        val out = ByteArray(32)
        for (i in 0 until 16) {
            out[2 * i] = (t[i] and 0xFFL).toByte()
            out[2 * i + 1] = ((t[i] ushr 8) and 0xFFL).toByte()
        }
        return out
    }

    private fun add(a: LongArray, b: LongArray): LongArray =
        LongArray(16) { i -> a[i] + b[i] }

    private fun sub(a: LongArray, b: LongArray): LongArray =
        LongArray(16) { i -> a[i] - b[i] }

    private fun mul(a: LongArray, b: LongArray): LongArray {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) {
            t[i] += 38L * t[i + 16]
        }
        val o = LongArray(16) { i -> t[i] }
        car25519(o)
        car25519(o)
        return o
    }

    private fun sq(a: LongArray): LongArray = mul(a, a)

    private fun inv25519(i: LongArray): LongArray {
        var c = i.copyOf()
        for (a in 253 downTo 0) {
            c = sq(c)
            if (a != 2 && a != 4) {
                c = mul(c, i)
            }
        }
        return c
    }
}
