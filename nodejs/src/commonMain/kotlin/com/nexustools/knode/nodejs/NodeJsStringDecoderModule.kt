@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeStringDecoder
import com.nexustools.knode.api.KNodeStringDecoderModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:string_decoder`.
 */
class NodeJsStringDecoderModule : KNodeStringDecoderModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:string_decoder")
    }

    override fun createDecoder(encoding: KNodeBufferEncoding): KNodeStringDecoder {
        val raw = NodeJsModuleBridge.construct1(
            rawModule,
            "StringDecoder",
            NodeJsModuleBridge.fromString(encoding.canonicalName)
        )
        return NativeStringDecoder(encoding, raw)
    }

    private class NativeStringDecoder(
        override val encoding: KNodeBufferEncoding,
        private val raw: JsAny
    ) : KNodeStringDecoder {
        override fun write(buffer: KNodeBuffer): String =
            NodeJsModuleBridge.asString(
                NodeJsModuleBridge.call1(raw, "write", NodeJsModuleBridge.toUint8Array(buffer))
            ) ?: ""

        override fun end(buffer: KNodeBuffer?): String {
            val res = if (buffer != null) {
                NodeJsModuleBridge.call1(raw, "end", NodeJsModuleBridge.toUint8Array(buffer))
            } else {
                NodeJsModuleBridge.call0(raw, "end")
            }
            return NodeJsModuleBridge.asString(res) ?: ""
        }
    }
}
