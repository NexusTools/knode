@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeSocketAddress

internal class NodeJsOpaqueHandle(val raw: JsAny)

internal object NodeJsHelpers {
    fun activeEventLoop(): KNodeEventLoop? =
        KNodeEventLoop.currentOrNull()?.takeIf { it.isRunning }

    fun toJsValue(value: Any?): JsAny? = when (value) {
        null -> null
        is NodeJsOpaqueHandle -> value.raw
        is String -> NodeJsModuleBridge.fromString(value)
        is Boolean -> NodeJsModuleBridge.fromBoolean(value)
        is Int -> NodeJsModuleBridge.fromInt(value)
        is Double -> NodeJsModuleBridge.fromDouble(value)
        is Float -> NodeJsModuleBridge.fromDouble(value.toDouble())
        is Long -> NodeJsModuleBridge.fromDouble(value.toDouble())
        is Short -> NodeJsModuleBridge.fromInt(value.toInt())
        is Byte -> NodeJsModuleBridge.fromInt(value.toInt())
        is KNodeBuffer -> NodeJsModuleBridge.toUint8Array(value)
        is ByteArray -> NodeJsModuleBridge.bytesToUint8Array(value)
        is List<*> -> {
            val arr = NodeJsModuleBridge.newArray()
            for (item in value) NodeJsModuleBridge.arrayPush(arr, toJsValue(item))
            arr
        }
        is Map<*, *> -> {
            val obj = NodeJsModuleBridge.newObject()
            for (entry in value.entries) {
                NodeJsModuleBridge.setProp(obj, entry.key.toString(), toJsValue(entry.value))
            }
            obj
        }
        else -> NodeJsModuleBridge.fromString(value.toString())
    }

    fun fromJsValue(raw: JsAny?): Any? {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return null
        return when (NodeJsModuleBridge.typeOf(raw)) {
            "string" -> NodeJsModuleBridge.asString(raw)
            "boolean" -> NodeJsModuleBridge.asBoolean(raw)
            "number" -> NodeJsModuleBridge.asDouble(raw)
            else -> NodeJsOpaqueHandle(raw)
        }
    }

    fun toJsStringArray(list: List<String>): JsAny {
        val arr = NodeJsModuleBridge.newArray()
        for (item in list) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.fromString(item))
        }
        return arr
    }

    fun toJsStringArray(vararg items: String): JsAny {
        val arr = NodeJsModuleBridge.newArray()
        for (item in items) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.fromString(item))
        }
        return arr
    }

    fun toKotlinStringList(raw: JsAny?): List<String> {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return emptyList()
        val len = NodeJsModuleBridge.arrayLength(raw)
        return List(len) { i ->
            NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(raw, i)) ?: ""
        }
    }

    fun toJsStringMap(map: Map<String, String>): JsAny {
        val obj = NodeJsModuleBridge.newObject()
        for ((k, v) in map) {
            NodeJsModuleBridge.setProp(obj, k, NodeJsModuleBridge.fromString(v))
        }
        return obj
    }

    fun toKotlinStringMap(raw: JsAny?): Map<String, String> {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return emptyMap()
        val keys = NodeJsModuleBridge.objectKeys(raw)
        val out = linkedMapOf<String, String>()
        for (key in keys) {
            val v = NodeJsModuleBridge.getProp(raw, key)
            if (v != null && !NodeJsModuleBridge.isNullOrUndefined(v)) {
                out[key] = NodeJsModuleBridge.asString(v) ?: ""
            }
        }
        return out
    }

    fun toKNodeBufferAny(raw: JsAny?): KNodeBuffer {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return KNodeBuffer.EMPTY
        if (NodeJsModuleBridge.isBufferOrUint8Array(raw)) {
            return NodeJsModuleBridge.fromUint8Array(raw)
        }
        val text = NodeJsModuleBridge.asString(raw) ?: return KNodeBuffer.EMPTY
        return KNodeBuffer.from(text, KNodeBufferEncoding.UTF8)
    }

    fun emitterListenerDisposable(
        emitter: JsAny,
        event: String,
        jsListener: JsAny
    ): KNodeDisposable {
        NodeJsModuleBridge.call2(emitter, "on", NodeJsModuleBridge.fromString(event), jsListener)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    NodeJsModuleBridge.call2(
                        emitter,
                        "off",
                        NodeJsModuleBridge.fromString(event),
                        jsListener
                    )
                }
            }
        }
    }

    fun attachAbortSignal(signal: KNodeAbortSignal?, onAbort: () -> Unit): Pair<JsAny?, KNodeDisposable?> {
        if (signal == null) return null to null
        val g = NodeJsModuleBridge.globalThisObject()
        val ac = NodeJsModuleBridge.construct0(g, "AbortController")
        val jsSig = NodeJsModuleBridge.getProp(ac, "signal")
        if (signal.aborted) {
            val reason = signal.reason?.let { NodeJsModuleBridge.toJsError(it) }
            NodeJsModuleBridge.call1(ac, "abort", reason)
            onAbort()
            return jsSig to null
        }
        val disp = signal.addAbortListener { err ->
            NodeJsModuleBridge.call1(ac, "abort", NodeJsModuleBridge.toJsError(err))
            onAbort()
        }
        return jsSig to disp
    }

    fun mapStats(raw: JsAny): KNodeFsStats = KNodeFsStats(
        isFile = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isFile")) ?: false,
        isDirectory = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isDirectory")) ?: false,
        isSymbolicLink = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isSymbolicLink")) ?: false,
        isBlockDevice = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isBlockDevice")) ?: false,
        isCharacterDevice = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isCharacterDevice")) ?: false,
        isFifo = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isFIFO")) ?: false,
        isSocket = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isSocket")) ?: false,
        dev = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "dev"))?.toLong() ?: 0L,
        mode = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "mode")) ?: 0,
        nlink = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "nlink"))?.toLong() ?: 1L,
        uid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "uid")) ?: 0,
        gid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "gid")) ?: 0,
        rdev = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "rdev"))?.toLong() ?: 0L,
        size = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "size"))?.toLong() ?: 0L,
        blksize = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "blksize"))?.toLong() ?: 4096L,
        blocks = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "blocks"))?.toLong() ?: 0L,
        atimeMs = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "atimeMs")) ?: 0.0,
        mtimeMs = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "mtimeMs")) ?: 0.0,
        ctimeMs = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "ctimeMs")) ?: 0.0,
        birthtimeMs = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(raw, "birthtimeMs")) ?: 0.0
    )

    fun mapDirent(raw: JsAny, fallbackParent: String): KNodeFsDirent {
        val parentProp = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "parentPath"))
            ?: NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "path"))
            ?: fallbackParent
        return KNodeFsDirent(
            name = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "name")) ?: "",
            parentPath = parentProp,
            isFile = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isFile")) ?: false,
            isDirectory = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isDirectory")) ?: false,
            isSymbolicLink = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isSymbolicLink")) ?: false,
            isBlockDevice = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isBlockDevice")) ?: false,
            isCharacterDevice = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isCharacterDevice")) ?: false,
            isFifo = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isFIFO")) ?: false,
            isSocket = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(raw, "isSocket")) ?: false
        )
    }

    fun mapSocketAddress(raw: JsAny?): KNodeSocketAddress? {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return null
        if (NodeJsModuleBridge.typeOf(raw) == "string") {
            return KNodeSocketAddress(
                address = NodeJsModuleBridge.asString(raw) ?: "",
                family = "unix",
                port = 0
            )
        }
        return KNodeSocketAddress(
            address = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "address")) ?: "",
            family = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "family")) ?: "IPv4",
            port = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "port")) ?: 0
        )
    }
}
