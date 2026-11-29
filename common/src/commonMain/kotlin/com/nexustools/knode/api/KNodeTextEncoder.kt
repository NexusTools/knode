package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WHATWG `TextEncoder` contract exposed by `util.createTextEncoder`.
 */
interface KNodeTextEncoder {
    val encoding: String

    fun encode(input: String = ""): KNodeBuffer
    fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int>
}
