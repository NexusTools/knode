package com.nexustools.knode.mysql

/**
 * Pure-Kotlin FIPS 180-4 SHA-1 and SHA-256 digests used on JS/Wasm targets when `node:crypto` is not registered.
 */
internal object MysqlPureShaDigest {
    private val SHA256_K = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt()
    )

    fun sha1(message: ByteArray): ByteArray {
        val padded = padShaBlockBigEndian(message)
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()

        val w = IntArray(80)
        var offset = 0
        while (offset < padded.size) {
            readBigEndianWords(padded, offset, w, 16)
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
                val temp = a.rotateLeft(5) + f + e + k + w[t]
                e = d
                d = c
                c = b.rotateLeft(30)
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
        return intsToBigEndianBytes(intArrayOf(h0, h1, h2, h3, h4))
    }

    fun sha256(message: ByteArray): ByteArray {
        val padded = padShaBlockBigEndian(message)
        var h0 = 0x6a09e667
        var h1 = 0xbb67ae85.toInt()
        var h2 = 0x3c6ef372
        var h3 = 0xa54ff53a.toInt()
        var h4 = 0x510e527f
        var h5 = 0x9b05688c.toInt()
        var h6 = 0x1f83d9ab
        var h7 = 0x5be0cd19

        val w = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            readBigEndianWords(padded, offset, w, 16)
            for (t in 16 until 64) {
                val w15 = w[t - 15]
                val w2 = w[t - 2]
                val s0 = w15.rotateRight(7) xor w15.rotateRight(18) xor (w15 ushr 3)
                val s1 = w2.rotateRight(17) xor w2.rotateRight(19) xor (w2 ushr 10)
                w[t] = w[t - 16] + s0 + w[t - 7] + s1
            }
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7
            for (t in 0 until 64) {
                val bigS1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + bigS1 + ch + SHA256_K[t] + w[t]
                val bigS0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = bigS0 + maj
                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
            offset += 64
        }
        return intsToBigEndianBytes(intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7))
    }

    private fun padShaBlockBigEndian(message: ByteArray): ByteArray {
        val bitLen = message.size.toLong() * 8L
        val padZeroLen = (55 - (message.size % 64) + 64) % 64
        val padded = ByteArray(message.size + 1 + padZeroLen + 8)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[padded.size - 1 - i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
        }
        return padded
    }

    private fun readBigEndianWords(buf: ByteArray, offset: Int, out: IntArray, count: Int) {
        for (t in 0 until count) {
            val base = offset + t * 4
            out[t] = ((buf[base].toInt() and 0xFF) shl 24) or
                ((buf[base + 1].toInt() and 0xFF) shl 16) or
                ((buf[base + 2].toInt() and 0xFF) shl 8) or
                (buf[base + 3].toInt() and 0xFF)
        }
    }

    private fun intsToBigEndianBytes(words: IntArray): ByteArray {
        val out = ByteArray(words.size * 4)
        for (i in words.indices) {
            val v = words[i]
            val base = i * 4
            out[base] = ((v ushr 24) and 0xFF).toByte()
            out[base + 1] = ((v ushr 16) and 0xFF).toByte()
            out[base + 2] = ((v ushr 8) and 0xFF).toByte()
            out[base + 3] = (v and 0xFF).toByte()
        }
        return out
    }
}
