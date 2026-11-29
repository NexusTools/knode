package com.nexustools.knode.web

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Pure-Kotlin FIPS 180-4 SHA-1, SHA-256, SHA-384, SHA-512, HMAC, PBKDF2, and HKDF
 * used for synchronous `node:crypto` calls in browser targets where `crypto.subtle` is async-only.
 */
internal object WebShaDigest {
    enum class Algorithm(val blockSize: Int, val digestSize: Int, val subtleName: String) {
        SHA1(64, 20, "SHA-1"),
        SHA256(64, 32, "SHA-256"),
        SHA384(128, 48, "SHA-384"),
        SHA512(128, 64, "SHA-512");

        companion object {
            fun parse(name: String): Algorithm = when (name.trim().lowercase().replace("-", "")) {
                "sha1" -> SHA1
                "sha256" -> SHA256
                "sha384" -> SHA384
                "sha512" -> SHA512
                else -> throw KNodeUnsupportedCapabilityException(
                    capability = "crypto.digest($name)",
                    message = "Digest algorithm '$name' is not supported in :web (supported: sha1, sha256, sha384, sha512)"
                )
            }
        }
    }

    interface IncrementalHash {
        fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset)
        fun digest(): ByteArray
        fun copy(): IncrementalHash
    }

    fun createHash(algorithm: Algorithm): IncrementalHash = when (algorithm) {
        Algorithm.SHA1 -> Sha1Hash()
        Algorithm.SHA256 -> Sha256Hash()
        Algorithm.SHA384 -> Sha512Hash(isSha384 = true)
        Algorithm.SHA512 -> Sha512Hash(isSha384 = false)
    }

    fun hashOnce(algorithm: Algorithm, data: ByteArray): ByteArray {
        val h = createHash(algorithm)
        h.update(data)
        return h.digest()
    }

    fun hmac(algorithm: Algorithm, key: ByteArray, data: ByteArray): ByteArray {
        val blockSize = algorithm.blockSize
        val normKey = if (key.size > blockSize) hashOnce(algorithm, key) else key
        val iPad = ByteArray(blockSize) { i -> ((if (i < normKey.size) normKey[i].toInt() else 0) xor 0x36).toByte() }
        val oPad = ByteArray(blockSize) { i -> ((if (i < normKey.size) normKey[i].toInt() else 0) xor 0x5C).toByte() }
        val inner = createHash(algorithm)
        inner.update(iPad)
        inner.update(data)
        val innerDigest = inner.digest()
        val outer = createHash(algorithm)
        outer.update(oPad)
        outer.update(innerDigest)
        return outer.digest()
    }

    fun pbkdf2(algorithm: Algorithm, password: ByteArray, salt: ByteArray, iterations: Int, keylen: Int): ByteArray {
        if (keylen == 0) return ByteArray(0)
        val hLen = algorithm.digestSize
        val blocks = (keylen + hLen - 1) / hLen
        val out = ByteArray(keylen)
        var outPos = 0
        for (blockIdx in 1..blocks) {
            val blockSalt = ByteArray(salt.size + 4)
            salt.copyInto(blockSalt)
            blockSalt[salt.size] = ((blockIdx ushr 24) and 0xFF).toByte()
            blockSalt[salt.size + 1] = ((blockIdx ushr 16) and 0xFF).toByte()
            blockSalt[salt.size + 2] = ((blockIdx ushr 8) and 0xFF).toByte()
            blockSalt[salt.size + 3] = (blockIdx and 0xFF).toByte()

            var u = hmac(algorithm, password, blockSalt)
            val t = u.copyOf()
            for (iter in 2..iterations) {
                u = hmac(algorithm, password, u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            val copyLen = minOf(hLen, keylen - outPos)
            t.copyInto(out, outPos, 0, copyLen)
            outPos += copyLen
        }
        return out
    }

    fun hkdf(algorithm: Algorithm, ikm: ByteArray, salt: ByteArray, info: ByteArray, keylen: Int): ByteArray {
        if (keylen == 0) return ByteArray(0)
        val actualSalt = if (salt.isEmpty()) ByteArray(algorithm.digestSize) else salt
        val prk = hmac(algorithm, actualSalt, ikm)
        val hLen = algorithm.digestSize
        val blocks = (keylen + hLen - 1) / hLen
        val okm = ByteArray(keylen)
        var prevT = ByteArray(0)
        var outPos = 0
        for (i in 1..blocks) {
            val input = ByteArray(prevT.size + info.size + 1)
            prevT.copyInto(input, 0)
            info.copyInto(input, prevT.size)
            input[input.lastIndex] = i.toByte()
            prevT = hmac(algorithm, prk, input)
            val copyLen = minOf(hLen, keylen - outPos)
            prevT.copyInto(okm, outPos, 0, copyLen)
            outPos += copyLen
        }
        return okm
    }

    private class Sha1Hash(
        private val h: IntArray = intArrayOf(0x67452301, 0xEFCDAB89.toInt(), 0x98BADCFE.toInt(), 0x10325476, 0xC3D2E1F0.toInt()),
        private val buf: ByteArray = ByteArray(64),
        private var bufLen: Int = 0,
        private var totalBytes: Long = 0L
    ) : IncrementalHash {
        private val w = IntArray(80)

        override fun update(bytes: ByteArray, offset: Int, length: Int) {
            var pos = offset
            var rem = length
            totalBytes += length
            if (bufLen > 0) {
                val fill = minOf(64 - bufLen, rem)
                bytes.copyInto(buf, bufLen, pos, pos + fill)
                bufLen += fill
                pos += fill
                rem -= fill
                if (bufLen == 64) {
                    compress(buf, 0)
                    bufLen = 0
                }
            }
            while (rem >= 64) {
                compress(bytes, pos)
                pos += 64
                rem -= 64
            }
            if (rem > 0) {
                bytes.copyInto(buf, 0, pos, pos + rem)
                bufLen = rem
            }
        }

        override fun digest(): ByteArray {
            val clone = Sha1Hash(h.copyOf(), buf.copyOf(), bufLen, totalBytes)
            val bitLen = clone.totalBytes * 8L
            clone.update(byteArrayOf(0x80.toByte()), 0, 1)
            val pad = if (clone.bufLen <= 56) 56 - clone.bufLen else 120 - clone.bufLen
            if (pad > 0) clone.update(ByteArray(pad), 0, pad)
            val lenBytes = ByteArray(8)
            for (i in 0 until 8) lenBytes[7 - i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
            clone.update(lenBytes, 0, 8)
            val out = ByteArray(20)
            for (i in 0 until 5) {
                val v = clone.h[i]
                out[i * 4] = ((v ushr 24) and 0xFF).toByte()
                out[i * 4 + 1] = ((v ushr 16) and 0xFF).toByte()
                out[i * 4 + 2] = ((v ushr 8) and 0xFF).toByte()
                out[i * 4 + 3] = (v and 0xFF).toByte()
            }
            return out
        }

        override fun copy(): IncrementalHash = Sha1Hash(h.copyOf(), buf.copyOf(), bufLen, totalBytes)

        private fun compress(block: ByteArray, offset: Int) {
            for (i in 0 until 16) {
                val p = offset + i * 4
                w[i] = ((block[p].toInt() and 0xFF) shl 24) or
                    ((block[p + 1].toInt() and 0xFF) shl 16) or
                    ((block[p + 2].toInt() and 0xFF) shl 8) or
                    (block[p + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) {
                val t = w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]
                w[i] = t.rotateLeft(1)
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]
            for (i in 0 until 80) {
                val (f, k) = when (i) {
                    in 0..19 -> ((b and c) or (b.inv() and d)) to 0x5A827999
                    in 20..39 -> (b xor c xor d) to 0x6ED9EBA1
                    in 40..59 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt()
                    else -> (b xor c xor d) to 0xCA62C1D6.toInt()
                }
                val temp = a.rotateLeft(5) + f + e + k + w[i]
                e = d; d = c; c = b.rotateLeft(30); b = a; a = temp
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e
        }
    }

    private class Sha256Hash(
        private val h: IntArray = intArrayOf(
            0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(),
            0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19
        ),
        private val buf: ByteArray = ByteArray(64),
        private var bufLen: Int = 0,
        private var totalBytes: Long = 0L
    ) : IncrementalHash {
        private val w = IntArray(64)

        override fun update(bytes: ByteArray, offset: Int, length: Int) {
            var pos = offset
            var rem = length
            totalBytes += length
            if (bufLen > 0) {
                val fill = minOf(64 - bufLen, rem)
                bytes.copyInto(buf, bufLen, pos, pos + fill)
                bufLen += fill
                pos += fill
                rem -= fill
                if (bufLen == 64) {
                    compress(buf, 0)
                    bufLen = 0
                }
            }
            while (rem >= 64) {
                compress(bytes, pos)
                pos += 64
                rem -= 64
            }
            if (rem > 0) {
                bytes.copyInto(buf, 0, pos, pos + rem)
                bufLen = rem
            }
        }

        override fun digest(): ByteArray {
            val clone = Sha256Hash(h.copyOf(), buf.copyOf(), bufLen, totalBytes)
            val bitLen = clone.totalBytes * 8L
            clone.update(byteArrayOf(0x80.toByte()), 0, 1)
            val pad = if (clone.bufLen <= 56) 56 - clone.bufLen else 120 - clone.bufLen
            if (pad > 0) clone.update(ByteArray(pad), 0, pad)
            val lenBytes = ByteArray(8)
            for (i in 0 until 8) lenBytes[7 - i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
            clone.update(lenBytes, 0, 8)
            val out = ByteArray(32)
            for (i in 0 until 8) {
                val v = clone.h[i]
                out[i * 4] = ((v ushr 24) and 0xFF).toByte()
                out[i * 4 + 1] = ((v ushr 16) and 0xFF).toByte()
                out[i * 4 + 2] = ((v ushr 8) and 0xFF).toByte()
                out[i * 4 + 3] = (v and 0xFF).toByte()
            }
            return out
        }

        override fun copy(): IncrementalHash = Sha256Hash(h.copyOf(), buf.copyOf(), bufLen, totalBytes)

        private fun compress(block: ByteArray, offset: Int) {
            for (i in 0 until 16) {
                val p = offset + i * 4
                w[i] = ((block[p].toInt() and 0xFF) shl 24) or
                    ((block[p + 1].toInt() and 0xFF) shl 16) or
                    ((block[p + 2].toInt() and 0xFF) shl 8) or
                    (block[p + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
            var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = hh + s1 + ch + K256[i] + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj
                hh = g; g = f; f = e; e = d + temp1
                d = c; c = b; b = a; a = temp1 + temp2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d
            h[4] += e; h[5] += f; h[6] += g; h[7] += hh
        }

        private companion object {
            val K256 = intArrayOf(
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
        }
    }

    private class Sha512Hash(
        private val isSha384: Boolean,
        private val h: LongArray = if (isSha384) H384.copyOf() else H512.copyOf(),
        private val buf: ByteArray = ByteArray(128),
        private var bufLen: Int = 0,
        private var totalBytes: Long = 0L
    ) : IncrementalHash {
        private val w = LongArray(80)

        override fun update(bytes: ByteArray, offset: Int, length: Int) {
            var pos = offset
            var rem = length
            totalBytes += length
            if (bufLen > 0) {
                val fill = minOf(128 - bufLen, rem)
                bytes.copyInto(buf, bufLen, pos, pos + fill)
                bufLen += fill
                pos += fill
                rem -= fill
                if (bufLen == 128) {
                    compress(buf, 0)
                    bufLen = 0
                }
            }
            while (rem >= 128) {
                compress(bytes, pos)
                pos += 128
                rem -= 128
            }
            if (rem > 0) {
                bytes.copyInto(buf, 0, pos, pos + rem)
                bufLen = rem
            }
        }

        override fun digest(): ByteArray {
            val clone = Sha512Hash(isSha384, h.copyOf(), buf.copyOf(), bufLen, totalBytes)
            val bitLen = clone.totalBytes * 8L
            clone.update(byteArrayOf(0x80.toByte()), 0, 1)
            val pad = if (clone.bufLen <= 112) 112 - clone.bufLen else 240 - clone.bufLen
            if (pad > 0) clone.update(ByteArray(pad), 0, pad)
            val lenBytes = ByteArray(16)
            for (i in 0 until 8) lenBytes[15 - i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
            clone.update(lenBytes, 0, 16)
            val words = if (isSha384) 6 else 8
            val out = ByteArray(words * 8)
            for (i in 0 until words) {
                val v = clone.h[i]
                for (b in 0 until 8) {
                    out[i * 8 + (7 - b)] = ((v ushr (b * 8)) and 0xFFL).toByte()
                }
            }
            return out
        }

        override fun copy(): IncrementalHash = Sha512Hash(isSha384, h.copyOf(), buf.copyOf(), bufLen, totalBytes)

        private fun compress(block: ByteArray, offset: Int) {
            for (i in 0 until 16) {
                val p = offset + i * 8
                var v = 0L
                for (b in 0 until 8) {
                    v = (v shl 8) or (block[p + b].toLong() and 0xFFL)
                }
                w[i] = v
            }
            for (i in 16 until 80) {
                val s0 = w[i - 15].rotateRight(1) xor w[i - 15].rotateRight(8) xor (w[i - 15] ushr 7)
                val s1 = w[i - 2].rotateRight(19) xor w[i - 2].rotateRight(61) xor (w[i - 2] ushr 6)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
            var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (i in 0 until 80) {
                val s1 = e.rotateRight(14) xor e.rotateRight(18) xor e.rotateRight(41)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = hh + s1 + ch + K512[i] + w[i]
                val s0 = a.rotateRight(28) xor a.rotateRight(34) xor a.rotateRight(39)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj
                hh = g; g = f; f = e; e = d + temp1
                d = c; c = b; b = a; a = temp1 + temp2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d
            h[4] += e; h[5] += f; h[6] += g; h[7] += hh
        }

        private companion object {
            val H384 = longArrayOf(
                0xcbbb9d5dc1059ed8UL.toLong(), 0x629a292a367cd507L,
                0x9159015a3070dd17UL.toLong(), 0x152fecd8f70e5939L,
                0x67332667ffc00b31L, 0x8eb44a8768581511UL.toLong(),
                0xdb0c2e0d64f98fa7UL.toLong(), 0x47b5481dbefa4fa4L
            )
            val H512 = longArrayOf(
                0x6a09e667f3bcc908L, 0xbb67ae8584caa73bUL.toLong(),
                0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1UL.toLong(),
                0x510e527fade682d1L, 0x9b05688c2b3e6c1fUL.toLong(),
                0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L
            )
            val K512 = longArrayOf(
                0x428a2f98d728ae22L, 0x7137449123ef65cdL, 0xb5c0fbcfec4d3b2fUL.toLong(), 0xe9b5dba58189dbbcUL.toLong(),
                0x3956c25bf348b538L, 0x59f111f1b605d019L, 0x923f82a4af194f9bUL.toLong(), 0xab1c5ed5da6d8118UL.toLong(),
                0xd807aa98a3030242UL.toLong(), 0x12835b0145706fbeL, 0x243185be4ee4b28cL, 0x550c7dc3d5ffb4e2L,
                0x72be5d74f27b896fL, 0x80deb1fe3b1696b1UL.toLong(), 0x9bdc06a725c71235UL.toLong(), 0xc19bf174cf692694UL.toLong(),
                0xe49b69c19ef14ad2UL.toLong(), 0xefbe4786384f25e3UL.toLong(), 0x0fc19dc68b8cd5b5L, 0x240ca1cc77ac9c65L,
                0x2de92c6f592b0275L, 0x4a7484aa6ea6e483L, 0x5cb0a9dcbd41fbd4L, 0x76f988da831153b5L,
                0x983e5152ee66dfabUL.toLong(), 0xa831c66d2db43210UL.toLong(), 0xb00327c898fb213fUL.toLong(), 0xbf597fc7beef0ee4UL.toLong(),
                0xc6e00bf33da88fc2UL.toLong(), 0xd5a79147930aa725UL.toLong(), 0x06ca6351e003826fL, 0x142929670a0e6e70L,
                0x27b70a8546d22ffcL, 0x2e1b21385c26c926L, 0x4d2c6dfc5ac42aedL, 0x53380d139d95b3dfL,
                0x650a73548baf63deL, 0x766a0abb3c77b2a8L, 0x81c2c92e47edaee6UL.toLong(), 0x92722c851482353bUL.toLong(),
                0xa2bfe8a14cf10364UL.toLong(), 0xa81a664bbc423001UL.toLong(), 0xc24b8b70d0f89791UL.toLong(), 0xc76c51a30654be30UL.toLong(),
                0xd192e819d6ef5218UL.toLong(), 0xd69906245565a910UL.toLong(), 0xf40e35855771202aUL.toLong(), 0x106aa07032bbd1b8L,
                0x19a4c116b8d2d0c8L, 0x1e376c085141ab53L, 0x2748774cdf8eeb99L, 0x34b0bcb5e19b48a8L,
                0x391c0cb3c5c95a63L, 0x4ed8aa4ae3418acbL, 0x5b9cca4f7763e373L, 0x682e6ff3d6b2b8a3L,
                0x748f82ee5defb2fcL, 0x78a5636f43172f60L, 0x84c87814a1f0ab72UL.toLong(), 0x8cc702081a6439ecUL.toLong(),
                0x90befffa23631e28UL.toLong(), 0xa4506cebde82bde9UL.toLong(), 0xbef9a3f7b2c67915UL.toLong(), 0xc67178f2e372532bUL.toLong(),
                0xca273eceea26619cUL.toLong(), 0xd186b8c721c0c207UL.toLong(), 0xeada7dd6cde0eb1eUL.toLong(), 0xf57d4f7fee6ed178UL.toLong(),
                0x06f067aa72176fbaL, 0x0a637dc5a2c898a6L, 0x113f9804bef90daeL, 0x1b710b35131c471bL,
                0x28db77f523047d84L, 0x32caab7b40c72493L, 0x3c9ebe0a15c9bebcL, 0x431d67c49c100d4cL,
                0x4cc5d4becb3e42b6L, 0x597f299cfc657e2aL, 0x5fcb6fab3ad6faecL, 0x6c44198c4a475817L
            )
        }
    }
}
