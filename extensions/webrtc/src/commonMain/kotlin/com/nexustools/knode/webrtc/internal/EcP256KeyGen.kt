package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.modules.crypto.KNodeCrypto

/**
 * Pure-Kotlin synchronous NIST P-256 (`secp256r1`) keypair generator producing PKCS#8 and SPKI PEMs
 * for synchronous WebRTC certificate generation without blocking on nested event loops.
 */
internal object EcP256KeyGen {
    private val P_LIMBS = longArrayOf(
        0xFFFFFFFFL, 0xFFFFFFFFL, 0xFFFFFFFFL, 0x00000000L,
        0x00000000L, 0x00000000L, 0x00000001L, 0xFFFFFFFFL
    )
    private val P_MINUS_2_LIMBS = longArrayOf(
        0xFFFFFFFDL, 0xFFFFFFFFL, 0xFFFFFFFFL, 0x00000000L,
        0x00000000L, 0x00000000L, 0x00000001L, 0xFFFFFFFFL
    )
    private val N_LIMBS = longArrayOf(
        0xFC632551L, 0xF3B9CAC2L, 0xA7179E84L, 0xBCE6FAADL,
        0xFFFFFFFFL, 0xFFFFFFFFL, 0x00000000L, 0xFFFFFFFFL
    )
    private val GX_LIMBS = longArrayOf(
        0xD898C296L, 0xF4A13945L, 0x2DEB33A0L, 0x77037D81L,
        0x63A440F2L, 0xF8BCE6E5L, 0xE12C4247L, 0x6B17D1F2L
    )
    private val GY_LIMBS = longArrayOf(
        0x37BF51F5L, 0xCBB64068L, 0x6B315ECEL, 0x2BCE3357L,
        0x7C0F9E16L, 0x8EE7EB4AL, 0xFE1A7F9BL, 0x4FE342E2L
    )
    private val ONE_LIMBS = longArrayOf(1L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
    private val ZERO_LIMBS = LongArray(8)
    private val TWO_LIMBS = longArrayOf(2L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
    private val THREE_LIMBS = longArrayOf(3L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
    private val FOUR_LIMBS = longArrayOf(4L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)
    private val EIGHT_LIMBS = longArrayOf(8L, 0L, 0L, 0L, 0L, 0L, 0L, 0L)

    private val EC_ALG_ID = derTlv(
        0x30,
        derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01)) +
            derTlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07))
    )

    fun generateKeyPairSync(): KNodeCryptoKeyPair {
        val dLimbs = sampleScalar()
        val (qx, qy) = multiplyGenerator(dLimbs)
        val dBe = limbsToBe32(dLimbs)
        val xBe = limbsToBe32(qx)
        val yBe = limbsToBe32(qy)
        val uncomp = ByteArray(65).apply {
            this[0] = 0x04
            xBe.copyInto(this, 1)
            yBe.copyInto(this, 33)
        }
        val spkiDer = derTlv(0x30, EC_ALG_ID + derBitString(uncomp))
        val ecPriv = derTlv(
            0x30,
            derTlv(0x02, byteArrayOf(1)) +
                derTlv(0x04, dBe) +
                derTlv(0xA1, derBitString(uncomp))
        )
        val pkcs8Der = derTlv(0x30, derTlv(0x02, byteArrayOf(0)) + EC_ALG_ID + derTlv(0x04, ecPriv))
        return KNodeCryptoKeyPair(
            publicKeyPem = formatPem("PUBLIC KEY", spkiDer),
            privateKeyPem = formatPem("PRIVATE KEY", pkcs8Der)
        )
    }

    internal fun multiplyBasePoint(scalarBe: ByteArray): Pair<ByteArray, ByteArray> {
        require(scalarBe.size == 32) { "P-256 scalar must be 32 bytes" }
        val (qx, qy) = multiplyGenerator(be32ToLimbs(scalarBe))
        return limbsToBe32(qx) to limbsToBe32(qy)
    }

    private fun sampleScalar(): LongArray {
        while (true) {
            val raw = KNodeCrypto.randomBytes(32).toByteArray()
            val limbs = be32ToLimbs(raw)
            if (cmpLimbs(limbs, ZERO_LIMBS) > 0 && cmpLimbs(limbs, N_LIMBS) < 0) {
                return limbs
            }
        }
    }

    private fun multiplyGenerator(d: LongArray): Pair<LongArray, LongArray> {
        var rx = ONE_LIMBS.copyOf()
        var ry = ONE_LIMBS.copyOf()
        var rz = ZERO_LIMBS.copyOf()
        for (bit in 255 downTo 0) {
            val doubled = pointDouble(rx, ry, rz)
            rx = doubled.first
            ry = doubled.second
            rz = doubled.third
            if (((d[bit ushr 5] ushr (bit and 31)) and 1L) != 0L) {
                val added = pointAddAffine(rx, ry, rz, GX_LIMBS, GY_LIMBS)
                rx = added.first
                ry = added.second
                rz = added.third
            }
        }
        val zInv = invModP(rz)
        val zInv2 = mulModP(zInv, zInv)
        val zInv3 = mulModP(zInv2, zInv)
        return mulModP(rx, zInv2) to mulModP(ry, zInv3)
    }

    private fun pointDouble(
        x1: LongArray,
        y1: LongArray,
        z1: LongArray
    ): Triple<LongArray, LongArray, LongArray> {
        if (isZero(z1)) return Triple(ONE_LIMBS.copyOf(), ONE_LIMBS.copyOf(), ZERO_LIMBS.copyOf())
        val z2 = mulModP(z1, z1)
        val m = mulModP(THREE_LIMBS, mulModP(subModP(x1, z2), addModP(x1, z2)))
        val y2 = mulModP(y1, y1)
        val s = mulModP(FOUR_LIMBS, mulModP(x1, y2))
        val x3 = subModP(mulModP(m, m), addModP(s, s))
        val y4 = mulModP(y2, y2)
        val y3 = subModP(mulModP(m, subModP(s, x3)), mulModP(EIGHT_LIMBS, y4))
        val z3 = mulModP(TWO_LIMBS, mulModP(y1, z1))
        return Triple(x3, y3, z3)
    }

    private fun pointAddAffine(
        x1: LongArray,
        y1: LongArray,
        z1: LongArray,
        x2: LongArray,
        y2: LongArray
    ): Triple<LongArray, LongArray, LongArray> {
        if (isZero(z1)) return Triple(x2.copyOf(), y2.copyOf(), ONE_LIMBS.copyOf())
        val z1z1 = mulModP(z1, z1)
        val u2 = mulModP(x2, z1z1)
        val s2 = mulModP(y2, mulModP(z1, z1z1))
        if (cmpLimbs(x1, u2) == 0) {
            return if (cmpLimbs(y1, s2) == 0) {
                pointDouble(x1, y1, z1)
            } else {
                Triple(ONE_LIMBS.copyOf(), ONE_LIMBS.copyOf(), ZERO_LIMBS.copyOf())
            }
        }
        val h = subModP(u2, x1)
        val hh = mulModP(h, h)
        val hhh = mulModP(h, hh)
        val r = subModP(s2, y1)
        val v = mulModP(x1, hh)
        val x3 = subModP(subModP(mulModP(r, r), hhh), addModP(v, v))
        val y3 = subModP(mulModP(r, subModP(v, x3)), mulModP(y1, hhh))
        val z3 = mulModP(z1, h)
        return Triple(x3, y3, z3)
    }

    private fun isZero(a: LongArray): Boolean {
        for (v in a) if (v != 0L) return false
        return true
    }

    private fun cmpLimbs(a: LongArray, b: LongArray): Int {
        for (i in 7 downTo 0) {
            if (a[i] != b[i]) return if (a[i] > b[i]) 1 else -1
        }
        return 0
    }

    private fun addModP(a: LongArray, b: LongArray): LongArray {
        val res = LongArray(8)
        var carry = 0L
        for (i in 0 until 8) {
            val sum = a[i] + b[i] + carry
            res[i] = sum and 0xFFFFFFFFL
            carry = sum ushr 32
        }
        if (carry != 0L || cmpLimbs(res, P_LIMBS) >= 0) {
            var borrow = 0L
            for (i in 0 until 8) {
                var diff = res[i] - P_LIMBS[i] - borrow
                if (diff < 0L) {
                    diff += 1L shl 32
                    borrow = 1L
                } else {
                    borrow = 0L
                }
                res[i] = diff and 0xFFFFFFFFL
            }
        }
        return res
    }

    private fun subModP(a: LongArray, b: LongArray): LongArray {
        val res = LongArray(8)
        var borrow = 0L
        for (i in 0 until 8) {
            var diff = a[i] - b[i] - borrow
            if (diff < 0L) {
                diff += 1L shl 32
                borrow = 1L
            } else {
                borrow = 0L
            }
            res[i] = diff and 0xFFFFFFFFL
        }
        if (borrow != 0L) {
            var carry = 0L
            for (i in 0 until 8) {
                val sum = res[i] + P_LIMBS[i] + carry
                res[i] = sum and 0xFFFFFFFFL
                carry = sum ushr 32
            }
        }
        return res
    }

    private fun mulModP(a: LongArray, b: LongArray): LongArray {
        var r = LongArray(8)
        for (bit in 255 downTo 0) {
            r = addModP(r, r)
            if (((b[bit ushr 5] ushr (bit and 31)) and 1L) != 0L) {
                r = addModP(r, a)
            }
        }
        return r
    }

    private fun invModP(a: LongArray): LongArray {
        var res = ONE_LIMBS.copyOf()
        var base = a.copyOf()
        for (bit in 0 until 256) {
            if (((P_MINUS_2_LIMBS[bit ushr 5] ushr (bit and 31)) and 1L) != 0L) {
                res = mulModP(res, base)
            }
            base = mulModP(base, base)
        }
        return res
    }

    private fun be32ToLimbs(bytes: ByteArray): LongArray {
        val out = LongArray(8)
        for (i in 0 until 8) {
            val off = (7 - i) * 4
            out[i] = ((bytes[off].toLong() and 0xFFL) shl 24) or
                ((bytes[off + 1].toLong() and 0xFFL) shl 16) or
                ((bytes[off + 2].toLong() and 0xFFL) shl 8) or
                (bytes[off + 3].toLong() and 0xFFL)
        }
        return out
    }

    private fun limbsToBe32(limbs: LongArray): ByteArray {
        val out = ByteArray(32)
        for (i in 0 until 8) {
            val v = limbs[i]
            val off = (7 - i) * 4
            out[off] = ((v ushr 24) and 0xFFL).toByte()
            out[off + 1] = ((v ushr 16) and 0xFFL).toByte()
            out[off + 2] = ((v ushr 8) and 0xFFL).toByte()
            out[off + 3] = (v and 0xFFL).toByte()
        }
        return out
    }

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(1 + bytes.size)
        content[0] = 0
        bytes.copyInto(content, 1)
        return derTlv(0x03, content)
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lb = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        val out = ByteArray(1 + lb.size + len)
        out[0] = tag.toByte()
        lb.copyInto(out, 1)
        content.copyInto(out, 1 + lb.size)
        return out
    }

    private fun formatPem(label: String, der: ByteArray): String {
        val b64 = KNodeBuffer.from(der).toString(KNodeBufferEncoding.BASE64)
        return buildString {
            append("-----BEGIN ").append(label).append("-----\n")
            var i = 0
            while (i < b64.length) {
                val end = minOf(i + 64, b64.length)
                append(b64, i, end).append('\n')
                i = end
            }
            append("-----END ").append(label).append("-----")
        }
    }
}
