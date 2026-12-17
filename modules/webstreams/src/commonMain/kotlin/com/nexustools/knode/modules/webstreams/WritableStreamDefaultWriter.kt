package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebWritableStreamWriter
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG `WritableStreamDefaultWriter` attached exclusively to a [WritableStream].
 */
class WritableStreamDefaultWriter internal constructor(
    private var ownerStream: WritableStream?
) : KNodeWebWritableStreamWriter {
    private val eventLoop = ownerStream?.eventLoop
    private val lock = KNodePlatformLock()
    private var closedResolvers: KNodePromiseResolvers<Unit> = KNodePromise.withResolvers(eventLoop)
    private var readyResolvers: KNodePromiseResolvers<Unit> = KNodePromise.withResolvers(eventLoop)

    init {
        ownerStream?.attachWriter(this)
    }

    override val closed: KNodePromise<Unit>
        get() = lock.withLock { closedResolvers.promise }

    override val ready: KNodePromise<Unit>
        get() = lock.withLock { readyResolvers.promise }

    override val desiredSize: Int?
        get() = lock.withLock { ownerStream }?.desiredSize

    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("WritableStreamDefaultWriter has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.writeChunk(chunk)
    }

    override fun close(): KNodePromise<Unit> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("WritableStreamDefaultWriter has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.closeInternal()
    }

    override fun abort(reason: Throwable?): KNodePromise<Unit> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("WritableStreamDefaultWriter has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.abortInternal(reason)
    }

    override fun releaseLock() {
        val stream = lock.withLock {
            val s = ownerStream
            ownerStream = null
            s
        } ?: return
        val err = KNodeException("Writer lock was released", code = "ERR_INVALID_STATE")
        if (readyResolvers.promise.state.name == "PENDING") {
            readyResolvers.promise.catchError { }
            readyResolvers.reject(err)
        }
        if (closedResolvers.promise.state.name == "PENDING") {
            closedResolvers.promise.catchError { }
            closedResolvers.reject(err)
        }
        stream.detachWriter(this)
    }

    internal fun setReadyState(isReady: Boolean) {
        val toResolve: KNodePromiseResolvers<Unit>? = lock.withLock {
            val currentPending = readyResolvers.promise.state.name == "PENDING"
            if (isReady) {
                if (currentPending) readyResolvers else null
            } else {
                if (!currentPending) {
                    readyResolvers = KNodePromise.withResolvers(eventLoop)
                }
                null
            }
        }
        toResolve?.resolve(Unit)
    }

    internal fun rejectReady(reason: Throwable) {
        val target = lock.withLock {
            val r = readyResolvers
            if (r.promise.state.name == "PENDING") {
                r
            } else {
                KNodePromise.withResolvers<Unit>(eventLoop).also { readyResolvers = it }
            }
        }
        // WHATWG WritableStreamDefaultWriterEnsureReadyPromiseRejected: mark [[PromiseIsHandled]] = true
        target.promise.catchError { }
        target.reject(reason)
    }

    internal fun resolveClosed() {
        closedResolvers.resolve(Unit)
    }

    internal fun rejectClosed(reason: Throwable) {
        closedResolvers.reject(reason)
    }
}
