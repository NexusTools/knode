package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG `ReadableStreamBYOBReader` filling caller-provided [KNodeBuffer] views directly.
 */
class ReadableStreamBYOBReader internal constructor(
    private var ownerStream: ReadableStream?
) {
    internal class ByobRequest(
        val view: KNodeBuffer,
        val resolvers: KNodePromiseResolvers<KNodeWebStreamReadResult>
    )

    private val eventLoop = ownerStream?.eventLoop
    private val lock = KNodePlatformLock()
    private val pendingReads = ArrayDeque<ByobRequest>()
    private val closedResolvers: KNodePromiseResolvers<Unit> = KNodePromise.withResolvers(eventLoop)

    init {
        ownerStream?.attachByobReader(this)
    }

    val closed: KNodePromise<Unit>
        get() = lock.withLock { closedResolvers.promise }

    fun read(view: KNodeBuffer): KNodePromise<KNodeWebStreamReadResult> {
        if (view.length == 0) {
            return KNodePromise.reject(
                KNodeException("BYOB read view must have non-zero byteLength", code = "ERR_INVALID_ARG_VALUE"),
                eventLoop
            )
        }
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("ReadableStreamBYOBReader has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.readFromByobReader(this, view)
    }

    fun cancel(reason: Throwable? = null): KNodePromise<Unit> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("ReadableStreamBYOBReader has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.cancelInternal(reason)
    }

    fun releaseLock() {
        val pair = lock.withLock {
            val s = ownerStream
            if (s == null) {
                null
            } else {
                ownerStream = null
                val reads = pendingReads.toList()
                pendingReads.clear()
                s to reads
            }
        } ?: return
        val (stream, readsToFail) = pair
        val err = KNodeException("BYOB reader lock was released", code = "ERR_INVALID_STATE")
        for (r in readsToFail) {
            r.resolvers.reject(err)
        }
        stream.detachReader(this)
        if (closedResolvers.promise.state.name == "PENDING") {
            closedResolvers.promise.catchError { }
            closedResolvers.reject(err)
        }
    }

    internal fun addPendingRead(request: ByobRequest) {
        lock.withLock { pendingReads.addLast(request) }
    }

    internal fun pollPendingRead(): ByobRequest? = lock.withLock {
        if (pendingReads.isNotEmpty()) pendingReads.removeFirst() else null
    }

    internal fun drainPendingReads(): List<ByobRequest> = lock.withLock {
        val copy = pendingReads.toList()
        pendingReads.clear()
        copy
    }

    internal fun resolveClosed() {
        closedResolvers.resolve(Unit)
    }

    internal fun rejectClosed(reason: Throwable) {
        closedResolvers.reject(reason)
    }
}
