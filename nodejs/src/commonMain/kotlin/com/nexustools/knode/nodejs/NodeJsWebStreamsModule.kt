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
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:stream/web")
    }

    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream {
        if (underlyingSource == null) {
            return NativeReadableStream(NodeJsModuleBridge.construct0(rawModule, "ReadableStream"))
        }
        val src = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(
            src,
            "start",
            NodeJsModuleBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                val p = underlyingSource.start(
                    enqueue = { buf -> NodeJsModuleBridge.call1(c, "enqueue", NodeJsModuleBridge.toUint8Array(buf)) },
                    close = { NodeJsModuleBridge.call0(c, "close") },
                    error = { err -> NodeJsModuleBridge.call1(c, "error", NodeJsModuleBridge.toJsError(err)) }
                )
                toJsPromiseOrNull(p)
            }
        )
        NodeJsModuleBridge.setProp(
            src,
            "pull",
            NodeJsModuleBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                val p = underlyingSource.pull(
                    enqueue = { buf -> NodeJsModuleBridge.call1(c, "enqueue", NodeJsModuleBridge.toUint8Array(buf)) },
                    close = { NodeJsModuleBridge.call0(c, "close") },
                    error = { err -> NodeJsModuleBridge.call1(c, "error", NodeJsModuleBridge.toJsError(err)) }
                )
                toJsPromiseOrNull(p)
            }
        )
        NodeJsModuleBridge.setProp(
            src,
            "cancel",
            NodeJsModuleBridge.fn1Ret { reason ->
                val mapped = if (reason == null || NodeJsModuleBridge.isNullOrUndefined(reason)) null else NodeJsModuleBridge.mapJsFailure(reason)
                toJsPromiseOrNull(underlyingSource.cancel(mapped))
            }
        )
        return NativeReadableStream(NodeJsModuleBridge.construct1(rawModule, "ReadableStream", src))
    }

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream {
        if (underlyingSink == null) {
            return NativeWritableStream(NodeJsModuleBridge.construct0(rawModule, "WritableStream"))
        }
        val sink = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(sink, "start", NodeJsModuleBridge.fn1Ret { toJsPromiseOrNull(underlyingSink.start()) })
        NodeJsModuleBridge.setProp(
            sink,
            "write",
            NodeJsModuleBridge.fn1Ret { chunk ->
                toJsPromiseOrNull(underlyingSink.write(NodeJsHelpers.toKNodeBufferAny(chunk)))
            }
        )
        NodeJsModuleBridge.setProp(sink, "close", NodeJsModuleBridge.fn1Ret { toJsPromiseOrNull(underlyingSink.close()) })
        NodeJsModuleBridge.setProp(
            sink,
            "abort",
            NodeJsModuleBridge.fn1Ret { reason ->
                val mapped = if (reason == null || NodeJsModuleBridge.isNullOrUndefined(reason)) null else NodeJsModuleBridge.mapJsFailure(reason)
                toJsPromiseOrNull(underlyingSink.abort(mapped))
            }
        )
        return NativeWritableStream(NodeJsModuleBridge.construct1(rawModule, "WritableStream", sink))
    }

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream {
        if (transformer == null) {
            return NativeTransformStream(NodeJsModuleBridge.construct0(rawModule, "TransformStream"))
        }
        val tx = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(
            tx,
            "start",
            NodeJsModuleBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                toJsPromiseOrNull(
                    transformer.start { buf ->
                        NodeJsModuleBridge.call1(c, "enqueue", NodeJsModuleBridge.toUint8Array(buf))
                    }
                )
            }
        )
        NodeJsModuleBridge.setProp(
            tx,
            "transform",
            NodeJsModuleBridge.fn2Ret { chunk, ctrl ->
                val c = ctrl!!
                toJsPromiseOrNull(
                    transformer.transform(NodeJsHelpers.toKNodeBufferAny(chunk)) { buf ->
                        NodeJsModuleBridge.call1(c, "enqueue", NodeJsModuleBridge.toUint8Array(buf))
                    }
                )
            }
        )
        NodeJsModuleBridge.setProp(
            tx,
            "flush",
            NodeJsModuleBridge.fn1Ret { ctrl ->
                val c = ctrl!!
                toJsPromiseOrNull(
                    transformer.flush { buf ->
                        NodeJsModuleBridge.call1(c, "enqueue", NodeJsModuleBridge.toUint8Array(buf))
                    }
                )
            }
        )
        return NativeTransformStream(NodeJsModuleBridge.construct1(rawModule, "TransformStream", tx))
    }

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(highWaterMark))
        val raw = NodeJsModuleBridge.construct1(rawModule, "ByteLengthQueuingStrategy", opts)
        return NativeQueuingStrategy(raw)
    }

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(highWaterMark))
        val raw = NodeJsModuleBridge.construct1(rawModule, "CountQueuingStrategy", opts)
        return NativeQueuingStrategy(raw)
    }

    private fun toJsPromiseOrNull(promise: KNodePromise<Unit>?): JsAny? {
        if (promise == null) return null
        val g = NodeJsModuleBridge.globalThisObject()
        return NodeJsModuleBridge.construct1(
            g,
            "Promise",
            NodeJsModuleBridge.fn2 { resolve, reject ->
                promise.then(
                    onFulfilled = { invokeCallback1(resolve, null) },
                    onRejected = { err -> invokeCallback1(reject, NodeJsModuleBridge.toJsError(err)) }
                )
            }
        )
    }

    private fun invokeCallback1(fn: JsAny?, arg: JsAny?) {
        if (fn == null) return
        val w = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(w, "fn", fn)
        if (arg == null) NodeJsModuleBridge.call0(w, "fn") else NodeJsModuleBridge.call1(w, "fn", arg)
    }

    private class NativeReadableStream(val raw: JsAny) : KNodeWebReadableStream {
        override val locked: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "locked")) ?: false

        override fun getReader(): KNodeWebReadableStreamReader =
            NativeReader(NodeJsModuleBridge.call0(raw, "getReader")!!)

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                NodeJsModuleBridge.call1(raw, "cancel", NodeJsModuleBridge.toJsError(reason))!!
            } else {
                NodeJsModuleBridge.call0(raw, "cancel")!!
            }
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun pipeTo(destination: KNodeWebWritableStream, signal: KNodeAbortSignal?): KNodePromise<Unit> {
            val destRaw = (destination as NativeWritableStream).raw
            val opts = NodeJsModuleBridge.newObject()
            val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
            val p = NodeJsModuleBridge.call2(raw, "pipeTo", destRaw, opts)!!
            return NodeJsModuleBridge.promiseToKNodeFinally(
                rawPromise = p,
                onFinally = { disp?.dispose() }
            ) {
                Unit
            }
        }

        override fun pipeThrough(transform: KNodeWebTransformStream, signal: KNodeAbortSignal?): KNodeWebReadableStream {
            val txRaw = (transform as NativeTransformStream).raw
            val opts = NodeJsModuleBridge.newObject()
            val (jsSig, _) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
            val res = NodeJsModuleBridge.call2(raw, "pipeThrough", txRaw, opts)!!
            return NativeReadableStream(res)
        }

        override fun tee(): Pair<KNodeWebReadableStream, KNodeWebReadableStream> {
            val arr = NodeJsModuleBridge.call0(raw, "tee")!!
            val r0 = NativeReadableStream(NodeJsModuleBridge.arrayGet(arr, 0)!!)
            val r1 = NativeReadableStream(NodeJsModuleBridge.arrayGet(arr, 1)!!)
            return r0 to r1
        }
    }

    private class NativeReader(private val raw: JsAny) : KNodeWebReadableStreamReader {
        override val closed: KNodePromise<Unit>
            get() = NodeJsModuleBridge.promiseToKNode(NodeJsModuleBridge.getProp(raw, "closed")!!) { Unit }

        override fun read(): KNodePromise<KNodeWebStreamReadResult> {
            val p = NodeJsModuleBridge.call0(raw, "read")!!
            return NodeJsModuleBridge.promiseToKNode(p) { res ->
                val done = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(res!!, "done")) ?: false
                val v = NodeJsModuleBridge.getProp(res, "value")
                val buf = if (v != null && !NodeJsModuleBridge.isNullOrUndefined(v)) {
                    NodeJsHelpers.toKNodeBufferAny(v)
                } else {
                    null
                }
                KNodeWebStreamReadResult(value = buf, done = done)
            }
        }

        override fun cancel(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                NodeJsModuleBridge.call1(raw, "cancel", NodeJsModuleBridge.toJsError(reason))!!
            } else {
                NodeJsModuleBridge.call0(raw, "cancel")!!
            }
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun releaseLock() {
            NodeJsModuleBridge.call0(raw, "releaseLock")
        }
    }

    private class NativeWritableStream(val raw: JsAny) : KNodeWebWritableStream {
        override val locked: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "locked")) ?: false

        override fun getWriter(): KNodeWebWritableStreamWriter =
            NativeWriter(NodeJsModuleBridge.call0(raw, "getWriter")!!)

        override fun close(): KNodePromise<Unit> =
            NodeJsModuleBridge.promiseToKNode(NodeJsModuleBridge.call0(raw, "close")!!) { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                NodeJsModuleBridge.call1(raw, "abort", NodeJsModuleBridge.toJsError(reason))!!
            } else {
                NodeJsModuleBridge.call0(raw, "abort")!!
            }
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }
    }

    private class NativeWriter(private val raw: JsAny) : KNodeWebWritableStreamWriter {
        override val closed: KNodePromise<Unit>
            get() = NodeJsModuleBridge.promiseToKNode(NodeJsModuleBridge.getProp(raw, "closed")!!) { Unit }

        override val ready: KNodePromise<Unit>
            get() = NodeJsModuleBridge.promiseToKNode(NodeJsModuleBridge.getProp(raw, "ready")!!) { Unit }

        override val desiredSize: Int?
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "desiredSize"))

        override fun write(chunk: KNodeBuffer): KNodePromise<Unit> {
            val p = NodeJsModuleBridge.call1(raw, "write", NodeJsModuleBridge.toUint8Array(chunk))!!
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun close(): KNodePromise<Unit> =
            NodeJsModuleBridge.promiseToKNode(NodeJsModuleBridge.call0(raw, "close")!!) { Unit }

        override fun abort(reason: Throwable?): KNodePromise<Unit> {
            val p = if (reason != null) {
                NodeJsModuleBridge.call1(raw, "abort", NodeJsModuleBridge.toJsError(reason))!!
            } else {
                NodeJsModuleBridge.call0(raw, "abort")!!
            }
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun releaseLock() {
            NodeJsModuleBridge.call0(raw, "releaseLock")
        }
    }

    private class NativeTransformStream(val raw: JsAny) : KNodeWebTransformStream {
        override val readable: KNodeWebReadableStream by lazy {
            NativeReadableStream(NodeJsModuleBridge.getProp(raw, "readable")!!)
        }
        override val writable: KNodeWebWritableStream by lazy {
            NativeWritableStream(NodeJsModuleBridge.getProp(raw, "writable")!!)
        }
    }

    private class NativeQueuingStrategy(private val raw: JsAny) : KNodeWebQueuingStrategy {
        override val highWaterMark: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "highWaterMark")) ?: 0

        override fun size(chunk: KNodeBuffer): Int =
            NodeJsModuleBridge.asInt(
                NodeJsModuleBridge.call1(raw, "size", NodeJsModuleBridge.toUint8Array(chunk))
            ) ?: 0
    }
}
