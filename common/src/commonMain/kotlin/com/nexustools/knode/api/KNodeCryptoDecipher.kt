package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Symmetric stream/AEAD decipher instance created by `crypto.createDecipheriv`.
 */
interface KNodeCryptoDecipher {
    fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher
    fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher
    fun setAutoPadding(autoPadding: Boolean = true): KNodeCryptoDecipher
    fun update(data: KNodeBuffer): KNodeBuffer
    fun final(): KNodeBuffer
}
