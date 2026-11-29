@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeScryptOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 Web Crypto (`crypto.subtle` async + `crypto.getRandomValues`) with pure-Kotlin SHA-1/256/384/512
 * fallback for synchronous `node:crypto` digests, HMAC, PBKDF2, and HKDF.
 */
class WebCryptoModule : KNodeCryptoModule {
    override fun getHashes(): List<String> = listOf("sha1", "sha256", "sha384", "sha512")

    override fun getCiphers(): List<String> = emptyList()

    override fun createHash(algorithm: String): KNodeCryptoHash {
        val algo = WebShaDigest.Algorithm.parse(algorithm)
        return BrowserShaHash(WebShaDigest.createHash(algo))
    }

    override fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val algo = WebShaDigest.Algorithm.parse(algorithm)
        return BrowserHmac(algo, key.toByteArray())
    }

    override fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = throw KNodeUnsupportedCapabilityException(
        capability = "crypto.createCipheriv($algorithm)",
        message = "Synchronous block cipher streaming is unsupported in browser WebCrypto (crypto.subtle is async-only)"
    )

    override fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = throw KNodeUnsupportedCapabilityException(
        capability = "crypto.createDecipheriv($algorithm)",
        message = "Synchronous block decipher streaming is unsupported in browser WebCrypto (crypto.subtle is async-only)"
    )

    override fun randomBytes(size: Int): KNodeBuffer {
        if (size < 0) {
            throw KNodeException("The value of \"size\" is out of range: $size", code = "ERR_OUT_OF_RANGE")
        }
        if (size == 0) return KNodeBuffer.EMPTY
        return KNodeBuffer.wrap(WebPlatformBridge.cryptoGetRandomValues(size))
    }

    override fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> =
        try {
            KNodePromise.resolve(randomBytes(size))
        } catch (t: Throwable) {
            KNodePromise.reject(t)
        }

    override fun randomInt(min: Int, max: Int): Int {
        if (max <= min) {
            throw KNodeException("min ($min) must be strictly less than max ($max)", code = "ERR_OUT_OF_RANGE")
        }
        val range = max.toLong() - min.toLong()
        val maxValid = (0x1_0000_0000L / range) * range
        while (true) {
            val bytes = WebPlatformBridge.cryptoGetRandomValues(4)
            val u32 = ((bytes[0].toLong() and 0xFFL) shl 24) or
                ((bytes[1].toLong() and 0xFFL) shl 16) or
                ((bytes[2].toLong() and 0xFFL) shl 8) or
                (bytes[3].toLong() and 0xFFL)
            if (u32 < maxValid) {
                return (min.toLong() + (u32 % range)).toInt()
            }
        }
    }

    override fun randomUUID(): String = WebPlatformBridge.cryptoRandomUuid()

    override fun pbkdf2(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodePromise<KNodeBuffer> {
        val algo = WebShaDigest.Algorithm.parse(digest)
        if (WebPlatformBridge.cryptoSubtleAvailable()) {
            return WebPlatformBridge.cryptoSubtlePbkdf2(password, salt, iterations, keylen, algo.subtleName)
        }
        return KNodePromise.resolve(pbkdf2Sync(password, salt, iterations, keylen, digest))
    }

    override fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val algo = WebShaDigest.Algorithm.parse(digest)
        return KNodeBuffer.wrap(
            WebShaDigest.pbkdf2(algo, password.toByteArray(), salt.toByteArray(), iterations, keylen)
        )
    }

    override fun scrypt(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodePromise<KNodeBuffer> = KNodePromise.reject(
        KNodeUnsupportedCapabilityException("crypto.scrypt is not provided by browser WebCrypto")
    )

    override fun scryptSync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        keylen: Int,
        options: KNodeScryptOptions
    ): KNodeBuffer = throw KNodeUnsupportedCapabilityException(
        "crypto.scryptSync is not provided by browser WebCrypto"
    )

    override fun hkdf(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodePromise<KNodeBuffer> {
        val algo = WebShaDigest.Algorithm.parse(digest)
        if (WebPlatformBridge.cryptoSubtleAvailable()) {
            return WebPlatformBridge.cryptoSubtleHkdf(algo.subtleName, ikm, salt, info, keylen)
        }
        return KNodePromise.resolve(hkdfSync(digest, ikm, salt, info, keylen))
    }

    override fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer {
        val algo = WebShaDigest.Algorithm.parse(digest)
        return KNodeBuffer.wrap(
            WebShaDigest.hkdf(algo, ikm.toByteArray(), salt.toByteArray(), info.toByteArray(), keylen)
        )
    }

    override fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean {
        if (a.length != b.length) {
            throw KNodeException(
                message = "Input buffers must have the same byte length",
                code = "ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH"
            )
        }
        var diff = 0
        for (i in 0 until a.length) {
            diff = diff or ((a[i].toInt() and 0xFF) xor (b[i].toInt() and 0xFF))
        }
        return diff == 0
    }

    override fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException(
            "crypto.sign synchronous PEM signing is unsupported in browser WebCrypto (crypto.subtle is async-only)"
        )

    override fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean = throw KNodeUnsupportedCapabilityException(
        "crypto.verify synchronous PEM verification is unsupported in browser WebCrypto (crypto.subtle is async-only)"
    )

    override fun generateKeyPair(type: String, options: KNodeKeyPairOptions): KNodePromise<KNodeCryptoKeyPair> =
        WebPlatformBridge.cryptoSubtleGenerateKeyPair(
            type = type,
            modulusLength = options.modulusLength,
            publicExponent = options.publicExponent,
            namedCurve = options.namedCurve
        )

    private class BrowserShaHash(
        private val impl: WebShaDigest.IncrementalHash
    ) : KNodeCryptoHash {
        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            impl.update(data.backing, data.byteOffset, data.length)
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer = KNodeBuffer.wrap(impl.digest())

        override fun digest(encoding: KNodeBufferEncoding): String =
            digest().toString(encoding)

        override fun copy(): KNodeCryptoHash = BrowserShaHash(impl.copy())
    }

    private class BrowserHmac(
        private val algo: WebShaDigest.Algorithm,
        key: ByteArray
    ) : KNodeCryptoHmac {
        private val inner: WebShaDigest.IncrementalHash
        private val oKeyPad: ByteArray

        init {
            val blockSize = algo.blockSize
            val normKey = if (key.size > blockSize) WebShaDigest.hashOnce(algo, key) else key
            val iPad = ByteArray(blockSize) { i -> ((if (i < normKey.size) normKey[i].toInt() else 0) xor 0x36).toByte() }
            oKeyPad = ByteArray(blockSize) { i -> ((if (i < normKey.size) normKey[i].toInt() else 0) xor 0x5C).toByte() }
            inner = WebShaDigest.createHash(algo)
            inner.update(iPad)
        }

        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            inner.update(data.backing, data.byteOffset, data.length)
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            val innerDigest = inner.digest()
            val outer = WebShaDigest.createHash(algo)
            outer.update(oKeyPad)
            outer.update(innerDigest)
            return KNodeBuffer.wrap(outer.digest())
        }

        override fun digest(encoding: KNodeBufferEncoding): String =
            digest().toString(encoding)
    }
}
