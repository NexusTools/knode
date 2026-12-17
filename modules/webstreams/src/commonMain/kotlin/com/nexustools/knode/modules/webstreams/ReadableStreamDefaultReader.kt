package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebReadableStreamReader
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG `ReadableStreamDefaultReader` attached exclusively to a [ReadableStream].
 */
class ReadableStreamDefaultReader internal constructor(
    private var ownerStream: ReadableStream?
) : KNodeWebReadableStreamReader {
    private val eventLoop = ownerStream?.eventLoop
    private val lock = KNodePlatformLock()
    private val pendingReads = ArrayDeque<KNodePromiseResolvers<KNodeWebStreamReadResult>>()
    private var closedResolvers: KNodePromiseResolvers<Unit> = KNodePromise.withResolvers(eventLoop)

    init {
        ownerStream?.attachDefaultReader(this)
    }

    override val closed: KNodePromise<Unit>
        get() = lock.withLock { closedResolvers.promise }

    override fun read(): KNodePromise<KNodeWebStreamReadResult> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("ReadableStreamDefaultReader has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.readFromDefaultReader(this)
    }

    override fun cancel(reason: Throwable?): KNodePromise<Unit> {
        val stream = lock.withLock { ownerStream }
            ?: return KNodePromise.reject(
                KNodeException("ReadableStreamDefaultReader has been released", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        return stream.cancelInternal(reason)
    }

    override fun releaseLock() {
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
        val err = KNodeException("Reader lock was released", code = "ERR_INVALID_STATE")
        for (r in readsToFail) {
            r.reject(err)
        }
        stream.detachReader(this)
        lock.withLock {
            val prev = closedResolvers
            if (prev.promise.state.name == "PENDING") {
                prev.promise.catchError { }
                prev.reject(err)
            }
        }
    }

    internal fun addPendingRead(resolvers: KNodePromiseResolvers<KNodeWebStreamReadResult>) {
        lock.withLock {
            pendingReads.addLast(resolvers)
        }
    }

    internal fun pollPendingRead(): KNodePromiseResolvers<KNodeWebStreamReadResult>? = lock.withLock {
        if (pendingReads.isNotEmpty()) pendingReads.removeFirst() else null
    }

    internal fun drainPendingReads(): List<KNodePromiseResolvers<KNodeWebStreamReadResult>> = lock.withLock {
        val copy = pendingReads.toList()
        pendingReads.clear()
        copy
    }

    internal fun resolveClosed() {
        val r = lock.withLock { closedResolvers }
        r.resolve(Unit)
    }

    internal fun rejectClosed(reason: Throwable) {
        val r = lock.withLock { closedResolvers }
        r.reject(reason)
    }
}
