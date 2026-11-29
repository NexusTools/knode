package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Incremental multi-byte character decoder returned by `string_decoder.createDecoder`.
 */
interface KNodeStringDecoder {
    val encoding: KNodeBufferEncoding

    fun write(buffer: KNodeBuffer): String
    fun end(buffer: KNodeBuffer? = null): String
}
