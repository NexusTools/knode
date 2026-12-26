@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.zlib.KNodeZstdCodec
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web Compression Streams (`CompressionStream`/`DecompressionStream`) implementation for `node:zlib`.
 */
class WebZlibModule : KNodeZlibModule {
    override val constants: KNodeZlibConstants
        get() = KNodeZlibConstants

    override fun gzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = true, format = "gzip", input = buffer)

    override fun gzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.gzipSync (browser CompressionStream is async-only)")

    override fun gunzip(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = false, format = "gzip", input = buffer)

    override fun gunzipSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.gunzipSync (browser DecompressionStream is async-only)")

    override fun deflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = true, format = "deflate", input = buffer)

    override fun deflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.deflateSync (browser CompressionStream is async-only)")

    override fun inflate(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = false, format = "deflate", input = buffer)

    override fun inflateSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.inflateSync (browser DecompressionStream is async-only)")

    override fun deflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = true, format = "deflate-raw", input = buffer)

    override fun deflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.deflateRawSync (browser CompressionStream is async-only)")

    override fun inflateRaw(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        WebPlatformBridge.zlibTransformAll(compress = false, format = "deflate-raw", input = buffer)

    override fun inflateRawSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.inflateRawSync (browser DecompressionStream is async-only)")

    override fun brotliCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("zlib.brotliCompress is not supported by browser CompressionStream"))

    override fun brotliCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.brotliCompressSync is not supported in browser environments")

    override fun brotliDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("zlib.brotliDecompress is not supported by browser DecompressionStream"))

    override fun brotliDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        throw KNodeUnsupportedCapabilityException("zlib.brotliDecompressSync is not supported in browser environments")

    override fun zstdCompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        try {
            KNodePromise.resolve(zstdCompressSync(buffer, options), WebHelpers.activeEventLoop())
        } catch (t: Throwable) {
            KNodePromise.reject(t, WebHelpers.activeEventLoop())
        }

    override fun zstdCompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(
            KNodeZstdCodec.compress(
                input = buffer.toByteArray(),
                level = options.level,
                dictionary = options.dictionary?.toByteArray(),
                params = options.params
            )
        )

    override fun zstdDecompress(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodePromise<KNodeBuffer> =
        try {
            KNodePromise.resolve(zstdDecompressSync(buffer, options), WebHelpers.activeEventLoop())
        } catch (t: Throwable) {
            KNodePromise.reject(t, WebHelpers.activeEventLoop())
        }

    override fun zstdDecompressSync(buffer: KNodeBuffer, options: KNodeZlibOptions): KNodeBuffer =
        KNodeBuffer.wrap(
            KNodeZstdCodec.decompress(
                input = buffer.toByteArray(),
                dictionary = options.dictionary?.toByteArray(),
                params = options.params,
                maxOutputLength = options.maxOutputLength
            )
        )

    override fun createGzip(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createCompressionStream("gzip"), options.chunkSize)

    override fun createGunzip(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createDecompressionStream("gzip"), options.chunkSize)

    override fun createDeflate(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createCompressionStream("deflate"), options.chunkSize)

    override fun createInflate(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createDecompressionStream("deflate"), options.chunkSize)

    override fun createDeflateRaw(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createCompressionStream("deflate-raw"), options.chunkSize)

    override fun createInflateRaw(options: KNodeZlibOptions): KNodeTransform =
        WebCompressionTransform(WebPlatformBridge.createDecompressionStream("deflate-raw"), options.chunkSize)

    override fun createBrotliCompress(options: KNodeZlibOptions): KNodeTransform =
        throw KNodeUnsupportedCapabilityException("zlib.createBrotliCompress is not supported by browser CompressionStream")

    override fun createBrotliDecompress(options: KNodeZlibOptions): KNodeTransform =
        throw KNodeUnsupportedCapabilityException("zlib.createBrotliDecompress is not supported by browser DecompressionStream")

    override fun createZstdCompress(options: KNodeZlibOptions): KNodeTransform =
        WebZstdTransform(compress = true, options = options)

    override fun createZstdDecompress(options: KNodeZlibOptions): KNodeTransform =
        WebZstdTransform(compress = false, options = options)

    private class WebCompressionTransform(
        rawStream: JsAny,
        override var highWaterMark: Int
    ) : KNodeTransform {
        private val writer: JsAny = WebPlatformBridge.call0(WebPlatformBridge.getProp(rawStream, "writable")!!, "getWriter")!!
        private val reader: JsAny = WebPlatformBridge.call0(WebPlatformBridge.getProp(rawStream, "readable")!!, "getReader")!!
        private val outputQueue = ArrayDeque<KNodeBuffer>()
        private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
        private val endListeners = mutableListOf<() -> Unit>()
        private val drainListeners = mutableListOf<() -> Unit>()
        private val finishListeners = mutableListOf<() -> Unit>()
        private val errorListeners = mutableListOf<(Throwable) -> Unit>()
        private val closeListeners = mutableListOf<() -> Unit>()
        private var endedFlag = false
        private var finishedFlag = false
        private var pausedFlag = false
        private var disposedFlag = false
        private var totalRead = 0L
        private var totalWritten = 0L
        private val readerDoneResolvers = KNodePromise.withResolvers<Unit>(WebHelpers.activeEventLoop())

        init {
            pumpOutput()
        }

        private fun pumpOutput() {
            val p = WebPlatformBridge.call0(reader, "read")!!
            WebPlatformBridge.promiseToKNode(p, syscall = "zlib_read") { it!! }.then(
                onFulfilled = { res ->
                    val done = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(res, "done")) ?: false
                    if (done) {
                        endedFlag = true
                        readerDoneResolvers.resolve(Unit)
                        for (l in endListeners.toList()) l()
                    } else {
                        val v = WebPlatformBridge.getProp(res, "value")
                        if (v != null && !WebPlatformBridge.isNullOrUndefined(v)) {
                            val buf = WebHelpers.toKNodeBufferAny(v)
                            totalRead += buf.length
                            if (!pausedFlag && dataListeners.isNotEmpty()) {
                                for (l in dataListeners.toList()) l(buf)
                            } else {
                                outputQueue.addLast(buf)
                            }
                        }
                        pumpOutput()
                    }
                },
                onRejected = { err ->
                    readerDoneResolvers.reject(err)
                    for (l in errorListeners.toList()) l(err)
                }
            )
        }

        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isReadable: Boolean get() = !endedFlag && !disposedFlag
        override val isPaused: Boolean get() = pausedFlag
        override val isEnded: Boolean get() = endedFlag
        override val bytesRead: Long get() = totalRead
        override val isWritable: Boolean get() = !finishedFlag && !disposedFlag
        override val isFinished: Boolean get() = finishedFlag
        override val bytesWritten: Long get() = totalWritten
        override val isDisposed: Boolean get() = disposedFlag

        override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> {
            totalWritten += chunk.length
            val wp = WebPlatformBridge.call1(writer, "write", WebPlatformBridge.toUint8Array(chunk))!!
            return WebPlatformBridge.promiseToKNode(wp, syscall = "zlib_write") {
                drainOutputQueue()
            }
        }

        override fun flushTransform(): KNodePromise<KNodeBuffer?> {
            if (!finishedFlag) {
                finishedFlag = true
                val cp = WebPlatformBridge.call0(writer, "close")!!
                return WebPlatformBridge.promiseToKNode(cp, syscall = "zlib_close") { Unit }
                    .thenCompose { readerDoneResolvers.promise }
                    .then { drainOutputQueue() }
            }
            return readerDoneResolvers.promise.then { drainOutputQueue() }
        }

        private fun drainOutputQueue(): KNodeBuffer? {
            if (outputQueue.isEmpty()) return null
            val list = List(outputQueue.size) { outputQueue.removeFirst() }
            return KNodeBuffer.concat(list)
        }

        override fun write(buffer: KNodeBuffer): Boolean {
            totalWritten += buffer.length
            WebPlatformBridge.call1(writer, "write", WebPlatformBridge.toUint8Array(buffer))
            return buffer.length < highWaterMark
        }

        override fun flush(): KNodePromise<Unit> =
            WebPlatformBridge.promiseToKNode(WebPlatformBridge.getProp(writer, "ready")!!, syscall = "zlib_flush") {
                for (l in drainListeners.toList()) l()
            }

        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
            val writePromise = if (finalBuffer != null && finalBuffer.length > 0) {
                totalWritten += finalBuffer.length
                WebPlatformBridge.promiseToKNode(
                    WebPlatformBridge.call1(writer, "write", WebPlatformBridge.toUint8Array(finalBuffer))!!,
                    syscall = "zlib_write"
                ) { Unit }
            } else {
                KNodePromise.resolve(Unit)
            }
            return writePromise.thenCompose {
                finishedFlag = true
                val cp = WebPlatformBridge.call0(writer, "close")!!
                WebPlatformBridge.promiseToKNode(cp, syscall = "zlib_close") { Unit }
            }.thenCompose {
                readerDoneResolvers.promise
            }.then {
                for (l in finishListeners.toList()) l()
            }
        }

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
            if (outputQueue.isEmpty()) return KNodePromise.resolve(null)
            val first = outputQueue.removeFirst()
            return if (first.length > maxBytes) {
                outputQueue.addFirst(first.subarray(maxBytes, first.length))
                KNodePromise.resolve(first.subarray(0, maxBytes))
            } else {
                KNodePromise.resolve(first)
            }
        }

        override fun readAll(): KNodePromise<KNodeBuffer> =
            readerDoneResolvers.promise.then { drainOutputQueue() ?: KNodeBuffer.EMPTY }

        override fun pause(): KNodeReadable {
            pausedFlag = true
            return this
        }

        override fun resume(): KNodeReadable {
            pausedFlag = false
            while (outputQueue.isNotEmpty() && !pausedFlag) {
                val c = outputQueue.removeFirst()
                for (l in dataListeners.toList()) l(c)
            }
            return this
        }

        override fun unshift(buffer: KNodeBuffer) {
            if (buffer.length > 0) outputQueue.addFirst(buffer)
        }

        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
            val resolvers = KNodePromise.withResolvers<Long>(WebHelpers.activeEventLoop())
            var transferred = 0L
            onData { chunk ->
                transferred += chunk.length
                destination.write(chunk)
            }
            onEnd {
                if (endDestination) {
                    destination.end().then(
                        onFulfilled = { resolvers.resolve(transferred) },
                        onRejected = { err -> resolvers.reject(err) }
                    )
                } else {
                    resolvers.resolve(transferred)
                }
            }
            onError { err -> resolvers.reject(err) }
            return resolvers.promise
        }

        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
            dataListeners.add(listener)
            while (outputQueue.isNotEmpty()) {
                listener(outputQueue.removeFirst())
            }
            return disp(dataListeners, listener)
        }

        override fun onEnd(listener: () -> Unit): KNodeDisposable {
            if (endedFlag) {
                listener()
                return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
            }
            endListeners.add(listener)
            return disp(endListeners, listener)
        }

        override fun onDrain(listener: () -> Unit): KNodeDisposable {
            drainListeners.add(listener)
            return disp(drainListeners, listener)
        }

        override fun onFinish(listener: () -> Unit): KNodeDisposable {
            if (finishedFlag) {
                listener()
                return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
            }
            finishListeners.add(listener)
            return disp(finishListeners, listener)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            errorListeners.add(listener)
            return disp(errorListeners, listener)
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            closeListeners.add(listener)
            return disp(closeListeners, listener)
        }

        override fun close(): KNodePromise<Unit> {
            dispose()
            return KNodePromise.resolve(Unit)
        }

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                WebPlatformBridge.call0(reader, "cancel")
                WebPlatformBridge.call0(writer, "abort")
                for (l in closeListeners.toList()) l()
            }
        }

        private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    list.remove(item)
                }
            }
        }
    }

    private inner class WebZstdTransform(
        private val compress: Boolean,
        private val options: KNodeZlibOptions
    ) : KNodeTransform {
        private val inputChunks = mutableListOf<ByteArray>()
        private val outputQueue = ArrayDeque<KNodeBuffer>()
        private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
        private val endListeners = mutableListOf<() -> Unit>()
        private val drainListeners = mutableListOf<() -> Unit>()
        private val finishListeners = mutableListOf<() -> Unit>()
        private val errorListeners = mutableListOf<(Throwable) -> Unit>()
        private val closeListeners = mutableListOf<() -> Unit>()
        private var endedFlag = false
        private var finishedFlag = false
        private var pausedFlag = false
        private var disposedFlag = false
        private var emittedAny = false
        private var totalRead = 0L
        private var totalWritten = 0L
        private var failureError: Throwable? = null

        override var highWaterMark: Int = options.chunkSize
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isReadable: Boolean get() = !disposedFlag && (!endedFlag || outputQueue.isNotEmpty())
        override val isPaused: Boolean get() = pausedFlag
        override val isEnded: Boolean get() = endedFlag
        override val bytesRead: Long get() = totalRead
        override val isWritable: Boolean get() = !finishedFlag && !disposedFlag
        override val isFinished: Boolean get() = finishedFlag
        override val bytesWritten: Long get() = totalWritten
        override val isDisposed: Boolean get() = disposedFlag

        override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> {
            if (disposedFlag) {
                return KNodePromise.reject(
                    KNodeException("Zstd transform stream is disposed", code = "ERR_STREAM_DESTROYED"),
                    WebHelpers.activeEventLoop()
                )
            }
            if (chunk.length == 0) {
                return KNodePromise.resolve(null, WebHelpers.activeEventLoop())
            }
            val raw = chunk.toByteArray()
            totalWritten += raw.size.toLong()
            return if (compress) {
                try {
                    val compressed = zstdCompressSync(KNodeBuffer.wrap(raw), options)
                    emittedAny = true
                    totalRead += compressed.length.toLong()
                    KNodePromise.resolve(compressed, WebHelpers.activeEventLoop())
                } catch (t: Throwable) {
                    KNodePromise.reject(t, WebHelpers.activeEventLoop())
                }
            } else {
                inputChunks.add(raw)
                KNodePromise.resolve(null, WebHelpers.activeEventLoop())
            }
        }

        override fun flushTransform(): KNodePromise<KNodeBuffer?> {
            if (disposedFlag) {
                return KNodePromise.reject(
                    KNodeException("Zstd transform stream is disposed", code = "ERR_STREAM_DESTROYED"),
                    WebHelpers.activeEventLoop()
                )
            }
            val merged = mergeInputChunks()
            return try {
                val out = if (compress) {
                    if (merged.isEmpty() && emittedAny) {
                        KNodeBuffer.EMPTY
                    } else {
                        emittedAny = true
                        zstdCompressSync(KNodeBuffer.wrap(merged), options)
                    }
                } else {
                    if (merged.isEmpty()) KNodeBuffer.EMPTY else zstdDecompressSync(KNodeBuffer.wrap(merged), options)
                }
                if (out.length > 0) {
                    totalRead += out.length.toLong()
                    KNodePromise.resolve(out, WebHelpers.activeEventLoop())
                } else {
                    KNodePromise.resolve(null, WebHelpers.activeEventLoop())
                }
            } catch (t: Throwable) {
                KNodePromise.reject(t, WebHelpers.activeEventLoop())
            }
        }

        override fun write(buffer: KNodeBuffer): Boolean {
            if (disposedFlag || finishedFlag) {
                throw KNodeException("Cannot write after stream end", code = "ERR_STREAM_WRITE_AFTER_END")
            }
            if (buffer.length > 0) {
                inputChunks.add(buffer.toByteArray())
                totalWritten += buffer.length.toLong()
            }
            return buffer.length < highWaterMark
        }

        override fun flush(): KNodePromise<Unit> {
            val loop = WebHelpers.activeEventLoop()
            if (disposedFlag || finishedFlag) {
                return KNodePromise.reject(
                    KNodeException("Zstd transform stream is destroyed", code = "ERR_STREAM_DESTROYED"),
                    loop
                )
            }
            if (compress && inputChunks.isNotEmpty()) {
                val merged = mergeInputChunks()
                try {
                    val out = zstdCompressSync(KNodeBuffer.wrap(merged), options)
                    emittedAny = true
                    emitOutput(out)
                } catch (t: Throwable) {
                    failureError = t
                    for (l in errorListeners.toList()) l(t)
                    return KNodePromise.reject(t, loop)
                }
            }
            for (l in drainListeners.toList()) l()
            return KNodePromise.resolve(Unit, loop)
        }

        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
            val loop = WebHelpers.activeEventLoop()
            if (disposedFlag) {
                return KNodePromise.reject(
                    KNodeException("Zstd transform stream is disposed", code = "ERR_STREAM_DESTROYED"),
                    loop
                )
            }
            if (finalBuffer != null && finalBuffer.length > 0) {
                inputChunks.add(finalBuffer.toByteArray())
                totalWritten += finalBuffer.length.toLong()
            }
            finishedFlag = true
            val merged = mergeInputChunks()
            try {
                val out = if (compress) {
                    if (merged.isEmpty() && emittedAny) {
                        KNodeBuffer.EMPTY
                    } else {
                        emittedAny = true
                        zstdCompressSync(KNodeBuffer.wrap(merged), options)
                    }
                } else {
                    if (merged.isEmpty()) KNodeBuffer.EMPTY else zstdDecompressSync(KNodeBuffer.wrap(merged), options)
                }
                if (out.length > 0) {
                    emitOutput(out)
                }
                endedFlag = true
                for (l in finishListeners.toList()) l()
                for (l in endListeners.toList()) l()
                return KNodePromise.resolve(Unit, loop)
            } catch (t: Throwable) {
                failureError = t
                endedFlag = true
                for (l in errorListeners.toList()) l(t)
                return KNodePromise.reject(t, loop)
            }
        }

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
            val loop = WebHelpers.activeEventLoop()
            if (outputQueue.isEmpty()) return KNodePromise.resolve(null, loop)
            val first = outputQueue.removeFirst()
            return if (first.length > maxBytes) {
                outputQueue.addFirst(first.subarray(maxBytes, first.length))
                KNodePromise.resolve(first.subarray(0, maxBytes), loop)
            } else {
                KNodePromise.resolve(first, loop)
            }
        }

        override fun readAll(): KNodePromise<KNodeBuffer> {
            val loop = WebHelpers.activeEventLoop()
            failureError?.let { return KNodePromise.reject(it, loop) }
            if (disposedFlag && !endedFlag) {
                return KNodePromise.reject(
                    KNodeException("Zstd transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE"),
                    loop
                )
            }
            if (endedFlag) {
                return KNodePromise.resolve(drainOutputQueue() ?: KNodeBuffer.EMPTY, loop)
            }
            val resolvers = KNodePromise.withResolvers<KNodeBuffer>(loop)
            val collected = mutableListOf<KNodeBuffer>()
            drainOutputQueue()?.let { collected.add(it) }
            var settled = false
            var dataDisp: KNodeDisposable? = null
            var endDisp: KNodeDisposable? = null
            var errDisp: KNodeDisposable? = null
            var closeDisp: KNodeDisposable? = null
            fun cleanup() {
                dataDisp?.dispose()
                endDisp?.dispose()
                errDisp?.dispose()
                closeDisp?.dispose()
            }
            dataDisp = onData { chunk ->
                if (!settled) collected.add(chunk)
            }
            endDisp = onEnd {
                if (!settled) {
                    settled = true
                    drainOutputQueue()?.let { collected.add(it) }
                    cleanup()
                    resolvers.resolve(if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected))
                }
            }
            errDisp = onError { err ->
                if (!settled) {
                    settled = true
                    cleanup()
                    resolvers.reject(err)
                }
            }
            closeDisp = onClose {
                if (!settled) {
                    settled = true
                    cleanup()
                    val err = failureError ?: KNodeException(
                        "Zstd transform stream closed before completion",
                        code = "ERR_STREAM_PREMATURE_CLOSE"
                    )
                    resolvers.reject(err)
                }
            }
            resume()
            return resolvers.promise
        }

        override fun pause(): KNodeReadable {
            pausedFlag = true
            return this
        }

        override fun resume(): KNodeReadable {
            pausedFlag = false
            while (outputQueue.isNotEmpty() && !pausedFlag) {
                val c = outputQueue.removeFirst()
                for (l in dataListeners.toList()) l(c)
            }
            return this
        }

        override fun unshift(buffer: KNodeBuffer) {
            if (buffer.length > 0) outputQueue.addFirst(buffer)
        }

        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
            val loop = WebHelpers.activeEventLoop()
            failureError?.let { return KNodePromise.reject(it, loop) }
            val resolvers = KNodePromise.withResolvers<Long>(loop)
            var settled = false
            var transferred = 0L
            onData { chunk ->
                if (!settled) {
                    transferred += chunk.length.toLong()
                    destination.write(chunk)
                }
            }
            onEnd {
                if (!settled) {
                    settled = true
                    if (endDestination) {
                        destination.end().then(
                            onFulfilled = { resolvers.resolve(transferred) },
                            onRejected = { err -> resolvers.reject(err) }
                        )
                    } else {
                        resolvers.resolve(transferred)
                    }
                }
            }
            onError { err ->
                if (!settled) {
                    settled = true
                    resolvers.reject(err)
                }
            }
            resume()
            return resolvers.promise
        }

        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
            dataListeners.add(listener)
            if (!pausedFlag) {
                while (outputQueue.isNotEmpty()) {
                    listener(outputQueue.removeFirst())
                }
            }
            return disp(dataListeners, listener)
        }

        override fun onEnd(listener: () -> Unit): KNodeDisposable {
            if (endedFlag) {
                listener()
                return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
            }
            endListeners.add(listener)
            return disp(endListeners, listener)
        }

        override fun onDrain(listener: () -> Unit): KNodeDisposable {
            drainListeners.add(listener)
            return disp(drainListeners, listener)
        }

        override fun onFinish(listener: () -> Unit): KNodeDisposable {
            if (finishedFlag) {
                listener()
                return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
            }
            finishListeners.add(listener)
            return disp(finishListeners, listener)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            errorListeners.add(listener)
            return disp(errorListeners, listener)
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            closeListeners.add(listener)
            return disp(closeListeners, listener)
        }

        override fun close(): KNodePromise<Unit> {
            dispose()
            return KNodePromise.resolve(Unit, WebHelpers.activeEventLoop())
        }

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                finishedFlag = true
                inputChunks.clear()
                outputQueue.clear()
                for (l in closeListeners.toList()) l()
            }
        }

        private fun emitOutput(buf: KNodeBuffer) {
            totalRead += buf.length.toLong()
            if (!pausedFlag && dataListeners.isNotEmpty()) {
                for (l in dataListeners.toList()) l(buf)
            } else {
                outputQueue.addLast(buf)
            }
        }

        private fun drainOutputQueue(): KNodeBuffer? {
            if (outputQueue.isEmpty()) return null
            val list = List(outputQueue.size) { outputQueue.removeFirst() }
            return KNodeBuffer.concat(list)
        }

        private fun mergeInputChunks(): ByteArray {
            if (inputChunks.isEmpty()) return ByteArray(0)
            val total = inputChunks.sumOf { it.size }
            val merged = ByteArray(total)
            var off = 0
            for (c in inputChunks) {
                c.copyInto(merged, off)
                off += c.size
            }
            inputChunks.clear()
            return merged
        }

        private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    list.remove(item)
                }
            }
        }
    }
}
