package com.nexustools.knode.websockets.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.random.Random

internal actual object WsCryptoHelper {
    actual fun sha1(input: ByteArray): KNodeBuffer {
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.CRYPTO)) {
            val hash = KNodeCrypto.createHash("sha1")
            hash.update(KNodeBuffer.wrap(input))
            return hash.digest()
        }
        return KNodeBuffer.wrap(computeSha1Pure(input))
    }

    actual fun randomBytes(size: Int): KNodeBuffer {
        if (size < 0) {
            throw WsException("randomBytes size must be >= 0, got $size", code = "ERR_WS_OUT_OF_RANGE")
        }
        if (size == 0) return KNodeBuffer.EMPTY
        if (KNodeModuleRegistry.isRegistered(KNodeModuleId.CRYPTO)) {
            return KNodeCrypto.randomBytes(size)
        }
        return KNodeBuffer.wrap(Random.nextBytes(size))
    }

    private fun computeSha1Pure(message: ByteArray): ByteArray {
        val bitLen = message.size.toLong() * 8L
        val padZeroLen = (55 - (message.size % 64) + 64) % 64
        val padded = ByteArray(message.size + 1 + padZeroLen + 8)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[padded.size - 1 - i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
        }

        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()

        val w = IntArray(80)
        var offset = 0
        while (offset < padded.size) {
            for (t in 0 until 16) {
                val base = offset + t * 4
                w[t] = ((padded[base].toInt() and 0xFF) shl 24) or
                    ((padded[base + 1].toInt() and 0xFF) shl 16) or
                    ((padded[base + 2].toInt() and 0xFF) shl 8) or
                    (padded[base + 3].toInt() and 0xFF)
            }
            for (t in 16 until 80) {
                val x = w[t - 3] xor w[t - 8] xor w[t - 14] xor w[t - 16]
                w[t] = (x shl 1) or (x ushr 31)
            }

            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4

            for (t in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    t < 20 -> {
                        f = (b and c) or (b.inv() and d)
                        k = 0x5A827999
                    }
                    t < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    t < 60 -> {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDC.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                }
                val temp = ((a shl 5) or (a ushr 27)) + f + e + k + w[t]
                e = d
                d = c
                c = (b shl 30) or (b ushr 2)
                b = a
                a = temp
            }

            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            offset += 64
        }

        val out = ByteArray(20)
        writeIntBE(out, 0, h0)
        writeIntBE(out, 4, h1)
        writeIntBE(out, 8, h2)
        writeIntBE(out, 12, h3)
        writeIntBE(out, 16, h4)
        return out
    }

    private fun writeIntBE(dest: ByteArray, offset: Int, value: Int) {
        dest[offset] = ((value ushr 24) and 0xFF).toByte()
        dest[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dest[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dest[offset + 3] = (value and 0xFF).toByte()
    }
}
