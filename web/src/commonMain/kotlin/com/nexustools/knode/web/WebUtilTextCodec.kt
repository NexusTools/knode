@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.buffer.KNodeBuffer
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `TextEncoder` and `TextDecoder` factory for browser targets.
 */
object WebUtilTextCodec {
    fun createTextEncoder(): KNodeTextEncoder =
        BrowserTextEncoder(WebPlatformBridge.createTextEncoder())

    fun createTextDecoder(
        label: String = "utf-8",
        fatal: Boolean = false,
        ignoreBOM: Boolean = false
    ): KNodeTextDecoder = BrowserTextDecoder(WebPlatformBridge.createTextDecoder(label, fatal, ignoreBOM))

    private class BrowserTextEncoder(private val raw: JsAny) : KNodeTextEncoder {
        override val encoding: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "encoding")) ?: "utf-8"

        override fun encode(input: String): KNodeBuffer {
            val u8 = WebPlatformBridge.call1(raw, "encode", WebPlatformBridge.fromString(input))!!
            return WebPlatformBridge.fromUint8Array(u8)
        }

        override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> =
            WebPlatformBridge.encodeIntoBuffer(raw, source, destination)
    }

    private class BrowserTextDecoder(private val raw: JsAny) : KNodeTextDecoder {
        override val encoding: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "encoding")) ?: "utf-8"

        override val fatal: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "fatal")) ?: false

        override val ignoreBOM: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "ignoreBOM")) ?: false

        override fun decode(input: KNodeBuffer, stream: Boolean): String {
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "stream", WebPlatformBridge.fromBoolean(stream))
            return WebPlatformBridge.asString(
                WebPlatformBridge.call2(raw, "decode", WebPlatformBridge.toUint8Array(input), opts)
            ) ?: ""
        }
    }
}
