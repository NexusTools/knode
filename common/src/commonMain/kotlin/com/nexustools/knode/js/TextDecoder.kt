package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer

/**
 * WHATWG `TextDecoder` built-in class.
 */
expect class TextDecoder(
    label: String = "utf-8",
    fatal: Boolean = false,
    ignoreBOM: Boolean = false
) : KNodeTextDecoder {
    override val encoding: String
    override val fatal: Boolean
    override val ignoreBOM: Boolean

    override fun decode(input: KNodeBuffer, stream: Boolean): String

    fun decode(input: ByteArray, stream: Boolean = false): String
}
