@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

internal interface NodeJsNativeStreamOwner {
    val rawStream: JsAny
}

internal open class NodeJsReadableAdapter(
    override val rawStream: JsAny
) : KNodeReadable, NodeJsNativeStreamOwner {
    private var trackedBytesRead: Long = 0L

    override val isReadable: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "readable"))
            ?: (!isEnded && !isDisposed)

    override val isPaused: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(rawStream, "isPaused")) ?: false

    override val isEnded: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "readableEnded")) ?: false

    override val bytesRead: Long
        get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(rawStream, "bytesRead"))?.toLong()
            ?: trackedBytesRead

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isDisposed: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "destroyed")) ?: false

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        val immediate = NodeJsModuleBridge.call1(rawStream, "read", NodeJsModuleBridge.fromInt(maxBytes))
        if (immediate != null && !NodeJsModuleBridge.isNullOrUndefined(immediate)) {
            val buf = NodeJsHelpers.toKNodeBufferAny(immediate)
            trackedBytesRead += buf.length
            return KNodePromise.resolve(buf)
        }
        if (isEnded || isDisposed) {
            return KNodePromise.resolve(null)
        }
        val resolvers = KNodePromise.withResolvers<KNodeBuffer?>(NodeJsHelpers.activeEventLoop())
        var settled = false
        var dReadable: KNodeDisposable? = null
        var dEnd: KNodeDisposable? = null
        var dClose: KNodeDisposable? = null
        var dError: KNodeDisposable? = null

        fun cleanup() {
            dReadable?.dispose()
            dEnd?.dispose()
            dClose?.dispose()
            dError?.dispose()
        }

        dReadable = NodeJsHelpers.emitterListenerDisposable(rawStream, "readable", NodeJsModuleBridge.fn0 {
            if (settled) return@fn0
            val chunk = NodeJsModuleBridge.call1(rawStream, "read", NodeJsModuleBridge.fromInt(maxBytes))
            if (chunk != null && !NodeJsModuleBridge.isNullOrUndefined(chunk)) {
                settled = true
                cleanup()
                val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
                trackedBytesRead += buf.length
                resolvers.resolve(buf)
            }
        })
        dEnd = NodeJsHelpers.emitterListenerDisposable(rawStream, "end", NodeJsModuleBridge.fn0 {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(null)
            }
        })
        dClose = NodeJsHelpers.emitterListenerDisposable(rawStream, "close", NodeJsModuleBridge.fn0 {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(null)
            }
        })
        dError = NodeJsHelpers.emitterListenerDisposable(rawStream, "error", NodeJsModuleBridge.fn1 { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(NodeJsModuleBridge.mapJsFailure(err))
            }
        })
        return resolvers.promise
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        if (isEnded) return KNodePromise.resolve(KNodeBuffer.EMPTY)
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(NodeJsHelpers.activeEventLoop())
        val chunks = mutableListOf<KNodeBuffer>()
        var settled = false
        var dData: KNodeDisposable? = null
        var dEnd: KNodeDisposable? = null
        var dClose: KNodeDisposable? = null
        var dError: KNodeDisposable? = null

        fun cleanup() {
            dData?.dispose()
            dEnd?.dispose()
            dClose?.dispose()
            dError?.dispose()
        }

        dData = onData { chunk ->
            chunks.add(chunk)
        }
        dEnd = onEnd {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(KNodeBuffer.concat(chunks))
            }
        }
        dClose = onClose {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(KNodeBuffer.concat(chunks))
            }
        }
        dError = onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    override fun pause(): KNodeReadable {
        NodeJsModuleBridge.call0(rawStream, "pause")
        return this
    }

    override fun resume(): KNodeReadable {
        NodeJsModuleBridge.call0(rawStream, "resume")
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        NodeJsModuleBridge.call1(rawStream, "unshift", NodeJsModuleBridge.toUint8Array(buffer))
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val resolvers = KNodePromise.withResolvers<Long>(NodeJsHelpers.activeEventLoop())
        var transferred = 0L
        var settled = false

        if (destination is NodeJsNativeStreamOwner) {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "end", NodeJsModuleBridge.fromBoolean(endDestination))
            var dData: KNodeDisposable? = null
            var dEnd: KNodeDisposable? = null
            var dErrSrc: KNodeDisposable? = null
            var dErrDst: KNodeDisposable? = null

            fun cleanup() {
                dData?.dispose()
                dEnd?.dispose()
                dErrSrc?.dispose()
                dErrDst?.dispose()
            }

            dData = onData { chunk -> transferred += chunk.length }
            dEnd = if (endDestination) {
                destination.onFinish {
                    if (!settled) {
                        settled = true
                        cleanup()
                        resolvers.resolve(transferred)
                    }
                }
            } else {
                onEnd {
                    if (!settled) {
                        settled = true
                        cleanup()
                        resolvers.resolve(transferred)
                    }
                }
            }
            dErrSrc = onError { err ->
                if (!settled) {
                    settled = true
                    cleanup()
                    resolvers.reject(err)
                }
            }
            dErrDst = destination.onError { err ->
                if (!settled) {
                    settled = true
                    cleanup()
                    resolvers.reject(err)
                }
            }
            NodeJsModuleBridge.call2(rawStream, "pipe", destination.rawStream, opts)
            return resolvers.promise
        }

        var dData: KNodeDisposable? = null
        var dEnd: KNodeDisposable? = null
        var dErrSrc: KNodeDisposable? = null
        var dErrDst: KNodeDisposable? = null

        fun cleanup() {
            dData?.dispose()
            dEnd?.dispose()
            dErrSrc?.dispose()
            dErrDst?.dispose()
        }

        dData = onData { chunk ->
            transferred += chunk.length
            val ok = destination.write(chunk)
            if (!ok) {
                pause()
                destination.flush().then { resume() }
            }
        }
        dEnd = onEnd {
            if (endDestination) {
                destination.end().then(
                    onFulfilled = {
                        if (!settled) {
                            settled = true
                            cleanup()
                            resolvers.resolve(transferred)
                        }
                    },
                    onRejected = { err ->
                        if (!settled) {
                            settled = true
                            cleanup()
                            resolvers.reject(err)
                        }
                    }
                )
            } else if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(transferred)
            }
        }
        dErrSrc = onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        dErrDst = destination.onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        val jsFn = NodeJsModuleBridge.fn1 { chunk ->
            val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
            trackedBytesRead += buf.length
            listener(buf)
        }
        return NodeJsHelpers.emitterListenerDisposable(rawStream, "data", jsFn)
    }

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "end", NodeJsModuleBridge.fn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawStream,
            "error",
            NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "close", NodeJsModuleBridge.fn0(listener))

    override fun close(): KNodePromise<Unit> {
        if (isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var dClose: KNodeDisposable? = null
        dClose = onClose {
            dClose?.dispose()
            resolvers.resolve(Unit)
        }
        NodeJsModuleBridge.call0(rawStream, "destroy")
        return resolvers.promise
    }

    override fun dispose() {
        if (!isDisposed) {
            NodeJsModuleBridge.call0(rawStream, "destroy")
        }
    }
}

internal open class NodeJsWritableAdapter(
    override val rawStream: JsAny
) : KNodeWritable, NodeJsNativeStreamOwner {
    private var trackedBytesWritten: Long = 0L

    override val isWritable: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "writable"))
            ?: (!isFinished && !isDisposed)

    override val isFinished: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "writableFinished")) ?: false

    override val bytesWritten: Long
        get() = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(rawStream, "bytesWritten"))?.toLong()
            ?: trackedBytesWritten

    override var highWaterMark: Int
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "writableHighWaterMark")) ?: 16384
        set(value) {
            NodeJsModuleBridge.setProp(rawStream, "writableHighWaterMark", NodeJsModuleBridge.fromInt(value))
        }

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isDisposed: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "destroyed")) ?: false

    override fun write(buffer: KNodeBuffer): Boolean {
        trackedBytesWritten += buffer.length
        val res = NodeJsModuleBridge.call1(rawStream, "write", NodeJsModuleBridge.toUint8Array(buffer))
        return NodeJsModuleBridge.asBoolean(res) ?: true
    }

    override fun flush(): KNodePromise<Unit> {
        val needDrain = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "writableNeedDrain")) ?: false
        if (!needDrain) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var settled = false
        var dDrain: KNodeDisposable? = null
        var dFinish: KNodeDisposable? = null
        var dErr: KNodeDisposable? = null

        fun cleanup() {
            dDrain?.dispose()
            dFinish?.dispose()
            dErr?.dispose()
        }

        dDrain = onDrain {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(Unit)
            }
        }
        dFinish = onFinish {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(Unit)
            }
        }
        dErr = onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var dErr: KNodeDisposable? = null
        val cb = NodeJsModuleBridge.fn0 {
            dErr?.dispose()
            resolvers.resolve(Unit)
        }
        dErr = onError { err ->
            dErr?.dispose()
            resolvers.reject(err)
        }
        if (finalBuffer != null) {
            trackedBytesWritten += finalBuffer.length
            NodeJsModuleBridge.call2(rawStream, "end", NodeJsModuleBridge.toUint8Array(finalBuffer), cb)
        } else {
            NodeJsModuleBridge.call1(rawStream, "end", cb)
        }
        return resolvers.promise
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "drain", NodeJsModuleBridge.fn0(listener))

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "finish", NodeJsModuleBridge.fn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawStream,
            "error",
            NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "close", NodeJsModuleBridge.fn0(listener))

    override fun close(): KNodePromise<Unit> {
        if (isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var dClose: KNodeDisposable? = null
        dClose = onClose {
            dClose?.dispose()
            resolvers.resolve(Unit)
        }
        NodeJsModuleBridge.call0(rawStream, "destroy")
        return resolvers.promise
    }

    override fun dispose() {
        if (!isDisposed) {
            NodeJsModuleBridge.call0(rawStream, "destroy")
        }
    }
}

internal open class NodeJsDuplexAdapter(
    override val rawStream: JsAny
) : KNodeDuplex, NodeJsNativeStreamOwner {
    private val readableSide = NodeJsReadableAdapter(rawStream)
    private val writableSide = NodeJsWritableAdapter(rawStream)

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val allowHalfOpen: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "allowHalfOpen")) ?: true

    override val isReadable: Boolean get() = readableSide.isReadable
    override val isPaused: Boolean get() = readableSide.isPaused
    override val isEnded: Boolean get() = readableSide.isEnded
    override val bytesRead: Long get() = readableSide.bytesRead

    override val isWritable: Boolean get() = writableSide.isWritable
    override val isFinished: Boolean get() = writableSide.isFinished
    override val bytesWritten: Long get() = writableSide.bytesWritten
    override var highWaterMark: Int
        get() = writableSide.highWaterMark
        set(value) { writableSide.highWaterMark = value }

    override val isDisposed: Boolean get() = readableSide.isDisposed

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = readableSide.read(maxBytes)
    override fun readAll(): KNodePromise<KNodeBuffer> = readableSide.readAll()
    override fun pause(): KNodeReadable = readableSide.pause()
    override fun resume(): KNodeReadable = readableSide.resume()
    override fun unshift(buffer: KNodeBuffer) = readableSide.unshift(buffer)
    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
        readableSide.pipe(destination, endDestination)
    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = readableSide.onData(listener)
    override fun onEnd(listener: () -> Unit): KNodeDisposable = readableSide.onEnd(listener)

    override fun write(buffer: KNodeBuffer): Boolean = writableSide.write(buffer)
    override fun flush(): KNodePromise<Unit> = writableSide.flush()
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = writableSide.end(finalBuffer)
    override fun onDrain(listener: () -> Unit): KNodeDisposable = writableSide.onDrain(listener)
    override fun onFinish(listener: () -> Unit): KNodeDisposable = writableSide.onFinish(listener)

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = readableSide.onError(listener)
    override fun onClose(listener: () -> Unit): KNodeDisposable = readableSide.onClose(listener)
    override fun close(): KNodePromise<Unit> = readableSide.close()
    override fun dispose() = readableSide.dispose()
}

internal open class NodeJsTransformAdapter(
    rawStream: JsAny
) : NodeJsDuplexAdapter(rawStream), KNodeTransform {
    private val collected = mutableListOf<KNodeBuffer>()
    private var endReached = false

    init {
        onData { chunk ->
            collected.add(chunk)
        }
        onEnd {
            endReached = true
        }
    }

    override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> {
        val resolvers = KNodePromise.withResolvers<KNodeBuffer?>(NodeJsHelpers.activeEventLoop())
        val cb = NodeJsModuleBridge.fn1 { err ->
            if (!NodeJsModuleBridge.isNullOrUndefined(err)) {
                resolvers.reject(NodeJsModuleBridge.mapJsFailure(err))
            } else {
                val out = drainCollected()
                resolvers.resolve(out)
            }
        }
        NodeJsModuleBridge.call2(rawStream, "write", NodeJsModuleBridge.toUint8Array(chunk), cb)
        return resolvers.promise
    }

    override fun flushTransform(): KNodePromise<KNodeBuffer?> {
        val resolvers = KNodePromise.withResolvers<KNodeBuffer?>(NodeJsHelpers.activeEventLoop())
        if (endReached) {
            resolvers.resolve(drainCollected())
            return resolvers.promise
        }
        var settled = false
        var dEnd: KNodeDisposable? = null
        var dErr: KNodeDisposable? = null
        dEnd = onEnd {
            if (!settled) {
                settled = true
                dEnd?.dispose()
                dErr?.dispose()
                resolvers.resolve(drainCollected())
            }
        }
        dErr = onError { err ->
            if (!settled) {
                settled = true
                dEnd?.dispose()
                dErr?.dispose()
                resolvers.reject(err)
            }
        }
        NodeJsModuleBridge.call0(rawStream, "end")
        return resolvers.promise
    }

    private fun drainCollected(): KNodeBuffer? {
        if (collected.isEmpty()) return null
        val out = KNodeBuffer.concat(collected)
        collected.clear()
        return out
    }
}
