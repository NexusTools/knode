@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebReadableStreamReader
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.api.KNodeWebWritableStreamWriter
import com.nexustools.knode.api.KNodeWebstreamsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:stream/web`.
 */
class NodeJsWebStreamsModule : KNodeWebstreamsModule {
    private var cached: NodeWebStreamsExternal? = null

    private inline fun raw(): NodeWebStreamsExternal =
        cached ?: loadNodeBuiltin<NodeWebStreamsExternal>("node:stream/web").also { cached = it }

    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream {
        if (underlyingSource == null) {
            return NativeReadableStream(castJsAny(jsConstruct0(raw().ReadableStream)))
        }
        val src = newJsObjectAs<NodeWebReadableSourceExternal>().apply {
            start = jsFn1Ret { ctrl ->
                val c = castJsAny<NodeWebStreamControllerExternal>(ctrl!!)
                toJsPromiseOrNull(
                    underlyingSource.start(
                        enqueue = { buf -> c.enqueue(kBufferToJsView(buf)) },
                        close = { c.close() },
                        error = { err -> c.error(toJsError(err)) }
                    )
                )
            }
            pull = jsFn1Ret { ctrl ->
                val c = castJsAny<NodeWebStreamControllerExternal>(ctrl!!)
                toJsPromiseOrNull(
                    underlyingSource.pull(
                        enqueue = { buf -> c.enqueue(kBufferToJsView(buf)) },
                        close = { c.close() },
                        error = { err -> c.error(toJsError(err)) }
                    )
                )
            }
            cancel = jsFn1Ret { reason ->
                val mapped = if (reason == null || jsIsNullOrUndefined(reason)) null else mapJsFailure(reason)
                toJsPromiseOrNull(underlyingSource.cancel(mapped))
            }
        }
        return NativeReadableStream(castJsAny(jsConstruct1(raw().ReadableStream, src)))
    }

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream {
        if (underlyingSink == null) {
            return NativeWritableStream(castJsAny(jsConstruct0(raw().WritableStream)))
        }
        val sink = newJsObjectAs<NodeWebWritableSinkExternal>().apply {
            start = jsFn1Ret { toJsPromiseOrNull(underlyingSink.start()) }
            write = jsFn1Ret { chunk -> toJsPromiseOrNull(underlyingSink.write(NodeJsHelpers.toKNodeBufferAny(chunk))) }
            close = jsFn1Ret { toJsPromiseOrNull(underlyingSink.close()) }
            abort = jsFn1Ret { reason ->
                val mapped = if (reason == null || jsIsNullOrUndefined(reason)) null else mapJsFailure(reason)
                toJsPromiseOrNull(underlyingSink.abort(mapped))
            }
        }
        return NativeWritableStream(castJsAny(jsConstruct1(raw().WritableStream, sink)))
    }

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream {
        if (transformer == null) {
            return NativeTransformStream(castJsAny(jsConstruct0(raw().TransformStream)))
        }
        val tx = newJsObjectAs<NodeWebTransformerExternal>().apply {
            start = jsFn1Ret { ctrl ->
                val c = castJsAny<NodeWebStreamControllerExternal>(ctrl!!)
                toJsPromiseOrNull(transformer.start { buf -> c.enqueue(kBufferToJsView(buf)) })
            }
            transform = jsFn2Ret { chunk, ctrl ->
                val c = castJsAny<NodeWebStreamControllerExternal>(ctrl!!)
                toJsPromiseOrNull(
                    transformer.transform(NodeJsHelpers.toKNodeBufferAny(chunk)) { buf ->
                        c.enqueue(kBufferToJsView(buf))
                    }
                )
            }
            flush = jsFn1Ret { ctrl ->
                val c = castJsAny<NodeWebStreamControllerExternal>(ctrl!!)
                toJsPromiseOrNull(transformer.flush { buf -> c.enqueue(kBufferToJsView(buf)) })
            }
        }
        return NativeTransformStream(castJsAny(jsConstruct1(raw().TransformStream, tx)))
    }

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = newJsObjectAs<NodeWebQueuingStrategyOptionsExternal>().apply {
            this.highWaterMark = highWaterMark
        }
        return NativeQueuingStrategy(castJsAny(jsConstruct1(raw().ByteLengthQueuingStrategy, opts)))
    }

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = newJsObjectAs<NodeWebQueuingStrategyOptionsExternal>().apply {
            this.highWaterMark = highWaterMark
        }
        return NativeQueuingStrategy(castJsAny(jsConstruct1(raw().CountQueuingStrategy, opts)))
    }

    private fun toJsPromiseOrNull(promise: KNodePromise<Unit>?): JsAny? {
        if (promise == null) return null
        return jsNewPromise(
            jsFn2 { resolve, reject ->
                promise.then(
                    onFulfilled = { resolve?.let { jsCallFn0(it) } },
                    onRejected = { err -> reject?.let { jsCallFn1(it, toJsError(err)) } }
                )
            }
        )
    }

    private class NativeReadableStream(val raw: NodeWebReadableStreamExternal) : KNodeWebReadableStream {
        override val locked: Boolean
            get() = raw.locked

        override fun getReader(): KNodeWebReadableStreamReader =
            NativeReader(mapNodeError { raw.getReader() })

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) raw.cancel(toJsError(reason)) else raw.cancel()
            return jsPromiseToKNode(p) { Unit }
        }

        override fun pipeTo(destination: KNodeWebWritableStream, signal: KNodeAbortSignal?): KNodePromise<Unit> {
            val destRaw = (destination as NativeWritableStream).raw
            val opts = newJsObjectAs<NodeSignalOptionExternal>()
            val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) opts.signal = jsSig
            return jsPromiseToKNodeFinally(
                rawPromise = raw.pipeTo(destRaw, opts),
                onFinally = { disp?.dispose() }
            ) { Unit }
        }

        override fun pipeThrough(transform: KNodeWebTransformStream, signal: KNodeAbortSignal?): KNodeWebReadableStream {
            val txRaw = (transform as NativeTransformStream).raw
            val opts = newJsObjectAs<NodeSignalOptionExternal>()
            val (jsSig, _) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) opts.signal = jsSig
            return NativeReadableStream(mapNodeError { raw.pipeThrough(txRaw, opts) })
        }

        override fun tee(): Pair<KNodeWebReadableStream, KNodeWebReadableStream> {
            val arr = raw.tee()
            return NativeReadableStream(castJsAny(jsArrayGet(arr, 0)!!)) to
                NativeReadableStream(castJsAny(jsArrayGet(arr, 1)!!))
        }
    }

    private class NativeReader(private val raw: NodeWebReadableStreamReaderExternal) : KNodeWebReadableStreamReader {
        override val closed: KNodePromise<Unit>
            get() = jsPromiseToKNode(raw.closed) { Unit }

        override fun read(): KNodePromise<KNodeWebStreamReadResult> =
            jsPromiseToKNode(raw.read()) { res ->
                val obj = castJsAny<NodeWebStreamReadResultExternal>(res!!)
                val v = obj.value
                val buf = if (v != null && !jsIsNullOrUndefined(v)) NodeJsHelpers.toKNodeBufferAny(v) else null
                KNodeWebStreamReadResult(value = buf, done = obj.done)
            }

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) raw.cancel(toJsError(reason)) else raw.cancel()
            return jsPromiseToKNode(p) { Unit }
        }

        override fun releaseLock() {
            raw.releaseLock()
        }
    }

    private class NativeWritableStream(val raw: NodeWebWritableStreamExternal) : KNodeWebWritableStream {
        override val locked: Boolean
            get() = raw.locked

        override fun getWriter(): KNodeWebWritableStreamWriter =
            NativeWriter(mapNodeError { raw.getWriter() })

        override fun close(): KNodePromise<Unit> =
            jsPromiseToKNode(raw.close()) { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) raw.abort(toJsError(reason)) else raw.abort()
            return jsPromiseToKNode(p) { Unit }
        }
    }

    private class NativeWriter(private val raw: NodeWebWritableStreamWriterExternal) : KNodeWebWritableStreamWriter {
        override val closed: KNodePromise<Unit>
            get() = jsPromiseToKNode(raw.closed) { Unit }

        override val ready: KNodePromise<Unit>
            get() = jsPromiseToKNode(raw.ready) { Unit }

        override val desiredSize: Int?
            get() = jsAsInt(raw.desiredSize)

        override fun write(chunk: KNodeBuffer): KNodePromise<Unit> =
            jsPromiseToKNode(raw.write(kBufferToJsView(chunk))) { Unit }

        override fun close(): KNodePromise<Unit> =
            jsPromiseToKNode(raw.close()) { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) raw.abort(toJsError(reason)) else raw.abort()
            return jsPromiseToKNode(p) { Unit }
        }

        override fun releaseLock() {
            raw.releaseLock()
        }
    }

    private class NativeTransformStream(val raw: NodeWebTransformStreamExternal) : KNodeWebTransformStream {
        private var cachedReadable: KNodeWebReadableStream? = null
        private var cachedWritable: KNodeWebWritableStream? = null

        override val readable: KNodeWebReadableStream
            get() = cachedReadable ?: NativeReadableStream(raw.readable).also { cachedReadable = it }

        override val writable: KNodeWebWritableStream
            get() = cachedWritable ?: NativeWritableStream(raw.writable).also { cachedWritable = it }
    }

    private class NativeQueuingStrategy(private val raw: NodeWebQueuingStrategyExternal) : KNodeWebQueuingStrategy {
        override val highWaterMark: Int
            get() = jsAsInt(raw.highWaterMark) ?: 0

        override fun size(chunk: KNodeBuffer): Int =
            jsAsInt(raw.size(kBufferToJsView(chunk))) ?: 0
    }
}
