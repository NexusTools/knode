@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:zlib`.
 */
class NodeJsZlibModule : KNodeZlibModule {
    private var cached: NodeZlibExternal? = null

    private inline fun raw(): NodeZlibExternal =
        cached ?: loadNodeBuiltin<NodeZlibExternal>("node:zlib").also { cached = it }

    override val constants: KNodeZlibConstants
        get() = KNodeZlibConstants

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().gzip(u8, opts, cb) }

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().gzipSync(u8, opts) }

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().gunzip(u8, opts, cb) }

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().gunzipSync(u8, opts) }

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().deflate(u8, opts, cb) }

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().deflateSync(u8, opts) }

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().inflate(u8, opts, cb) }

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().inflateSync(u8, opts) }

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().deflateRaw(u8, opts, cb) }

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().deflateRawSync(u8, opts) }

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = false) { u8, opts, cb -> raw().inflateRaw(u8, opts, cb) }

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = false) { u8, opts -> raw().inflateRawSync(u8, opts) }

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = true) { u8, opts, cb -> raw().brotliCompress(u8, opts, cb) }

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = true) { u8, opts -> raw().brotliCompressSync(u8, opts) }

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, brotli = true) { u8, opts, cb -> raw().brotliDecompress(u8, opts, cb) }

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, brotli = true) { u8, opts -> raw().brotliDecompressSync(u8, opts) }

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createGzip(buildOptions(options, brotli = false)) })

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createGunzip(buildOptions(options, brotli = false)) })

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createDeflate(buildOptions(options, brotli = false)) })

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createInflate(buildOptions(options, brotli = false)) })

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createDeflateRaw(buildOptions(options, brotli = false)) })

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createInflateRaw(buildOptions(options, brotli = false)) })

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createBrotliCompress(buildOptions(options, brotli = true)) })

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createBrotliDecompress(buildOptions(options, brotli = true)) })

    private inline fun zlibAsync(
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        brotli: Boolean,
        crossinline call: (JsAny, NodeZlibOptionsExternal, JsAny) -> Unit
    ): KNodePromise<KNodeBuffer> {
        val opts = buildOptions(options, brotli)
        val u8 = kBufferToJsView(buffer)
        return jsCallbackPromise(
            invoke = { cb -> call(u8, opts, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )
    }

    private inline fun zlibSync(
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        brotli: Boolean,
        call: (JsAny, NodeZlibOptionsExternal) -> JsAny
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(call(kBufferToJsView(buffer), buildOptions(options, brotli)))
    }

    private fun buildOptions(options: KNodeZlibOptions, brotli: Boolean): NodeZlibOptionsExternal {
        val obj = newJsObjectAs<NodeZlibOptionsExternal>()
        obj.chunkSize = options.chunkSize
        if (!brotli) {
            obj.flush = options.flush
            obj.finishFlush = options.finishFlush
            obj.windowBits = options.windowBits
            obj.level = options.level
            obj.memLevel = options.memLevel
            obj.strategy = options.strategy
            options.dictionary?.let { obj.dictionary = kBufferToJsView(it) }
        }
        return obj
    }
}
