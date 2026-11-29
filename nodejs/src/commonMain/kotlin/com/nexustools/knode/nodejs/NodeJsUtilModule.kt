@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeUtilInspectOptions
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:util`.
 */
class NodeJsUtilModule : KNodeUtilModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:util")
    }

    override fun format(format: String, vararg args: Any?): String {
        val arr = NodeJsModuleBridge.newArray()
        NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.fromString(format))
        for (arg in args) {
            NodeJsModuleBridge.arrayPush(arr, NodeJsHelpers.toJsValue(arg))
        }
        return NodeJsModuleBridge.asString(NodeJsModuleBridge.callApply(rawModule, "format", arr)) ?: ""
    }

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "showHidden", NodeJsModuleBridge.fromBoolean(options.showHidden))
        options.depth?.let { NodeJsModuleBridge.setProp(opts, "depth", NodeJsModuleBridge.fromInt(it)) }
        NodeJsModuleBridge.setProp(opts, "colors", NodeJsModuleBridge.fromBoolean(options.colors))
        NodeJsModuleBridge.setProp(opts, "compact", NodeJsModuleBridge.fromBoolean(options.compact))
        NodeJsModuleBridge.setProp(opts, "sorted", NodeJsModuleBridge.fromBoolean(options.sorted))
        NodeJsModuleBridge.setProp(opts, "maxArrayLength", NodeJsModuleBridge.fromInt(options.maxArrayLength))
        NodeJsModuleBridge.setProp(opts, "maxStringLength", NodeJsModuleBridge.fromInt(options.maxStringLength))
        return NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call2(rawModule, "inspect", NodeJsHelpers.toJsValue(value), opts)
        ) ?: ""
    }

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call2(rawModule, "isDeepStrictEqual", NodeJsHelpers.toJsValue(val1), NodeJsHelpers.toJsValue(val2))
        ) ?: false

    override fun getSystemErrorName(err: Int): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "getSystemErrorName", NodeJsModuleBridge.fromInt(err))
        ) ?: "UNKNOWN"

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> {
        val jsMap = NodeJsModuleBridge.call0(rawModule, "getSystemErrorMap") ?: return emptyMap()
        val g = NodeJsModuleBridge.globalThisObject()
        val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
        val entries = NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(jsMap, "entries"))
            ?: return emptyMap()
        val len = NodeJsModuleBridge.arrayLength(entries)
        val out = linkedMapOf<Int, Pair<String, String>>()
        for (i in 0 until len) {
            val pair = NodeJsModuleBridge.arrayGet(entries, i) ?: continue
            val errno = NodeJsModuleBridge.asInt(NodeJsModuleBridge.arrayGet(pair, 0)) ?: continue
            val valArr = NodeJsModuleBridge.arrayGet(pair, 1) ?: continue
            val name = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(valArr, 0)) ?: ""
            val desc = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(valArr, 1)) ?: ""
            out[errno] = name to desc
        }
        return out
    }

    override fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): KNodeTextDecoder {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "fatal", NodeJsModuleBridge.fromBoolean(fatal))
        NodeJsModuleBridge.setProp(opts, "ignoreBOM", NodeJsModuleBridge.fromBoolean(ignoreBOM))
        val raw = NodeJsModuleBridge.construct2(rawModule, "TextDecoder", NodeJsModuleBridge.fromString(label), opts)
        return NativeTextDecoder(raw)
    }

    override fun createTextEncoder(): KNodeTextEncoder {
        val raw = NodeJsModuleBridge.construct0(rawModule, "TextEncoder")
        return NativeTextEncoder(raw)
    }

    override fun stripVTControlCharacters(str: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "stripVTControlCharacters", NodeJsModuleBridge.fromString(str))
        ) ?: str

    private class NativeTextDecoder(private val raw: JsAny) : KNodeTextDecoder {
        override val encoding: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "encoding")) ?: "utf-8"

        override val fatal: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "fatal")) ?: false

        override val ignoreBOM: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "ignoreBOM")) ?: false

        override fun decode(input: KNodeBuffer, stream: Boolean): String {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "stream", NodeJsModuleBridge.fromBoolean(stream))
            return NodeJsModuleBridge.asString(
                NodeJsModuleBridge.call2(raw, "decode", NodeJsModuleBridge.toUint8Array(input), opts)
            ) ?: ""
        }
    }

    private class NativeTextEncoder(private val raw: JsAny) : KNodeTextEncoder {
        override val encoding: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "encoding")) ?: "utf-8"

        override fun encode(input: String): KNodeBuffer {
            val u8 = NodeJsModuleBridge.call1(raw, "encode", NodeJsModuleBridge.fromString(input))!!
            return NodeJsModuleBridge.fromUint8Array(u8)
        }

        override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> {
            val u8 = NodeJsModuleBridge.bytesToUint8Array(ByteArray(destination.length), 0, destination.length)
            val res = NodeJsModuleBridge.call2(raw, "encodeInto", NodeJsModuleBridge.fromString(source), u8)!!
            val read = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(res, "read")) ?: 0
            val written = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(res, "written")) ?: 0
            if (written > 0) {
                NodeJsModuleBridge.copyUint8ArrayInto(u8, destination, 0)
            }
            return read to written
        }
    }
}
