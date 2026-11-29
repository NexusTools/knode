@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * 1:1 lazy wrapper over Node.js `node:stream`.
 */
class NodeJsStreamModule : KNodeStreamModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:stream")
    }

    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable =
        readableFromBuffer(KNodeBuffer.wrap(bytes), options)

    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable {
        val readableCtor = NodeJsModuleBridge.getProp(rawModule, "Readable")!!
        val chunks = NodeJsModuleBridge.newArray()
        if (buffer.length > 0) {
            NodeJsModuleBridge.arrayPush(chunks, NodeJsModuleBridge.toUint8Array(buffer))
        }
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "objectMode", NodeJsModuleBridge.fromBoolean(options.objectMode))
        val rawStream = NodeJsModuleBridge.call2(readableCtor, "from", chunks, opts)!!
        return NodeJsReadableAdapter(rawStream)
    }

    override fun createMemoryWritable(
        options: KNodeStreamOptions,
        onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?
    ): KNodeWritable {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(options.highWaterMark))
        NodeJsModuleBridge.setProp(opts, "autoDestroy", NodeJsModuleBridge.fromBoolean(options.autoDestroy))
        NodeJsModuleBridge.setProp(opts, "emitClose", NodeJsModuleBridge.fromBoolean(options.emitClose))
        val simpleWrite = NodeJsModuleBridge.fn3 { chunk, _, callback ->
            val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
            if (onCommit == null) {
                invokeNodeCallback(callback, null)
            } else {
                try {
                    onCommit(buf).then(
                        onFulfilled = { invokeNodeCallback(callback, null) },
                        onRejected = { err -> invokeNodeCallback(callback, NodeJsModuleBridge.toJsError(err)) }
                    )
                } catch (t: Throwable) {
                    invokeNodeCallback(callback, NodeJsModuleBridge.toJsError(t))
                }
            }
        }
        NodeJsModuleBridge.setProp(opts, "write", simpleWrite)
        val rawStream = NodeJsModuleBridge.construct1(rawModule, "Writable", opts)
        return NodeJsWritableAdapter(rawStream)
    }

    override fun nullSink(options: KNodeStreamOptions): KNodeWritable =
        createMemoryWritable(options, onCommit = null)

    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(options.highWaterMark))
        NodeJsModuleBridge.setProp(opts, "autoDestroy", NodeJsModuleBridge.fromBoolean(options.autoDestroy))
        NodeJsModuleBridge.setProp(opts, "emitClose", NodeJsModuleBridge.fromBoolean(options.emitClose))
        val raw = NodeJsModuleBridge.construct1(rawModule, "PassThrough", opts)
        return NodeJsDuplexAdapter(raw)
    }

    override fun pipeline(
        source: KNodeReadable,
        vararg transforms: KNodeTransform,
        destination: KNodeWritable
    ): KNodePromise<Unit> {
        val allNative = source is NodeJsNativeStreamOwner &&
            destination is NodeJsNativeStreamOwner &&
            transforms.all { it is NodeJsNativeStreamOwner }
        if (allNative) {
            val args = NodeJsModuleBridge.newArray()
            NodeJsModuleBridge.arrayPush(args, (source as NodeJsNativeStreamOwner).rawStream)
            for (t in transforms) {
                NodeJsModuleBridge.arrayPush(args, (t as NodeJsNativeStreamOwner).rawStream)
            }
            NodeJsModuleBridge.arrayPush(args, (destination as NodeJsNativeStreamOwner).rawStream)
            return NodeJsModuleBridge.callbackPromise(
                invoke = { cb ->
                    NodeJsModuleBridge.arrayPush(args, cb)
                    NodeJsModuleBridge.callApply(rawModule, "pipeline", args)
                },
                mapper = { Unit }
            )
        }
        var current: KNodeReadable = source
        val pipeChain = mutableListOf<KNodePromise<Long>>()
        for (transform in transforms) {
            pipeChain.add(current.pipe(transform, endDestination = true))
            current = transform
        }
        pipeChain.add(current.pipe(destination, endDestination = true))
        return KNodePromise.all(pipeChain).then { Unit }
    }

    override fun finished(stream: KNodeDisposable): KNodePromise<Unit> {
        if (stream is NodeJsNativeStreamOwner) {
            return NodeJsModuleBridge.callbackPromise(
                invoke = { cb ->
                    NodeJsModuleBridge.call2(rawModule, "finished", stream.rawStream, cb)
                },
                mapper = { Unit }
            )
        }
        if (stream.isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var settled = false
        var d1: KNodeDisposable? = null
        var d2: KNodeDisposable? = null
        var d3: KNodeDisposable? = null
        fun finishOk() {
            if (!settled) {
                settled = true
                d1?.dispose(); d2?.dispose(); d3?.dispose()
                resolvers.resolve(Unit)
            }
        }
        fun finishErr(err: Throwable) {
            if (!settled) {
                settled = true
                d1?.dispose(); d2?.dispose(); d3?.dispose()
                resolvers.reject(err)
            }
        }
        when (stream) {
            is KNodeReadable -> {
                if (stream.isEnded) return KNodePromise.resolve(Unit)
                d1 = stream.onEnd(::finishOk)
                d2 = stream.onClose(::finishOk)
                d3 = stream.onError(::finishErr)
            }
            is KNodeWritable -> {
                if (stream.isFinished) return KNodePromise.resolve(Unit)
                d1 = stream.onFinish(::finishOk)
                d2 = stream.onClose(::finishOk)
                d3 = stream.onError(::finishErr)
            }
            else -> return KNodePromise.resolve(Unit)
        }
        return resolvers.promise
    }

    private fun invokeNodeCallback(callback: JsAny?, arg: JsAny?) {
        if (callback == null) return
        val wrapper = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(wrapper, "fn", callback)
        if (arg == null) {
            NodeJsModuleBridge.call0(wrapper, "fn")
        } else {
            NodeJsModuleBridge.call1(wrapper, "fn", arg)
        }
    }
}
