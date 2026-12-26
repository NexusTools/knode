@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("() => new globalThis.TextEncoder()")
private external fun wNewTextEncoder(): JsAny

@JsFun("(e) => e.encoding")
private external fun wTeEncoding(e: JsAny): String

@JsFun("(e, s) => e.encode(s)")
private external fun wTeEncode(e: JsAny, s: String): JsAny

@JsFun("(e, s, u8) => { const r = e.encodeInto(s, u8); return [r.read | 0, r.written | 0]; }")
private external fun wTeEncodeInto(e: JsAny, s: String, u8: JsAny): JsAny

actual class TextEncoder private constructor(
    internal val raw: JsAny
) : KNodeTextEncoder {
    actual constructor() : this(wNewTextEncoder())

    actual override val encoding: String get() = wTeEncoding(raw)

    actual override fun encode(input: String): KNodeBuffer =
        KNodeJsInterop.uint8ArrayToBuffer(wTeEncode(raw, input))

    actual override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> {
        val u8 = KNodeJsInterop.bufferToUint8Array(destination)
        val res = wTeEncodeInto(raw, source, u8)
        val read = KNodeJsInterop.asDouble(KNodeJsInterop.arrayGet(res, 0))?.toInt() ?: 0
        val written = KNodeJsInterop.asDouble(KNodeJsInterop.arrayGet(res, 1))?.toInt() ?: 0
        if (written > 0) {
            val bytes = KNodeJsInterop.uint8ArrayToBytes(u8)
            val count = minOf(written, destination.length)
            for (i in 0 until count) {
                destination[i] = bytes[i]
            }
        }
        return read to written
    }
}
