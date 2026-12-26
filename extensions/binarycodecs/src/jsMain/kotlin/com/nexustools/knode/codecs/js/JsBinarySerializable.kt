@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("BinarySerializable")
class JsBinarySerializable private constructor() {
    companion object {
        @JsStatic
        val symbol: dynamic = js("Symbol.for('nexustools.binarycodecs.serializable')")

        @JsStatic
        fun mark(target: dynamic, codec: JsBinaryCodec? = null): dynamic {
            if (target == null || target === undefined) {
                throw IllegalArgumentException("target must not be null or undefined")
            }
            target[symbol] = true
            if (codec != null) {
                JsBinaryCodecRegistry.register(target, codec)
            }
            return target
        }

        @JsStatic
        fun isMarked(target: dynamic): Boolean {
            if (target == null || target === undefined) return false
            if (target[symbol] == true) return true
            val ctor = target.constructor
            return ctor != null && ctor !== undefined && ctor[symbol] == true
        }

        @JsStatic
        fun codecFor(target: dynamic): JsBinaryCodec? {
            if (target == null || target === undefined) return null
            val direct = JsBinaryCodecRegistry.codecFor(target)
            if (direct != null) return direct
            val ctor: dynamic = target.constructor
            return if (ctor != null && ctor !== undefined) JsBinaryCodecRegistry.codecFor(ctor) else null
        }
    }
}
