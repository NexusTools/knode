@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.buffer.KNodeBuffer
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("TextDecoder")
private external class JsNativeTextDecoder(label: String, options: dynamic) {
    val encoding: String
    val fatal: Boolean
    val ignoreBOM: Boolean
    fun decode(input: Uint8Array, options: dynamic): String
}

actual class TextDecoder private constructor(
    internal val raw: JsAny
) : KNodeTextDecoder {
    private val native: JsNativeTextDecoder = raw.unsafeCast<JsNativeTextDecoder>()

    actual constructor(label: String, fatal: Boolean, ignoreBOM: Boolean) : this(
        createRaw(label, fatal, ignoreBOM)
    )

    actual override val encoding: String get() = native.encoding
    actual override val fatal: Boolean get() = native.fatal
    actual override val ignoreBOM: Boolean get() = native.ignoreBOM

    actual override fun decode(input: KNodeBuffer, stream: Boolean): String {
        val opts = js("({})")
        opts.stream = stream
        return try {
            native.decode(KNodeJsInterop.bufferToUint8Array(input).unsafeCast<Uint8Array>(), opts)
        } catch (t: Throwable) {
            throw TypeError(t.message ?: "TextDecoder decode error", cause = t)
        }
    }

    actual fun decode(input: ByteArray, stream: Boolean): String {
        val opts = js("({})")
        opts.stream = stream
        return try {
            native.decode(KNodeJsInterop.bytesToUint8Array(input).unsafeCast<Uint8Array>(), opts)
        } catch (t: Throwable) {
            throw TypeError(t.message ?: "TextDecoder decode error", cause = t)
        }
    }

    private companion object {
        fun createRaw(label: String, fatal: Boolean, ignoreBOM: Boolean): JsAny {
            val opts = js("({})")
            opts.fatal = fatal
            opts.ignoreBOM = ignoreBOM
            return try {
                (JsNativeTextDecoder(label, opts) as Any).unsafeCast<JsAny>()
            } catch (t: Throwable) {
                throw RangeError(t.message ?: "Invalid encoding label '$label'", cause = t)
            }
        }
    }
}
