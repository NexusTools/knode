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
    private enum class CodecKind {
        ZLIB,
        BROTLI,
        ZSTD
    }

    private var cached: NodeZlibExternal? = null

    private inline fun raw(): NodeZlibExternal =
        cached ?: loadNodeBuiltin<NodeZlibExternal>("node:zlib").also { cached = it }

    override val constants: KNodeZlibConstants
        get() = KNodeZlibConstants

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().gzip(u8, opts, cb) }

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().gzipSync(u8, opts) }

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().gunzip(u8, opts, cb) }

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().gunzipSync(u8, opts) }

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().deflate(u8, opts, cb) }

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().deflateSync(u8, opts) }

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().inflate(u8, opts, cb) }

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().inflateSync(u8, opts) }

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().deflateRaw(u8, opts, cb) }

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().deflateRawSync(u8, opts) }

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZLIB) { u8, opts, cb -> raw().inflateRaw(u8, opts, cb) }

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZLIB) { u8, opts -> raw().inflateRawSync(u8, opts) }

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.BROTLI) { u8, opts, cb -> raw().brotliCompress(u8, opts, cb) }

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.BROTLI) { u8, opts -> raw().brotliCompressSync(u8, opts) }

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.BROTLI) { u8, opts, cb -> raw().brotliDecompress(u8, opts, cb) }

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.BROTLI) { u8, opts -> raw().brotliDecompressSync(u8, opts) }

    override fun zstdCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZSTD, isCompress = true) { u8, opts, cb -> raw().zstdCompress(u8, opts, cb) }

    override fun zstdCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZSTD, isCompress = true) { u8, opts -> raw().zstdCompressSync(u8, opts) }

    override fun zstdDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        zlibAsync(buffer, options, CodecKind.ZSTD, isCompress = false) { u8, opts, cb -> raw().zstdDecompress(u8, opts, cb) }

    override fun zstdDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        zlibSync(buffer, options, CodecKind.ZSTD, isCompress = false) { u8, opts -> raw().zstdDecompressSync(u8, opts) }

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createGzip(buildOptions(options, CodecKind.ZLIB)) })

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createGunzip(buildOptions(options, CodecKind.ZLIB)) })

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createDeflate(buildOptions(options, CodecKind.ZLIB)) })

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createInflate(buildOptions(options, CodecKind.ZLIB)) })

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createDeflateRaw(buildOptions(options, CodecKind.ZLIB)) })

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createInflateRaw(buildOptions(options, CodecKind.ZLIB)) })

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createBrotliCompress(buildOptions(options, CodecKind.BROTLI)) })

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createBrotliDecompress(buildOptions(options, CodecKind.BROTLI)) })

    override fun createZstdCompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createZstdCompress(buildOptions(options, CodecKind.ZSTD, isCompress = true)) })

    override fun createZstdDecompress(options: KNodeZlibOptions): KNodeTransform =
        NodeJsTransformAdapter(mapNodeError { raw().createZstdDecompress(buildOptions(options, CodecKind.ZSTD, isCompress = false)) })

    private inline fun zlibAsync(
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        kind: CodecKind,
        isCompress: Boolean = true,
        crossinline call: (JsAny, NodeZlibOptionsExternal, JsAny) -> Unit
    ): KNodePromise<KNodeBuffer> {
        val opts = buildOptions(options, kind, isCompress)
        val u8 = kBufferToJsView(buffer)
        return jsCallbackPromise(
            invoke = { cb -> call(u8, opts, cb) },
            mapper = { jsViewToKBuffer(it!!) }
        )
    }

    private inline fun zlibSync(
        buffer: KNodeBuffer,
        options: KNodeZlibOptions,
        kind: CodecKind,
        isCompress: Boolean = true,
        call: (JsAny, NodeZlibOptionsExternal) -> JsAny
    ): KNodeBuffer = mapNodeError {
        jsViewToKBuffer(call(kBufferToJsView(buffer), buildOptions(options, kind, isCompress)))
    }

    private fun buildOptions(options: KNodeZlibOptions, kind: CodecKind, isCompress: Boolean = true): NodeZlibOptionsExternal {
        val obj = newJsObjectAs<NodeZlibOptionsExternal>()
        obj.chunkSize = options.chunkSize
        options.maxOutputLength?.let { obj.maxOutputLength = it }
        when (kind) {
            CodecKind.ZLIB -> {
                obj.flush = options.flush
                obj.finishFlush = options.finishFlush
                obj.windowBits = options.windowBits
                obj.level = options.level
                obj.memLevel = options.memLevel
                obj.strategy = options.strategy
                options.dictionary?.let { obj.dictionary = kBufferToJsView(it) }
            }
            CodecKind.BROTLI -> {
                if (options.params.isNotEmpty()) {
                    val paramsObj = newJsObject()
                    for ((k, v) in options.params) {
                        jsSetProp(paramsObj, k.toString(), jsFromInt(v))
                    }
                    obj.params = paramsObj
                }
            }
            CodecKind.ZSTD -> {
                if (isCompress) {
                    if (options.flush in KNodeZlibConstants.ZSTD_e_continue..KNodeZlibConstants.ZSTD_e_end) {
                        obj.flush = options.flush
                    }
                    if (options.finishFlush in KNodeZlibConstants.ZSTD_e_continue..KNodeZlibConstants.ZSTD_e_end) {
                        obj.finishFlush = options.finishFlush
                    }
                }
                options.dictionary?.let { obj.dictionary = kBufferToJsView(it) }
                val hasLevelOverride = isCompress &&
                    options.level != KNodeZlibConstants.Z_DEFAULT_COMPRESSION &&
                    KNodeZlibConstants.ZSTD_c_compressionLevel !in options.params
                if (options.params.isNotEmpty() || hasLevelOverride) {
                    val paramsObj = newJsObject()
                    for ((k, v) in options.params) {
                        jsSetProp(paramsObj, k.toString(), jsFromInt(v))
                    }
                    if (hasLevelOverride) {
                        jsSetProp(
                            paramsObj,
                            KNodeZlibConstants.ZSTD_c_compressionLevel.toString(),
                            jsFromInt(options.level)
                        )
                    }
                    obj.params = paramsObj
                }
            }
        }
        return obj
    }
}
