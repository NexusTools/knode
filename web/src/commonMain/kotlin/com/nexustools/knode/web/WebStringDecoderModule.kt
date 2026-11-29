package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Browser `node:string_decoder` backed by streaming WHATWG [KNodeTextDecoder] and [KNodeBuffer].
 */
class WebStringDecoderModule : KNodeStringDecoderModule {
    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder =
        BrowserStringDecoder(encoding)

    private class BrowserStringDecoder(
        override val encoding: KNodeBufferEncoding
    ) : KNodeStringDecoder {
        private val textDecoder: KNodeTextDecoder? = when (encoding) {
            KNodeBufferEncoding.UTF8 -> WebUtilTextCodec.createTextDecoder("utf-8", fatal = false, ignoreBOM = true)
            KNodeBufferEncoding.UTF16LE -> WebUtilTextCodec.createTextDecoder("utf-16le", fatal = false, ignoreBOM = true)
            else -> null
        }

        override fun write(buffer: KNodeBuffer): String =
            textDecoder?.decode(buffer, stream = true) ?: buffer.toString(encoding)

        override fun end(buffer: KNodeBuffer?): String {
            val dec = textDecoder ?: return buffer?.toString(encoding) ?: ""
            return dec.decode(buffer ?: KNodeBuffer.EMPTY, stream = false)
        }
    }
}
