package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Incremental keyed HMAC digest created by `crypto.createHmac`.
 */
interface KNodeCryptoHmac {
    fun update(data: KNodeBuffer): KNodeCryptoHmac
    fun update(data: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodeCryptoHmac
    fun digest(): KNodeBuffer
    fun digest(encoding: KNodeBufferEncoding): String
}
