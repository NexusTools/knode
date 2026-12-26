package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer

actual class TextDecoder actual constructor(
    label: String,
    actual override val fatal: Boolean,
    actual override val ignoreBOM: Boolean
) : KNodeTextDecoder {
    private val decoder = PureTextCodec.StreamDecoder(
        encoding = PureTextCodec.normalizeEncoding(label),
        fatal = fatal,
        ignoreBOM = ignoreBOM
    )

    actual override val encoding: String
        get() = decoder.encoding

    actual override fun decode(input: KNodeBuffer, stream: Boolean): String =
        decoder.decode(input.toByteArray(), stream)

    actual fun decode(input: ByteArray, stream: Boolean): String =
        decoder.decode(input, stream)
}
