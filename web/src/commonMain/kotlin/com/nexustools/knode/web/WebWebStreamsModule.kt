@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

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
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 native W3C `ReadableStream` / `WritableStream` / `TransformStream` implementation for `node:stream/web`.
 */
class WebWebStreamsModule : KNodeWebstreamsModule {
    private val g: JsAny
        get() = WebPlatformBridge.globalThisObject()

    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream {
        if (underlyingSource == null) {
            return BrowserReadableStream(WebPlatformBridge.construct0(g, "ReadableStream"))
        }
        val src = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(
            src,
            "start",
            WebPlatformBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                val p = underlyingSource.start(
                    enqueue = { buf -> WebPlatformBridge.call1(c, "enqueue", WebPlatformBridge.toUint8Array(buf)) },
                    close = { WebPlatformBridge.call0(c, "close") },
                    error = { err -> WebPlatformBridge.call1(c, "error", WebPlatformBridge.toJsError(err)) }
                )
                p?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        WebPlatformBridge.setProp(
            src,
            "pull",
            WebPlatformBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                val p = underlyingSource.pull(
                    enqueue = { buf -> WebPlatformBridge.call1(c, "enqueue", WebPlatformBridge.toUint8Array(buf)) },
                    close = { WebPlatformBridge.call0(c, "close") },
                    error = { err -> WebPlatformBridge.call1(c, "error", WebPlatformBridge.toJsError(err)) }
                )
                p?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        WebPlatformBridge.setProp(
            src,
            "cancel",
            WebPlatformBridge.fn1Ret { reason ->
                val mapped = if (reason == null || WebPlatformBridge.isNullOrUndefined(reason)) null else WebPlatformBridge.mapWebFailure(reason)
                underlyingSource.cancel(mapped)?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        return BrowserReadableStream(WebPlatformBridge.construct1(g, "ReadableStream", src))
    }

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream {
        if (underlyingSink == null) {
            return BrowserWritableStream(WebPlatformBridge.construct0(g, "WritableStream"))
        }
        val sink = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(sink, "start", WebPlatformBridge.fn1Ret { underlyingSink.start()?.let { WebPromiseBridge.toJsPromise(it) } })
        WebPlatformBridge.setProp(
            sink,
            "write",
            WebPlatformBridge.fn1Ret { chunk ->
                underlyingSink.write(WebHelpers.toKNodeBufferAny(chunk))?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        WebPlatformBridge.setProp(sink, "close", WebPlatformBridge.fn1Ret { underlyingSink.close()?.let { WebPromiseBridge.toJsPromise(it) } })
        WebPlatformBridge.setProp(
            sink,
            "abort",
            WebPlatformBridge.fn1Ret { reason ->
                val mapped = if (reason == null || WebPlatformBridge.isNullOrUndefined(reason)) null else WebPlatformBridge.mapWebFailure(reason)
                underlyingSink.abort(mapped)?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        return BrowserWritableStream(WebPlatformBridge.construct1(g, "WritableStream", sink))
    }

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream {
        if (transformer == null) {
            return BrowserTransformStream(WebPlatformBridge.construct0(g, "TransformStream"))
        }
        val tx = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(
            tx,
            "start",
            WebPlatformBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                transformer.start { buf ->
                    WebPlatformBridge.call1(c, "enqueue", WebPlatformBridge.toUint8Array(buf))
                }?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        WebPlatformBridge.setProp(
            tx,
            "transform",
            WebPlatformBridge.fn2Ret { chunk, ctrl ->
                val c = ctrl!!
                transformer.transform(WebHelpers.toKNodeBufferAny(chunk)) { buf ->
                    WebPlatformBridge.call1(c, "enqueue", WebPlatformBridge.toUint8Array(buf))
                }?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        WebPlatformBridge.setProp(
            tx,
            "flush",
            WebPlatformBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                transformer.flush { buf ->
                    WebPlatformBridge.call1(c, "enqueue", WebPlatformBridge.toUint8Array(buf))
                }?.let { WebPromiseBridge.toJsPromise(it) }
            }
        )
        return BrowserTransformStream(WebPlatformBridge.construct1(g, "TransformStream", tx))
    }

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(opts, "highWaterMark", WebPlatformBridge.fromInt(highWaterMark))
        return BrowserQueuingStrategy(WebPlatformBridge.construct1(g, "ByteLengthQueuingStrategy", opts))
    }

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(opts, "highWaterMark", WebPlatformBridge.fromInt(highWaterMark))
        return BrowserQueuingStrategy(WebPlatformBridge.construct1(g, "CountQueuingStrategy", opts))
    }

    private fun bridgeAbortSignal(signal: KNodeAbortSignal?): Pair<JsAny?, KNodeDisposable?> {
        if (signal == null) return null to null
        val ac = WebPlatformBridge.construct0(g, "AbortController")
        val jsSig = WebPlatformBridge.getProp(ac, "signal")
        if (signal.aborted) {
            WebPlatformBridge.call1(ac, "abort", signal.reason?.let { WebPlatformBridge.toJsError(it) })
            return jsSig to null
        }
        val disp = signal.addAbortListener { err ->
            WebPlatformBridge.call1(ac, "abort", WebPlatformBridge.toJsError(err))
        }
        return jsSig to disp
    }

    private inner class BrowserReadableStream(val raw: JsAny) : KNodeWebReadableStream {
        override val locked: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "locked")) ?: false

        override fun getReader(): KNodeWebReadableStreamReader =
            BrowserReader(WebPlatformBridge.call0(raw, "getReader")!!)

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                WebPlatformBridge.call1(raw, "cancel", WebPlatformBridge.toJsError(reason))!!
            } else {
                WebPlatformBridge.call0(raw, "cancel")!!
            }
            return WebPromiseBridge.fromJsPromise(p, "cancel") { Unit }
        }

        override fun pipeTo(destination: KNodeWebWritableStream, signal: KNodeAbortSignal?): KNodePromise<Unit> {
            val destRaw = (destination as BrowserWritableStream).raw
            val opts = WebPlatformBridge.newObject()
            val (jsSig, disp) = bridgeAbortSignal(signal)
            if (jsSig != null) WebPlatformBridge.setProp(opts, "signal", jsSig)
            val p = WebPlatformBridge.call2(raw, "pipeTo", destRaw, opts)!!
            return WebPromiseBridge.fromJsPromiseFinally(p, "pipeTo", onFinally = { disp?.dispose() }) {
                Unit
            }
        }

        override fun pipeThrough(transform: KNodeWebTransformStream, signal: KNodeAbortSignal?): KNodeWebReadableStream {
            val txRaw = (transform as BrowserTransformStream).raw
            val opts = WebPlatformBridge.newObject()
            val (jsSig, _) = bridgeAbortSignal(signal)
            if (jsSig != null) WebPlatformBridge.setProp(opts, "signal", jsSig)
            return BrowserReadableStream(WebPlatformBridge.call2(raw, "pipeThrough", txRaw, opts)!!)
        }

        override fun tee(): Pair<KNodeWebReadableStream, KNodeWebReadableStream> {
            val arr = WebPlatformBridge.call0(raw, "tee")!!
            return BrowserReadableStream(WebPlatformBridge.arrayGet(arr, 0)!!) to
                BrowserReadableStream(WebPlatformBridge.arrayGet(arr, 1)!!)
        }
    }

    private class BrowserReader(private val raw: JsAny) : KNodeWebReadableStreamReader {
        override val closed: KNodePromise<Unit>
            get() = WebPromiseBridge.fromJsPromise(WebPlatformBridge.getProp(raw, "closed")!!, "closed") { Unit }

        override fun read(): KNodePromise<KNodeWebStreamReadResult> {
            val p = WebPlatformBridge.call0(raw, "read")!!
            return WebPromiseBridge.fromJsPromise(p, "read") { res ->
                val done = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(res!!, "done")) ?: false
                val v = WebPlatformBridge.getProp(res, "value")
                val buf = if (v != null && !WebPlatformBridge.isNullOrUndefined(v)) WebHelpers.toKNodeBufferAny(v) else null
                KNodeWebStreamReadResult(value = buf, done = done)
            }
        }

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                WebPlatformBridge.call1(raw, "cancel", WebPlatformBridge.toJsError(reason))!!
            } else {
                WebPlatformBridge.call0(raw, "cancel")!!
            }
            return WebPromiseBridge.fromJsPromise(p, "cancel") { Unit }
        }

        override fun releaseLock() {
            WebPlatformBridge.call0(raw, "releaseLock")
        }
    }

    private class BrowserWritableStream(val raw: JsAny) : KNodeWebWritableStream {
        override val locked: Boolean
            get() = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(raw, "locked")) ?: false

        override fun getWriter(): KNodeWebWritableStreamWriter =
            BrowserWriter(WebPlatformBridge.call0(raw, "getWriter")!!)

        override fun close(): KNodePromise<Unit> =
            WebPromiseBridge.fromJsPromise(WebPlatformBridge.call0(raw, "close")!!, "close") { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                WebPlatformBridge.call1(raw, "abort", WebPlatformBridge.toJsError(reason))!!
            } else {
                WebPlatformBridge.call0(raw, "abort")!!
            }
            return WebPromiseBridge.fromJsPromise(p, "abort") { Unit }
        }
    }

    private class BrowserWriter(private val raw: JsAny) : KNodeWebWritableStreamWriter {
        override val closed: KNodePromise<Unit>
            get() = WebPromiseBridge.fromJsPromise(WebPlatformBridge.getProp(raw, "closed")!!, "closed") { Unit }

        override val ready: KNodePromise<Unit>
            get() = WebPromiseBridge.fromJsPromise(WebPlatformBridge.getProp(raw, "ready")!!, "ready") { Unit }

        override val desiredSize: Int?
            get() = WebPlatformBridge.asInt(WebPlatformBridge.getProp(raw, "desiredSize"))

        override fun write(chunk: KNodeBuffer): KNodePromise<Unit> {
            val p = WebPlatformBridge.call1(raw, "write", WebPlatformBridge.toUint8Array(chunk))!!
            return WebPromiseBridge.fromJsPromise(p, "write") { Unit }
        }

        override fun close(): KNodePromise<Unit> =
            WebPromiseBridge.fromJsPromise(WebPlatformBridge.call0(raw, "close")!!, "close") { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                WebPlatformBridge.call1(raw, "abort", WebPlatformBridge.toJsError(reason))!!
            } else {
                WebPlatformBridge.call0(raw, "abort")!!
            }
            return WebPromiseBridge.fromJsPromise(p, "abort") { Unit }
        }

        override fun releaseLock() {
            WebPlatformBridge.call0(raw, "releaseLock")
        }
    }

    private inner class BrowserTransformStream(val raw: JsAny) : KNodeWebTransformStream {
        override val readable: KNodeWebReadableStream by lazy {
            BrowserReadableStream(WebPlatformBridge.getProp(raw, "readable")!!)
        }
        override val writable: KNodeWebWritableStream by lazy {
            BrowserWritableStream(WebPlatformBridge.getProp(raw, "writable")!!)
        }
    }

    private class BrowserQueuingStrategy(private val raw: JsAny) : KNodeWebQueuingStrategy {
        override val highWaterMark: Int
            get() = WebPlatformBridge.asInt(WebPlatformBridge.getProp(raw, "highWaterMark")) ?: 0

        override fun size(chunk: KNodeBuffer): Int =
            WebPlatformBridge.asInt(
                WebPlatformBridge.call1(raw, "size", WebPlatformBridge.toUint8Array(chunk))
            ) ?: 0
    }
}
