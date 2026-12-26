package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer

actual class TextEncoder actual constructor() : KNodeTextEncoder {
    actual override val encoding: String = "utf-8"

    actual override fun encode(input: String): KNodeBuffer =
        KNodeBuffer.wrap(PureTextCodec.encodeUtf8(input))

    actual override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> =
        PureTextCodec.encodeIntoUtf8(source, destination)
}
