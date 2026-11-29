package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Symmetric stream/AEAD cipher instance created by `crypto.createCipheriv`.
 */
interface KNodeCryptoCipher {
    fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher
    fun setAutoPadding(autoPadding: Boolean = true): KNodeCryptoCipher
    fun update(data: KNodeBuffer): KNodeBuffer
    fun final(): KNodeBuffer
    fun getAuthTag(): KNodeBuffer
}
