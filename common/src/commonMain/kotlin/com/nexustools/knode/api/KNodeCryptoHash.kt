package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Incremental cryptographic digest created by `crypto.createHash`.
 */
interface KNodeCryptoHash {
    fun update(data: KNodeBuffer): KNodeCryptoHash
    fun update(data: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodeCryptoHash
    fun digest(): KNodeBuffer
    fun digest(encoding: KNodeBufferEncoding): String
    fun copy(): KNodeCryptoHash
}
