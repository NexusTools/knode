@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * 1:1 lazy wrapper over Node.js `node:zlib`.
 */
class NodeJsZlibModule : KNodeZlibModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:zlib")
    }

    override val constants: KNodeZlibConstants
        get() = KNodeZlibConstants

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("gzip", buffer, options, brotli = false)

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("gzipSync", buffer, options, brotli = false)

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("gunzip", buffer, options, brotli = false)

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("gunzipSync", buffer, options, brotli = false)

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("deflate", buffer, options, brotli = false)

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("deflateSync", buffer, options, brotli = false)

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("inflate", buffer, options, brotli = false)

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("inflateSync", buffer, options, brotli = false)

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("deflateRaw", buffer, options, brotli = false)

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("deflateRawSync", buffer, options, brotli = false)

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("inflateRaw", buffer, options, brotli = false)

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("inflateRawSync", buffer, options, brotli = false)

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("brotliCompress", buffer, options, brotli = true)

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("brotliCompressSync", buffer, options, brotli = true)

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        callAsync("brotliDecompress", buffer, options, brotli = true)

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        callSync("brotliDecompressSync", buffer, options, brotli = true)

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createGzip", buildOptions(options, brotli = false))!!)

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createGunzip", buildOptions(options, brotli = false))!!)

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createDeflate", buildOptions(options, brotli = false))!!)

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createInflate", buildOptions(options, brotli = false))!!)

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createDeflateRaw", buildOptions(options, brotli = false))!!)

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createInflateRaw", buildOptions(options, brotli = false))!!)

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createBrotliCompress", buildOptions(options, brotli = true))!!)

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(NodeJsModuleBridge.call1(rawModule, "createBrotliDecompress", buildOptions(options, brotli = true))!!)

    private fun callAsync(
        method: String,
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        brotli: Boolean
    ): KNodePromise<KNodeBuffer> {
        val opts = buildOptions(options, brotli)
        val u8 = NodeJsModuleBridge.toUint8Array(buffer)
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb -> NodeJsModuleBridge.call3(rawModule, method, u8, opts, cb) },
            mapper = { NodeJsHelpers.toKNodeBufferAny(it) }
        )
    }

    private fun callSync(
        method: String,
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        brotli: Boolean
    ): KNodeBuffer {
        val opts = buildOptions(options, brotli)
        val u8 = NodeJsModuleBridge.toUint8Array(buffer)
        val raw = NodeJsModuleBridge.call2(rawModule, method, u8, opts)
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    private fun buildOptions(options: KNodeZlibOptions, brotli: Boolean): JsAny {
        val obj = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(obj, "chunkSize", NodeJsModuleBridge.fromInt(options.chunkSize))
        if (!brotli) {
            NodeJsModuleBridge.setProp(obj, "flush", NodeJsModuleBridge.fromInt(options.flush))
            NodeJsModuleBridge.setProp(obj, "finishFlush", NodeJsModuleBridge.fromInt(options.finishFlush))
            NodeJsModuleBridge.setProp(obj, "windowBits", NodeJsModuleBridge.fromInt(options.windowBits))
            NodeJsModuleBridge.setProp(obj, "level", NodeJsModuleBridge.fromInt(options.level))
            NodeJsModuleBridge.setProp(obj, "memLevel", NodeJsModuleBridge.fromInt(options.memLevel))
            NodeJsModuleBridge.setProp(obj, "strategy", NodeJsModuleBridge.fromInt(options.strategy))
            options.dictionary?.let {
                NodeJsModuleBridge.setProp(obj, "dictionary", NodeJsModuleBridge.toUint8Array(it))
            }
        }
        return obj
    }
}
