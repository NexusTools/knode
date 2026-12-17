@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Direct facade over Node.js `node:crypto`.
 */
object NodeJsDirectCrypto {
    fun getHashes(): List<String> =
        nodeToKotlinStringList(nodeCryptoRaw().getHashes())

    fun getCiphers(): List<String> =
        nodeToKotlinStringList(nodeCryptoRaw().getCiphers())

    fun createHash(algorithm: String): KNodeCryptoHash =
        NodeJsNativeHash(mapNodeError { nodeCryptoRaw().createHash(algorithm) })

    fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac =
        NodeJsNativeHmac(mapNodeError { nodeCryptoRaw().createHmac(algorithm, kBufferToJsView(key)) })

    fun randomBytes(size: Int): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(nodeCryptoRaw().randomBytes(size)) }

    fun randomBytesAsync(size: Int): KNodePromise<KNodeBuffer> =
        jsCallbackPromise(
            invoke = { cb -> nodeCryptoRaw().randomBytes(size, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )

    fun randomInt(min: Int, max: Int): Int =
        mapNodeError { nodeCryptoRaw().randomInt(min, max) }

    fun randomUUID(): String =
        nodeCryptoRaw().randomUUID()

    fun timingSafeEqual(a: KNodeBuffer, b: KNodeBuffer): Boolean =
        mapNodeError { nodeCryptoRaw().timingSafeEqual(kBufferToJsView(a), kBufferToJsView(b)) }

    fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(
            nodeCryptoRaw().pbkdf2Sync(kBufferToJsView(password), kBufferToJsView(salt), iterations, keylen, digest)
        )
    }

    fun hkdfSync(
        digest: String,
        ikm: KNodeBuffer,
        salt: KNodeBuffer,
        info: KNodeBuffer,
        keylen: Int
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(
            nodeCryptoRaw().hkdfSync(
                digest,
                kBufferToJsView(ikm),
                kBufferToJsView(salt),
                kBufferToJsView(info),
                keylen
            )
        )
    }
}
