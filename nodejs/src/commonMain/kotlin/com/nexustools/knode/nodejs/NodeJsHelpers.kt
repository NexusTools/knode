@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeSocketAddress
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class NodeJsOpaqueHandle(val raw: JsAny)

internal object NodeJsHelpers {
    fun activeEventLoop(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it.isRunning }

    private class IdentityPair(val kt: Any, val js: JsAny)
    private class JsIdentityPair(val js: JsAny, val kt: Any)

    fun toJsValue(value: Any?, longAsBigInt: Boolean = false): JsAny? =
        toJsValueInternal(value, longAsBigInt, null)

    private fun toJsValueInternal(
        value: Any?,
        longAsBigInt: Boolean,
        seen: MutableList<IdentityPair>?
    ): JsAny? = when (value) {
        null -> null
        is NodeJsOpaqueHandle -> value.raw
        is String -> jsFromString(value)
        is Boolean -> jsFromBoolean(value)
        is Int -> jsFromInt(value)
        is Double -> jsFromDouble(value)
        is Float -> jsFromDouble(value.toDouble())
        is Long -> if (longAsBigInt) jsBigInt(value.toString()) else jsFromDouble(value.toDouble())
        is Short -> jsFromInt(value.toInt())
        is Byte -> jsFromInt(value.toInt())
        is KNodeBuffer -> kBufferToJsView(value)
        is ByteArray -> bytesToJsView(value)
        is List<*> -> {
            val activeSeen = seen ?: mutableListOf()
            for (entry in activeSeen) {
                if (entry.kt === value) return entry.js
            }
            val arr = newJsArray()
            activeSeen.add(IdentityPair(value, arr))
            for (item in value) jsArrayPush(arr, toJsValueInternal(item, longAsBigInt, activeSeen))
            arr
        }
        is Map<*, *> -> {
            val activeSeen = seen ?: mutableListOf()
            for (entry in activeSeen) {
                if (entry.kt === value) return entry.js
            }
            val obj = newJsObject()
            activeSeen.add(IdentityPair(value, obj))
            for (entry in value.entries) {
                jsSetProp(obj, entry.key.toString(), toJsValueInternal(entry.value, longAsBigInt, activeSeen))
            }
            obj
        }
        else -> jsFromString(value.toString())
    }

    fun fromJsValue(raw: JsAny?): Any? {
        if (raw == null || jsIsNullOrUndefined(raw)) return null
        return when (jsTypeOf(raw)) {
            "string" -> jsAsString(raw)
            "boolean" -> jsAsBoolean(raw)
            "number" -> jsAsDouble(raw)
            else -> NodeJsOpaqueHandle(raw)
        }
    }

    fun fromJsStructuredValue(raw: JsAny?): Any? =
        fromJsStructuredValueInternal(raw, null)

    private fun fromJsStructuredValueInternal(
        raw: JsAny?,
        seen: MutableList<JsIdentityPair>?
    ): Any? {
        if (raw == null || jsIsNullOrUndefined(raw)) return null
        return when (jsTypeOf(raw)) {
            "string" -> jsAsString(raw)
            "boolean" -> jsAsBoolean(raw)
            "number" -> {
                val d = jsAsDouble(raw) ?: return null
                val i = d.toInt()
                if (d.isFinite() && i.toDouble() == d && (d != 0.0 || 1.0 / d > 0.0)) i else d
            }
            else -> when {
                jsIsUint8Array(raw) -> jsViewToKBuffer(raw)
                jsIsArray(raw) -> {
                    val activeSeen = seen ?: mutableListOf()
                    for (entry in activeSeen) {
                        if (jsStrictEquals(entry.js, raw)) return entry.kt
                    }
                    val len = jsArrayLength(raw)
                    val out = ArrayList<Any?>(len)
                    activeSeen.add(JsIdentityPair(raw, out))
                    for (i in 0 until len) {
                        out.add(fromJsStructuredValueInternal(jsArrayGet(raw, i), activeSeen))
                    }
                    out
                }
                jsTypeOf(raw) == "object" -> {
                    val activeSeen = seen ?: mutableListOf()
                    for (entry in activeSeen) {
                        if (jsStrictEquals(entry.js, raw)) return entry.kt
                    }
                    val out = linkedMapOf<String, Any?>()
                    activeSeen.add(JsIdentityPair(raw, out))
                    for (k in jsObjectKeys(raw)) {
                        out[k] = fromJsStructuredValueInternal(jsGetProp(raw, k), activeSeen)
                    }
                    out
                }
                else -> NodeJsOpaqueHandle(raw)
            }
        }
    }

    fun toJsStringArray(list: List<String>): JsAny {
        val arr = newJsArray()
        for (item in list) {
            jsArrayPush(arr, jsFromString(item))
        }
        return arr
    }

    fun toJsStringArray(vararg items: String): JsAny {
        val arr = newJsArray()
        for (item in items) {
            jsArrayPush(arr, jsFromString(item))
        }
        return arr
    }

    fun toKotlinStringList(raw: JsAny?): List<String> = nodeToKotlinStringList(raw)

    fun toJsStringMap(map: Map<String, String>): JsAny {
        val obj = newJsObject()
        for ((k, v) in map) {
            jsSetProp(obj, k, jsFromString(v))
        }
        return obj
    }

    fun toKotlinStringMap(raw: JsAny?): Map<String, String> {
        if (raw == null || jsIsNullOrUndefined(raw)) return emptyMap()
        val keys = jsObjectKeys(raw)
        val out = linkedMapOf<String, String>()
        for (key in keys) {
            val v = jsGetProp(raw, key)
            if (v != null && !jsIsNullOrUndefined(v)) {
                out[key] = jsAsString(v) ?: ""
            }
        }
        return out
    }

    fun toKNodeBufferAny(raw: JsAny?): KNodeBuffer {
        if (raw == null || jsIsNullOrUndefined(raw)) return KNodeBuffer.EMPTY
        if (jsIsUint8Array(raw)) {
            return jsViewToKBuffer(raw)
        }
        val text = jsAsString(raw) ?: return KNodeBuffer.EMPTY
        return KNodeBuffer.from(text, KNodeBufferEncoding.UTF8)
    }

    fun emitterListenerDisposable(
        emitter: NodeEventEmitterExternal,
        event: String,
        jsListener: JsAny
    ): KNodeDisposable {
        emitter.on(event, jsListener)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    emitter.off(event, jsListener)
                }
            }
        }
    }

    fun attachAbortSignal(signal: KNodeAbortSignal?, onAbort: () -> Unit): Pair<JsAny?, KNodeDisposable?> {
        if (signal == null) return null to null
        val ac = jsNewAbortController()
        val jsSig = ac.signal
        if (signal.aborted) {
            val reason = signal.reason
            if (reason != null) ac.abort(toJsError(reason)) else ac.abort()
            onAbort()
            return jsSig to null
        }
        val disp = signal.addAbortListener { err ->
            ac.abort(toJsError(err))
            onAbort()
        }
        return jsSig to disp
    }

    fun mapStats(raw: JsAny): KNodeFsStats = mapStatsFast(raw)

    fun mapDirent(raw: NodeFsDirentExternal, fallbackParent: String): KNodeFsDirent = KNodeFsDirent(
        name = raw.name ?: "",
        parentPath = raw.parentPath ?: raw.path ?: fallbackParent,
        isFile = raw.isFile(),
        isDirectory = raw.isDirectory(),
        isSymbolicLink = raw.isSymbolicLink(),
        isBlockDevice = raw.isBlockDevice(),
        isCharacterDevice = raw.isCharacterDevice(),
        isFifo = raw.isFIFO(),
        isSocket = raw.isSocket()
    )

    fun mapSocketAddress(raw: JsAny?): KNodeSocketAddress? {
        if (raw == null || jsIsNullOrUndefined(raw)) return null
        if (jsTypeOf(raw) == "string") {
            return KNodeSocketAddress(
                address = jsAsString(raw) ?: "",
                family = "unix",
                port = 0
            )
        }
        val addr = castJsAny<NodeSocketAddressExternal>(raw)
        return KNodeSocketAddress(
            address = addr.address ?: "",
            family = addr.family ?: "IPv4",
            port = jsAsInt(addr.port) ?: 0
        )
    }
}
