@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:string_decoder`.
 */
class NodeJsStringDecoderModule : KNodeStringDecoderModule {
    private var cached: NodeStringDecoderExternal? = null

    private inline fun raw(): NodeStringDecoderExternal =
        cached ?: loadNodeBuiltin<NodeStringDecoderExternal>("node:string_decoder").also { cached = it }

    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder {
        val instance = mapNodeError {
            castJsAny<NodeStringDecoderInstanceExternal>(
                jsConstruct1(raw().StringDecoder, jsFromString(encoding.canonicalName))
            )
        }
        return NativeStringDecoder(encoding, instance)
    }

    private class NativeStringDecoder(
        override val encoding: KNodeBufferEncoding,
        private val raw: NodeStringDecoderInstanceExternal
    ) : KNodeStringDecoder {
        override fun write(buffer: KNodeBuffer): String =
            raw.write(kBufferToJsView(buffer))

        override fun end(buffer: KNodeBuffer?): String =
            if (buffer != null) raw.end(kBufferToJsView(buffer)) else raw.end()
    }
}
