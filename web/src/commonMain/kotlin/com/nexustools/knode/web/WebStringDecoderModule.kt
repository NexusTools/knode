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
        private val base64Pending = ByteArray(2)
        private var base64PendingLen: Int = 0

        override fun write(buffer: KNodeBuffer): String {
            if (buffer.length == 0) return ""
            textDecoder?.let { return it.decode(buffer, stream = true) }
            if (encoding == KNodeBufferEncoding.BASE64 || encoding == KNodeBufferEncoding.BASE64URL) {
                return writeBase64(buffer)
            }
            return buffer.toString(encoding)
        }

        override fun end(buffer: KNodeBuffer?): String {
            val sb = StringBuilder()
            if (textDecoder != null) {
                if (buffer != null && buffer.length > 0) {
                    sb.append(textDecoder.decode(buffer, stream = true))
                }
                sb.append(textDecoder.decode(KNodeBuffer.EMPTY, stream = false))
                return sb.toString()
            }
            if (buffer != null && buffer.length > 0) {
                sb.append(write(buffer))
            }
            if ((encoding == KNodeBufferEncoding.BASE64 || encoding == KNodeBufferEncoding.BASE64URL) &&
                base64PendingLen > 0
            ) {
                sb.append(KNodeBuffer.wrap(base64Pending, 0, base64PendingLen).toString(encoding))
                base64PendingLen = 0
            }
            return sb.toString()
        }

        private fun writeBase64(buffer: KNodeBuffer): String {
            val total = base64PendingLen + buffer.length
            val completeBytes = (total / 3) * 3
            if (completeBytes == 0) {
                for (i in 0 until buffer.length) {
                    base64Pending[base64PendingLen++] = buffer[i]
                }
                return ""
            }
            val combined = ByteArray(completeBytes)
            var outIdx = 0
            for (i in 0 until base64PendingLen) {
                combined[outIdx++] = base64Pending[i]
            }
            val takeFromBuffer = completeBytes - base64PendingLen
            for (i in 0 until takeFromBuffer) {
                combined[outIdx++] = buffer[i]
            }
            base64PendingLen = 0
            for (i in takeFromBuffer until buffer.length) {
                base64Pending[base64PendingLen++] = buffer[i]
            }
            return KNodeBuffer.wrap(combined).toString(encoding)
        }
    }
}
