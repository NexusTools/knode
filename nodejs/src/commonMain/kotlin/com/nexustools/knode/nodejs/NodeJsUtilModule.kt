@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeUtilInspectOptions
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:util`.
 */
class NodeJsUtilModule : KNodeUtilModule {
    private var cached: NodeUtilExternal? = null

    private inline fun raw(): NodeUtilExternal =
        cached ?: loadNodeBuiltin<NodeUtilExternal>("node:util").also { cached = it }

    override fun format(format: String, vararg args: Any?): String =
        utilFormatVariadic(raw(), format, args)

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String {
        val opts = newJsObjectAs<NodeUtilInspectOptionsExternal>().apply {
            showHidden = options.showHidden
            options.depth?.let { depth = it }
            colors = options.colors
            compact = options.compact
            sorted = options.sorted
            maxArrayLength = options.maxArrayLength
            maxStringLength = options.maxStringLength
        }
        return raw().inspect(NodeJsHelpers.toJsValue(value), opts)
    }

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        raw().isDeepStrictEqual(
            NodeJsHelpers.toJsValue(val1, longAsBigInt = true),
            NodeJsHelpers.toJsValue(val2, longAsBigInt = true)
        )

    override fun getSystemErrorName(err: Int): String =
        raw().getSystemErrorName(err)

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> {
        val jsMap = raw().getSystemErrorMap() ?: return emptyMap()
        val entries = jsArrayFromIterable(jsMap.entries()) ?: return emptyMap()
        val len = jsArrayLength(entries)
        val out = linkedMapOf<Int, Pair<String, String>>()
        for (i in 0 until len) {
            val pair = jsArrayGet(entries, i) ?: continue
            val errno = jsAsInt(jsArrayGet(pair, 0)) ?: continue
            val valArr = jsArrayGet(pair, 1) ?: continue
            val name = jsAsString(jsArrayGet(valArr, 0)) ?: ""
            val desc = jsAsString(jsArrayGet(valArr, 1)) ?: ""
            out[errno] = name to desc
        }
        return out
    }

    override fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): KNodeTextDecoder {
        val opts = newJsObjectAs<NodeTextDecoderOptionsExternal>().apply {
            this.fatal = fatal
            this.ignoreBOM = ignoreBOM
        }
        val dec = mapNodeError { castJsAny<NodeTextDecoderExternal>(jsConstruct2(raw().TextDecoder, jsFromString(label), opts)) }
        return NativeTextDecoder(dec)
    }

    override fun createTextEncoder(): KNodeTextEncoder =
        NativeTextEncoder(castJsAny(jsConstruct0(raw().TextEncoder)))

    override fun stripVTControlCharacters(str: String): String =
        raw().stripVTControlCharacters(str)

    private class NativeTextDecoder(private val raw: NodeTextDecoderExternal) : KNodeTextDecoder {
        override val encoding: String
            get() = raw.encoding ?: "utf-8"

        override val fatal: Boolean
            get() = raw.fatal

        override val ignoreBOM: Boolean
            get() = raw.ignoreBOM

        override fun decode(input: KNodeBuffer, stream: Boolean): String {
            val opts = newJsObjectAs<NodeTextDecodeOptionsExternal>().apply { this.stream = stream }
            return mapNodeError { raw.decode(kBufferToJsView(input), opts) }
        }
    }

    private class NativeTextEncoder(private val raw: NodeTextEncoderExternal) : KNodeTextEncoder {
        override val encoding: String
            get() = raw.encoding ?: "utf-8"

        override fun encode(input: String): KNodeBuffer =
            jsViewToKBuffer(raw.encode(input))

        override fun encodeInto(source: String, destination: KNodeBuffer): Pair<Int, Int> {
            val view = allocReadTargetView(destination, 0, destination.length)
            val res = raw.encodeInto(source, view)
            commitReadTargetView(view, res.written, destination, 0)
            return res.read to res.written
        }
    }
}
