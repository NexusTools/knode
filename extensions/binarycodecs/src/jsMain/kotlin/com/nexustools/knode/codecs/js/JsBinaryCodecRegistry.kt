@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryCodecRegistryStore
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("BinaryCodecRegistry")
class JsBinaryCodecRegistry private constructor() {
    companion object {
        @JsStatic
        val registrySymbol: dynamic = js("Symbol.for('nexustools.binarycodecs.registry')")

        @JsStatic
        fun register(typeKey: dynamic, codec: JsBinaryCodec) {
            if (typeKey == null || typeKey === undefined) {
                throw IllegalArgumentException("typeKey must not be null or undefined")
            }
            if (!JsBinaryCodecsBridge.jsHasFunction(codec, "encode") ||
                !JsBinaryCodecsBridge.jsHasFunction(codec, "decode")
            ) {
                throw IllegalArgumentException("codec must implement encode(value) and decode(value)")
            }
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.jsCodecs.set(typeKey, codec)
        }

        @JsStatic
        fun unregister(typeKey: dynamic) {
            if (typeKey == null || typeKey === undefined) return
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.jsCodecs.delete(typeKey)
        }

        @JsStatic
        fun hasCodec(typeKey: dynamic): Boolean {
            if (typeKey == null || typeKey === undefined) return false
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            return reg.jsCodecs.has(typeKey) as Boolean
        }

        @JsStatic
        fun codecFor(typeKey: dynamic): JsBinaryCodec? {
            if (typeKey == null || typeKey === undefined) return null
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            val found = reg.jsCodecs.get(typeKey)
            return if (found == null || found === undefined) null else found.unsafeCast<JsBinaryCodec>()
        }

        @JsStatic
        fun encode(value: dynamic, typeKey: dynamic = undefined): JsBinaryValue? {
            if (value == null || value === undefined) return null
            val resolvedKey: dynamic = if (typeKey != null && typeKey !== undefined) {
                typeKey
            } else {
                value.constructor
            }
            val codec = codecFor(resolvedKey) ?: return null
            val encoded: dynamic = codec.asDynamic().encode(value)
            return if (encoded is JsBinaryValue) {
                encoded as JsBinaryValue
            } else {
                JsBinaryValue(JsBinaryValueCodec.toBinaryValue(encoded))
            }
        }

        @JsStatic
        fun decode(typeKey: dynamic, value: JsBinaryValue?): dynamic {
            if (value == null || value.isNull) return null
            val codec = codecFor(typeKey) ?: return null
            return codec.decode(value)
        }

        @JsStatic
        fun clear() {
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.jsCodecs.clear()
        }
    }
}
