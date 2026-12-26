@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("(label, fatal, ignoreBOM) => new globalThis.TextDecoder(label, { fatal, ignoreBOM })")
private external fun wNewTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny

@JsFun("(d) => d.encoding")
private external fun wTdEncoding(d: JsAny): String

@JsFun("(d) => Boolean(d.fatal)")
private external fun wTdFatal(d: JsAny): Boolean

@JsFun("(d) => Boolean(d.ignoreBOM)")
private external fun wTdIgnoreBom(d: JsAny): Boolean

@JsFun("(d, u8, stream) => d.decode(u8, { stream })")
private external fun wTdDecode(d: JsAny, u8: JsAny, stream: Boolean): String

actual class TextDecoder private constructor(
    internal val raw: JsAny
) : KNodeTextDecoder {
    actual constructor(label: String, fatal: Boolean, ignoreBOM: Boolean) : this(
        createRaw(label, fatal, ignoreBOM)
    )

    actual override val encoding: String get() = wTdEncoding(raw)
    actual override val fatal: Boolean get() = wTdFatal(raw)
    actual override val ignoreBOM: Boolean get() = wTdIgnoreBom(raw)

    actual override fun decode(input: KNodeBuffer, stream: Boolean): String =
        try {
            wTdDecode(raw, KNodeJsInterop.bufferToUint8Array(input), stream)
        } catch (ex: JsException) {
            throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
        }

    actual fun decode(input: ByteArray, stream: Boolean): String =
        try {
            wTdDecode(raw, KNodeJsInterop.bytesToUint8Array(input), stream)
        } catch (ex: JsException) {
            throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
        }

    private companion object {
        fun createRaw(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny =
            try {
                wNewTextDecoder(label, fatal, ignoreBOM)
            } catch (ex: JsException) {
                throw KNodeJsInterop.mapJsException(ex, "ERR_RANGE_ERROR")
            }
    }
}
