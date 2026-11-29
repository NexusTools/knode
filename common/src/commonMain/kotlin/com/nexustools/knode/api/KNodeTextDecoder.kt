package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WHATWG `TextDecoder` contract exposed by `util.createTextDecoder`.
 */
interface KNodeTextDecoder {
    val encoding: String
    val fatal: Boolean
    val ignoreBOM: Boolean

    fun decode(input: KNodeBuffer = KNodeBuffer.EMPTY, stream: Boolean = false): String
}
