@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeZlibModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.promise.KNodePromise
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
}
