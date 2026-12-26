package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WHATWG `TextEncoder` built-in class.
 */
expect class TextEncoder() : KNodeTextEncoder {
    override val encoding: String

    override fun encode(input: String): KNodeBuffer

    override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int>
}
