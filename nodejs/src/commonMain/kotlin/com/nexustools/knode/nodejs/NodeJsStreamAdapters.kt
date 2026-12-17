@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

internal interface NodeJsNativeStreamOwner {
    val rawStream: NodeStreamExternal
}

internal interface NodeJsReadableOps : KNodeReadable, NodeJsNativeStreamOwner {
    var trackedBytesRead: Long

    override val isReadable: Boolean
        get() = jsAsBoolean(rawStream.readable) ?: (!isEnded && !isDisposed)

    override val isPaused: Boolean
        get() = rawStream.isPaused()

    override val isEnded: Boolean
        get() = rawStream.readableEnded

    override val bytesRead: Long
        get() = jsAsDouble(rawStream.bytesRead)?.toLong() ?: trackedBytesRead

    override val isDisposed: Boolean
        get() = rawStream.destroyed

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (maxBytes <= 0) return KNodePromise.resolve(KNodeBuffer.EMPTY)
        val immediate = mapNodeError {
            val avail = rawStream.readableLength
            if (avail > 0) rawStream.read(minOf(maxBytes, avail)) else rawStream.read(maxBytes)
        }
        if (immediate != null && !jsIsNullOrUndefined(immediate)) {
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

        dReadable = NodeJsHelpers.emitterListenerDisposable(rawStream, "readable", jsFn0 {
            if (settled) return@jsFn0
            val avail = rawStream.readableLength
            val chunk = if (avail > 0) rawStream.read(minOf(maxBytes, avail)) else rawStream.read(maxBytes)
            if (chunk != null && !jsIsNullOrUndefined(chunk)) {
                settled = true
                cleanup()
                val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
                trackedBytesRead += buf.length
                resolvers.resolve(buf)
            } else if (isEnded || isDisposed) {
                settled = true
                cleanup()
                resolvers.resolve(null)
            }
        })
        dEnd = NodeJsHelpers.emitterListenerDisposable(rawStream, "end", jsFn0 {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(null)
            }
        })
        dClose = NodeJsHelpers.emitterListenerDisposable(rawStream, "close", jsFn0 {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(null)
            }
        })
        dError = NodeJsHelpers.emitterListenerDisposable(rawStream, "error", jsFn1 { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(mapJsFailure(err))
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

        dData = onData { chunk -> chunks.add(chunk) }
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
        rawStream.pause()
        return this
    }

    override fun resume(): KNodeReadable {
        rawStream.resume()
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        mapNodeError { rawStream.unshift(kBufferToJsView(buffer)) }
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val resolvers = KNodePromise.withResolvers<Long>(NodeJsHelpers.activeEventLoop())
        var transferred = 0L
        var settled = false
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

        if (destination is NodeJsNativeStreamOwner) {
            val opts = newJsObjectAs<NodePipeOptionsExternal>()
            opts.end = endDestination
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
            rawStream.pipe(destination.rawStream, opts)
            return resolvers.promise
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
        val jsFn = jsFn1 { chunk ->
            val buf = NodeJsHelpers.toKNodeBufferAny(chunk)
            trackedBytesRead += buf.length
            listener(buf)
        }
        return NodeJsHelpers.emitterListenerDisposable(rawStream, "data", jsFn)
    }

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "end", jsFn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "error", jsFn1 { err -> listener(mapJsFailure(err)) })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "close", jsFn0(listener))

    override fun close(): KNodePromise<Unit> {
        if (isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var dClose: KNodeDisposable? = null
        dClose = onClose {
            dClose?.dispose()
            resolvers.resolve(Unit)
        }
        rawStream.destroy()
        return resolvers.promise
    }

    override fun dispose() {
        if (!isDisposed) {
            rawStream.destroy()
        }
    }
}

internal interface NodeJsWritableOps : KNodeWritable, NodeJsNativeStreamOwner {
    var trackedBytesWritten: Long
    var trackedHighWaterMark: Int?

    override val isWritable: Boolean
        get() = jsAsBoolean(rawStream.writable) ?: (!isFinished && !isDisposed)

    override val isFinished: Boolean
        get() = rawStream.writableFinished

    override val bytesWritten: Long
        get() = jsAsDouble(rawStream.bytesWritten)?.toLong() ?: trackedBytesWritten

    override var highWaterMark: Int
        get() = trackedHighWaterMark ?: jsAsInt(rawStream.writableHighWaterMark) ?: 16384
        set(value) {
            trackedHighWaterMark = value
        }

    override val isDisposed: Boolean
        get() = rawStream.destroyed

    override fun write(buffer: KNodeBuffer): Boolean {
        trackedBytesWritten += buffer.length
        return mapNodeError { rawStream.write(kBufferToJsView(buffer)) }
    }

    override fun flush(): KNodePromise<Unit> {
        if (!rawStream.writableNeedDrain) return KNodePromise.resolve(Unit)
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
        val cb = jsFn0 {
            dErr?.dispose()
            resolvers.resolve(Unit)
        }
        dErr = onError { err ->
            dErr?.dispose()
            resolvers.reject(err)
        }
        mapNodeError {
            if (finalBuffer != null) {
                trackedBytesWritten += finalBuffer.length
                rawStream.end(kBufferToJsView(finalBuffer), cb)
            } else {
                rawStream.end(cb)
            }
        }
        return resolvers.promise
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "drain", jsFn0(listener))

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "finish", jsFn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "error", jsFn1 { err -> listener(mapJsFailure(err)) })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "close", jsFn0(listener))

    override fun close(): KNodePromise<Unit> {
        if (isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
        var dClose: KNodeDisposable? = null
        dClose = onClose {
            dClose?.dispose()
            resolvers.resolve(Unit)
        }
        rawStream.destroy()
        return resolvers.promise
    }

    override fun dispose() {
        if (!isDisposed) {
            rawStream.destroy()
        }
    }
}

internal open class NodeJsReadableAdapter(
    override val rawStream: NodeStreamExternal
) : NodeJsReadableOps {
    override var trackedBytesRead: Long = 0L
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
}

internal open class NodeJsWritableAdapter(
    override val rawStream: NodeStreamExternal
) : NodeJsWritableOps {
    override var trackedBytesWritten: Long = 0L
    override var trackedHighWaterMark: Int? = null
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
}

internal open class NodeJsDuplexAdapter(
    override val rawStream: NodeStreamExternal
) : NodeJsReadableOps, NodeJsWritableOps, KNodeDuplex {
    override var trackedBytesRead: Long = 0L
    override var trackedBytesWritten: Long = 0L
    override var trackedHighWaterMark: Int? = null
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val allowHalfOpen: Boolean
        get() = jsAsBoolean(rawStream.allowHalfOpen) ?: true

    override val isDisposed: Boolean
        get() = super<NodeJsReadableOps>.isDisposed

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        super<NodeJsReadableOps>.onError(listener)

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        super<NodeJsReadableOps>.onClose(listener)

    override fun close(): KNodePromise<Unit> =
        super<NodeJsReadableOps>.close()

    override fun dispose() =
        super<NodeJsReadableOps>.dispose()
}

internal open class NodeJsTransformAdapter(
    rawStream: NodeStreamExternal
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
        val cb = jsFn1 { err ->
            if (!jsIsNullOrUndefined(err)) {
                resolvers.reject(mapJsFailure(err))
            } else {
                resolvers.resolve(drainCollected())
            }
        }
        mapNodeError { rawStream.write(kBufferToJsView(chunk), cb) }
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
        rawStream.end()
        return resolvers.promise
    }

    private fun drainCollected(): KNodeBuffer? {
        if (collected.isEmpty()) return null
        val out = KNodeBuffer.concat(collected)
        collected.clear()
        return out
    }
}
