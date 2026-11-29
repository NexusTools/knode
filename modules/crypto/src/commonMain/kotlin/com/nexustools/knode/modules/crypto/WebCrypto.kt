package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WebCrypto / SubtleCrypto facade backed directly by [KNodeCrypto].
 */
class WebCrypto internal constructor(
    private val cryptoModule: KNodeCryptoModule
) {
    fun getRandomValues(buffer: KNodeBuffer): KNodeBuffer {
        val random = cryptoModule.randomBytes(buffer.length)
        random.copy(buffer)
        return buffer
    }

    fun randomUUID(): String = cryptoModule.randomUUID()

    fun digest(algorithm: String, data: KNodeBuffer): KNodePromise<KNodeBuffer> {
        val normalized = algorithm.trim().lowercase().replace("-", "")
        return KNodePromise.resolve(cryptoModule.createHash(normalized).update(data).digest())
    }
}
