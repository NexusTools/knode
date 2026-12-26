@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("TextEncoder")
private external class JsNativeTextEncoder {
    val encoding: String
    fun encode(input: String): Uint8Array
    fun encodeInto(source: String, destination: Uint8Array): dynamic
}

actual class TextEncoder private constructor(
    internal val raw: JsAny
) : KNodeTextEncoder {
    private val native: JsNativeTextEncoder = raw.unsafeCast<JsNativeTextEncoder>()

    actual constructor() : this((JsNativeTextEncoder() as Any).unsafeCast<JsAny>())

    actual override val encoding: String get() = native.encoding

    actual override fun encode(input: String): KNodeBuffer {
        val u8 = native.encode(input)
        val i8 = Int8Array(u8.buffer, u8.byteOffset, u8.byteLength)
        return KNodeBuffer.wrap(i8.unsafeCast<ByteArray>())
    }

    actual override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> {
        val i8 = destination.backing.unsafeCast<Int8Array>()
        val view = Uint8Array(i8.buffer, i8.byteOffset + destination.byteOffset, destination.length)
        val res = native.encodeInto(source, view)
        val read = (res.read as Number).toInt()
        val written = (res.written as Number).toInt()
        return read to written
    }
}
