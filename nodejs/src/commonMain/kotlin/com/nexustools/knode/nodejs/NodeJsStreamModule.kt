@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:stream`.
 */
class NodeJsStreamModule : KNodeStreamModule {
    private var cached: NodeStreamModuleExternal? = null

    private inline fun raw(): NodeStreamModuleExternal =
        cached ?: loadNodeBuiltin<NodeStreamModuleExternal>("node:stream").also { cached = it }

    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable =
        readableFromBuffer(KNodeBuffer.wrap(bytes), options)

    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable {
        val chunks = newJsArray()
        if (buffer.length > 0) {
            jsArrayPush(chunks, kBufferToJsView(buffer))
        }
        val opts = newJsObjectAs<NodeStreamOptionsExternal>().apply {
            objectMode = options.objectMode
        }
        return NodeJsReadableAdapter(raw().Readable.from(chunks, opts))
    }

    override fun createMemoryWritable(
        options: KNodeStreamOptions,
        onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?
    ): KNodeWritable {
        val opts = newJsObjectAs<NodeStreamOptionsExternal>().apply {
            highWaterMark = options.highWaterMark
            autoDestroy = options.autoDestroy
            emitClose = options.emitClose
            write = jsFn3 { chunk, _, callback ->
                val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
                if (onCommit == null) {
                    callback?.let { jsCallFn0(it) }
                } else {
                    try {
                        onCommit(buf).then(
                            onFulfilled = { callback?.let { jsCallFn0(it) } },
                            onRejected = { err -> callback?.let { jsCallFn1(it, toJsError(err)) } }
                        )
                    } catch (t: Throwable) {
                        callback?.let { jsCallFn1(it, toJsError(t)) }
                    }
                }
            }
        }
        return NodeJsWritableAdapter(castJsAny(jsConstruct1(raw().Writable, opts)))
    }

    override fun nullSink(options: KNodeStreamOptions): KNodeWritable =
        createMemoryWritable(options, onCommit = null)

    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex {
        val opts = newJsObjectAs<NodeStreamOptionsExternal>().apply {
            highWaterMark = options.highWaterMark
            autoDestroy = options.autoDestroy
            emitClose = options.emitClose
        }
        return NodeJsDuplexAdapter(castJsAny(jsConstruct1(raw().PassThrough, opts)))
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
            val args = newJsArray()
            jsArrayPush(args, (source as NodeJsNativeStreamOwner).rawStream)
            for (t in transforms) {
                jsArrayPush(args, (t as NodeJsNativeStreamOwner).rawStream)
            }
            jsArrayPush(args, (destination as NodeJsNativeStreamOwner).rawStream)
            return jsCallbackPromise(
                invoke = { cb ->
                    jsArrayPush(args, cb)
                    jsCallMethodApply(raw(), "pipeline", args)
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
            return jsCallbackPromise(
                invoke = { cb -> raw().finished(stream.rawStream, cb) },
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
}
