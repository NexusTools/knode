package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * Built-in `node:crypto` module implementation backed by platform cryptography providers.
 */
actual object KNodeCrypto : KNodeCryptoModule {
    actual val webcrypto: WebCrypto by lazy { WebCrypto(this) }

    override fun getHashes(): List<String> = PlatformCrypto.getHashes()

    override fun getCiphers(): List<String> = PlatformCrypto.getCiphers()

    override fun createHash(algorithm: String): KNodeCryptoHash = PlatformCrypto.createHash(algorithm)

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac =
        PlatformCrypto.createHmac(algorithm, key)

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = PlatformCrypto.createCipheriv(algorithm, key, iv, authTagLength)

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = PlatformCrypto.createDecipheriv(algorithm, key, iv, authTagLength)

    override fun randomBytes(size: Int): KNodeBuffer {
        if (size < 0) {
            throw KNodeException("size must be >= 0, got $size", code = "ERR_OUT_OF_RANGE")
        }
        if (size == 0) return KNodeBuffer.EMPTY
        return PlatformCrypto.randomBytes(size)
    }

    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> {
        if (size < 0) {
            return KNodePromise.reject(KNodeException("size must be >= 0, got $size", code = "ERR_OUT_OF_RANGE"))
        }
        if (size == 0) return KNodePromise.resolve(KNodeBuffer.EMPTY)
        return KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { randomBytes(size) }
    }

    override fun randomInt(min: Int, max: Int): Int {
        if (min >= max) {
            throw KNodeException("max ($max) must be strictly greater than min ($min)", code = "ERR_OUT_OF_RANGE")
        }
        val range = max.toLong() - min.toLong()
        if (range > 0x0000FFFFFFFFFFFFL) {
            throw KNodeException("Range too large: $range", code = "ERR_OUT_OF_RANGE")
        }
        val maxValid = (0x0001000000000000L / range) * range
        while (true) {
            val rnd = randomBytes(6)
            var v = 0L
            for (i in 0 until 6) {
                v = (v shl 8) or (rnd[i].toLong() and 0xFFL)
            }
            if (v < maxValid) {
                return (min.toLong() + (v % range)).toInt()
            }
        }
    }

    override fun randomUUID(): String {
        val bytes = randomBytes(16).toByteArray()
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte() // version 4
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
        val hex = "0123456789abcdef"
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            val b = bytes[i].toInt() and 0xFF
            sb.append(hex[b ushr 4])
            sb.append(hex[b and 0x0F])
        }
        return sb.toString()
    }

    override fun pbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodePromise<KNodeBuffer> = KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
        pbkdf2Sync(password, salt, iterations, keylen, digest)
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        if (iterations < 1) {
            throw KNodeException("iterations must be >= 1, got $iterations", code = "ERR_OUT_OF_RANGE")
        }
        if (keylen < 0) {
            throw KNodeException("keylen must be >= 0, got $keylen", code = "ERR_OUT_OF_RANGE")
        }
        if (keylen == 0) return KNodeBuffer.EMPTY
        return PlatformCrypto.pbkdf2Sync(password, salt, iterations, keylen, digest)
    }

    override fun scrypt(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodePromise<KNodeBuffer> = KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
        scryptSync(password, salt, keylen, options)
    }

    override fun scryptSync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodeBuffer {
        if (keylen < 0) {
            throw KNodeException("keylen must be >= 0, got $keylen", code = "ERR_OUT_OF_RANGE")
        }
        if (keylen == 0) return KNodeBuffer.EMPTY
        val n = options.cost
        val r = options.blockSize
        val p = options.parallelization
        if (n <= 1 || (n and (n - 1)) != 0 || r <= 0 || p <= 0) {
            throw KNodeException("Invalid scrypt parameters N=$n r=$r p=$p", code = "ERR_CRYPTO_SCRYPT_INVALID_PARAMETER")
        }
        val neededMem = 128L * r.toLong() * (n.toLong() + p.toLong() + 2L)
        if (neededMem > options.maxmem) {
            throw KNodeException("Memory limit exceeded ($neededMem > ${options.maxmem})", code = "ERR_CRYPTO_SCRYPT_INVALID_PARAMETER")
        }

        val blockLen = 128 * r
        val b = pbkdf2Sync(password, salt, 1, p * blockLen, "sha256").toByteArray()
        for (i in 0 until p) {
            scryptROMix(b, i * blockLen, r, n)
        }
        return pbkdf2Sync(password, KNodeBuffer.wrap(b), 1, keylen, "sha256")
    }

    override fun hkdf(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> = KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
        hkdfSync(digest, ikm, salt, info, keylen)
    }

    override fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer {
        if (keylen < 0) {
            throw KNodeException("keylen must be >= 0, got $keylen", code = "ERR_OUT_OF_RANGE")
        }
        if (keylen == 0) return KNodeBuffer.EMPTY
        val normDigest = CryptoAlgorithmParser.normalizeDigest(digest)
        val hashLen = createHash(normDigest).digest().length
        if (keylen > 255 * hashLen) {
            throw KNodeException("keylen ($keylen) exceeds 255 * hashLen", code = "ERR_CRYPTO_INVALID_KEYLEN")
        }
        val effectiveSalt = if (salt.length == 0) KNodeBuffer.alloc(hashLen) else salt
        val prk = createHmac(normDigest, effectiveSalt).update(ikm).digest()
        val okm = ByteArray(keylen)
        var tPrev = ByteArray(0)
        var offset = 0
        var counter = 1
        val infoBytes = info.toByteArray()
        val infoBuf = if (infoBytes.isNotEmpty()) KNodeBuffer.wrap(infoBytes) else null
        while (offset < keylen) {
            val hmac = createHmac(normDigest, prk)
            if (tPrev.isNotEmpty()) hmac.update(KNodeBuffer.wrap(tPrev))
            if (infoBuf != null) hmac.update(infoBuf)
            hmac.update(KNodeBuffer.wrap(byteArrayOf(counter.toByte())))
            tPrev = hmac.digest().toByteArray()
            val copyLen = minOf(tPrev.size, keylen - offset)
            tPrev.copyInto(okm, offset, 0, copyLen)
            offset += copyLen
            counter++
        }
        return KNodeBuffer.wrap(okm)
    }

    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean {
        if (a.length != b.length) {
            throw KNodeException("Input buffers must have the same byte length", code = "ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH")
        }
        var diff = 0
        for (i in 0 until a.length) {
            diff = diff or ((a[i].toInt() and 0xFF) xor (b[i].toInt() and 0xFF))
        }
        return diff == 0
    }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer =
        PlatformCrypto.sign(algorithm, data, privateKeyPem)

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean = PlatformCrypto.verify(algorithm, data, publicKeyPem, signature)

    override fun generateKeyPair(
        type: String,
        options: KNodeKeyPairOptions
    ): KNodePromise<KNodeCryptoKeyPair> = KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
        PlatformCrypto.generateKeyPairSync(type, options)
    }

    private fun scryptROMix(b: ByteArray, bOffset: Int, r: Int, n: Int) {
        val blockBytes = 128 * r
        val wordsPerBlock = 32 * r
        val xy = IntArray(wordsPerBlock * 2)
        val v = IntArray(n * wordsPerBlock)

        for (i in 0 until wordsPerBlock) {
            val off = bOffset + i * 4
            xy[i] = (b[off].toInt() and 0xFF) or
                ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or
                ((b[off + 3].toInt() and 0xFF) shl 24)
        }

        for (i in 0 until n) {
            xy.copyInto(v, destinationOffset = i * wordsPerBlock, startIndex = 0, endIndex = wordsPerBlock)
            blockMixSalsa8(xy, wordsPerBlock, r)
        }

        val mask = n - 1
        for (i in 0 until n) {
            val j = xy[(2 * r - 1) * 16] and mask
            val vBase = j * wordsPerBlock
            for (k in 0 until wordsPerBlock) {
                xy[k] = xy[k] xor v[vBase + k]
            }
            blockMixSalsa8(xy, wordsPerBlock, r)
        }

        for (i in 0 until wordsPerBlock) {
            val w = xy[i]
            val off = bOffset + i * 4
            b[off] = (w and 0xFF).toByte()
            b[off + 1] = ((w ushr 8) and 0xFF).toByte()
            b[off + 2] = ((w ushr 16) and 0xFF).toByte()
            b[off + 3] = ((w ushr 24) and 0xFF).toByte()
        }
    }

    private fun blockMixSalsa8(xy: IntArray, wordsPerBlock: Int, r: Int) {
        val x = IntArray(16)
        xy.copyInto(x, 0, wordsPerBlock - 16, wordsPerBlock)
        val outBase = wordsPerBlock
        for (i in 0 until 2 * r) {
            val inIdx = i * 16
            for (k in 0 until 16) {
                x[k] = x[k] xor xy[inIdx + k]
            }
            salsa20_8(x)
            val dest = if ((i and 1) == 0) (i ushr 1) * 16 else (r + (i ushr 1)) * 16
            x.copyInto(xy, outBase + dest, 0, 16)
        }
        xy.copyInto(xy, 0, outBase, outBase + wordsPerBlock)
    }

    private fun salsa20_8(b: IntArray) {
        val x = b.copyOf()
        for (round in 0 until 4) {
            x[4] = x[4] xor rotl(x[0] + x[12], 7)
            x[8] = x[8] xor rotl(x[4] + x[0], 9)
            x[12] = x[12] xor rotl(x[8] + x[4], 13)
            x[0] = x[0] xor rotl(x[12] + x[8], 18)

            x[9] = x[9] xor rotl(x[5] + x[1], 7)
            x[13] = x[13] xor rotl(x[9] + x[5], 9)
            x[1] = x[1] xor rotl(x[13] + x[9], 13)
            x[5] = x[5] xor rotl(x[1] + x[13], 18)

            x[14] = x[14] xor rotl(x[10] + x[6], 7)
            x[2] = x[2] xor rotl(x[14] + x[10], 9)
            x[6] = x[6] xor rotl(x[2] + x[14], 13)
            x[10] = x[10] xor rotl(x[6] + x[2], 18)

            x[3] = x[3] xor rotl(x[15] + x[11], 7)
            x[7] = x[7] xor rotl(x[3] + x[15], 9)
            x[11] = x[11] xor rotl(x[7] + x[3], 13)
            x[15] = x[15] xor rotl(x[11] + x[7], 18)

            x[1] = x[1] xor rotl(x[0] + x[3], 7)
            x[2] = x[2] xor rotl(x[1] + x[0], 9)
            x[3] = x[3] xor rotl(x[2] + x[1], 13)
            x[0] = x[0] xor rotl(x[3] + x[2], 18)

            x[6] = x[6] xor rotl(x[5] + x[4], 7)
            x[7] = x[7] xor rotl(x[6] + x[5], 9)
            x[4] = x[4] xor rotl(x[7] + x[6], 13)
            x[5] = x[5] xor rotl(x[4] + x[7], 18)

            x[11] = x[11] xor rotl(x[10] + x[9], 7)
            x[8] = x[8] xor rotl(x[11] + x[10], 9)
            x[9] = x[9] xor rotl(x[8] + x[11], 13)
            x[10] = x[10] xor rotl(x[9] + x[8], 18)

            x[12] = x[12] xor rotl(x[15] + x[14], 7)
            x[13] = x[13] xor rotl(x[12] + x[15], 9)
            x[14] = x[14] xor rotl(x[13] + x[12], 13)
            x[15] = x[15] xor rotl(x[14] + x[13], 18)
        }
        for (i in 0 until 16) {
            b[i] += x[i]
        }
    }

    private fun rotl(v: Int, c: Int): Int = (v shl c) or (v ushr (32 - c))
}
