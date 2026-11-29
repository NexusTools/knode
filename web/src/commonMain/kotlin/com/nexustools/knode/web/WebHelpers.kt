@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class WebOpaqueHandle(val raw: JsAny)

internal object WebHelpers {
    fun activeEventLoop(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it.isRunning }

    fun toJsValue(value: Any?): JsAny? = when (value) {
        null -> null
        is WebOpaqueHandle -> value.raw
        is String -> WebPlatformBridge.fromString(value)
        is Boolean -> WebPlatformBridge.fromBoolean(value)
        is Int -> WebPlatformBridge.fromInt(value)
        is Double -> WebPlatformBridge.fromDouble(value)
        is Float -> WebPlatformBridge.fromDouble(value.toDouble())
        is Long -> WebPlatformBridge.fromDouble(value.toDouble())
        is Short -> WebPlatformBridge.fromInt(value.toInt())
        is Byte -> WebPlatformBridge.fromInt(value.toInt())
        is KNodeBuffer -> WebPlatformBridge.toUint8Array(value)
        is ByteArray -> WebPlatformBridge.bytesToUint8Array(value)
        is List<*> -> {
            val arr = WebPlatformBridge.newArray()
            for (item in value) WebPlatformBridge.arrayPush(arr, toJsValue(item))
            arr
        }
        is Map<*, *> -> {
            val obj = WebPlatformBridge.newObject()
            for (entry in value.entries) {
                WebPlatformBridge.setProp(obj, entry.key.toString(), toJsValue(entry.value))
            }
            obj
        }
        else -> WebPlatformBridge.fromString(value.toString())
    }

    fun toKNodeBufferAny(raw: JsAny?): KNodeBuffer {
        if (raw == null || WebPlatformBridge.isNullOrUndefined(raw)) return KNodeBuffer.EMPTY
        if (WebPlatformBridge.isUint8Array(raw)) {
            return WebPlatformBridge.fromUint8Array(raw)
        }
        val text = WebPlatformBridge.asString(raw) ?: return KNodeBuffer.EMPTY
        return KNodeBuffer.from(text, KNodeBufferEncoding.UTF8)
    }

    fun toKotlinStringList(raw: JsAny?): List<String> {
        if (raw == null || WebPlatformBridge.isNullOrUndefined(raw)) return emptyList()
        val len = WebPlatformBridge.arrayLength(raw)
        return List(len) { i -> WebPlatformBridge.asString(WebPlatformBridge.arrayGet(raw, i)) ?: "" }
    }

    fun toJsStringArray(list: List<String>): JsAny {
        val arr = WebPlatformBridge.newArray()
        for (item in list) {
            WebPlatformBridge.arrayPush(arr, WebPlatformBridge.fromString(item))
        }
        return arr
    }

    fun toJsStringMap(map: Map<String, String>): JsAny {
        val obj = WebPlatformBridge.newObject()
        for ((k, v) in map) {
            WebPlatformBridge.setProp(obj, k, WebPlatformBridge.fromString(v))
        }
        return obj
    }

    fun formatArgs(args: Array<out Any?>): String =
        args.joinToString(" ") { formatSingleArg(it) }

    fun formatSingleArg(value: Any?): String = when (value) {
        null -> "null"
        is KNodeBuffer -> "<Buffer ${value.toString(KNodeBufferEncoding.HEX)}>"
        else -> value.toString()
    }
}
