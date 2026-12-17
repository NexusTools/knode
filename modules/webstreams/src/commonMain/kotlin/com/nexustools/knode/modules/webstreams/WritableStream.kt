package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.api.KNodeWebWritableStreamWriter
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG-compliant `WritableStream` with backpressure tracking, serialized sink writes,
 * graceful close draining, and abort propagation.
 */
class WritableStream(
    private val underlyingSink: KNodeWebWritableSink? = null,
    private val queuingStrategy: KNodeWebQueuingStrategy = CountQueuingStrategy(1),
    internal val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeWebWritableStream {
    private enum class StreamState {
        WRITABLE,
        ERRORING,
        ERRORED,
        CLOSED
    }

    private data class WriteRequest(
        val chunk: KNodeBuffer,
        val size: Int,
        val resolvers: KNodePromiseResolvers<Unit>
    )

    private val lock = KNodePlatformLock()
    private var state: StreamState = StreamState.WRITABLE
    private var storedError: Throwable? = null
    private var activeWriter: WritableStreamDefaultWriter? = null

    private var started: Boolean = false
    private var inFlightWrite: Boolean = false
    private val writeQueue = ArrayDeque<WriteRequest>()
    private var queueTotalSize: Int = 0
    private var closeRequest: KNodePromiseResolvers<Unit>? = null
    private var pendingAbortRequest: Pair<Throwable, KNodePromiseResolvers<Unit>>? = null

    init {
        if (underlyingSink != null) {
            eventLoop.withCurrent {
                val startResult = try {
                    underlyingSink.start()
                } catch (t: Throwable) {
                    errorInternal(t)
                    null
                }
                if (startResult != null) {
                    startResult.then(
                        onFulfilled = {
                            lock.withLock { started = true }
                            advanceQueue()
                        },
                        onRejected = { err ->
                            errorInternal(err)
                        }
                    )
                } else {
                    started = true
                }
            }
        } else {
            started = true
        }
    }

    override val locked: Boolean
        get() = lock.withLock { activeWriter != null }

    val desiredSize: Int?
        get() = lock.withLock {
            when (state) {
                StreamState.ERRORING, StreamState.ERRORED -> null
                StreamState.CLOSED -> 0
                StreamState.WRITABLE -> queuingStrategy.highWaterMark - queueTotalSize
            }
        }

    override fun getWriter(): KNodeWebWritableStreamWriter {
        lock.withLock {
            if (activeWriter != null) {
                throw KNodeException("WritableStream is already locked to a writer", code = "ERR_INVALID_STATE")
            }
        }
        return WritableStreamDefaultWriter(this)
    }

    override fun close(): KNodePromise<Unit> {
        val isLocked = lock.withLock { activeWriter != null }
        if (isLocked) {
            return KNodePromise.reject(
                KNodeException("Cannot close a locked WritableStream", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        }
        return closeInternal()
    }

    override fun abort(reason: Throwable?): KNodePromise<Unit> {
        val isLocked = lock.withLock { activeWriter != null }
        if (isLocked) {
            return KNodePromise.reject(
                KNodeException("Cannot abort a locked WritableStream", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        }
        return abortInternal(reason)
    }

    internal fun attachWriter(writer: WritableStreamDefaultWriter) {
        var isReady = false
        var closedErr: Throwable? = null
        var isClosed = false

        lock.withLock {
            if (activeWriter != null) {
                throw KNodeException("WritableStream is already locked", code = "ERR_INVALID_STATE")
            }
            activeWriter = writer
            when (state) {
                StreamState.WRITABLE -> {
                    isReady = closeRequest == null && (queuingStrategy.highWaterMark - queueTotalSize) > 0
                }
                StreamState.ERRORING, StreamState.ERRORED -> {
                    closedErr = storedError ?: KNodeException("WritableStream is errored")
                }
                StreamState.CLOSED -> {
                    isClosed = true
                }
            }
        }

        if (closedErr != null) {
            writer.rejectReady(closedErr)
            writer.rejectClosed(closedErr)
        } else if (isClosed) {
            writer.rejectReady(KNodeException("WritableStream is closed", code = "ERR_INVALID_STATE"))
            writer.resolveClosed()
        } else {
            writer.setReadyState(isReady)
        }
    }

    internal fun detachWriter(writer: WritableStreamDefaultWriter) {
        lock.withLock {
            if (activeWriter === writer) {
                activeWriter = null
            }
        }
    }

    internal fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        var writerToUpdate: WritableStreamDefaultWriter? = null
        var readyNow = true
        var rejectWith: Throwable? = null

        lock.withLock {
            if (closeRequest != null) {
                rejectWith = KNodeException("Cannot write to a closing WritableStream", code = "ERR_INVALID_STATE")
            } else {
                when (state) {
                    StreamState.WRITABLE -> {
                        val sz = queuingStrategy.size(chunk).coerceAtLeast(0)
                        writeQueue.addLast(WriteRequest(chunk, sz, resolvers))
                        queueTotalSize += sz
                        writerToUpdate = activeWriter
                        readyNow = (queuingStrategy.highWaterMark - queueTotalSize) > 0
                    }
                    StreamState.ERRORING, StreamState.ERRORED -> {
                        rejectWith = storedError ?: KNodeException("WritableStream is errored")
                    }
                    StreamState.CLOSED -> {
                        rejectWith = KNodeException("Cannot write to a closed WritableStream", code = "ERR_INVALID_STATE")
                    }
                }
            }
        }

        if (rejectWith != null) {
            return KNodePromise.reject(rejectWith, eventLoop)
        }
        writerToUpdate?.setReadyState(readyNow)
        advanceQueue()
        return resolvers.promise
    }

    internal fun closeInternal(): KNodePromise<Unit> {
        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        var rejectWith: Throwable? = null
        var writerToUpdate: WritableStreamDefaultWriter? = null

        lock.withLock {
            when {
                closeRequest != null -> {
                    rejectWith = KNodeException("WritableStream is already closing or closed", code = "ERR_INVALID_STATE")
                }
                state == StreamState.CLOSED -> {
                    rejectWith = KNodeException("WritableStream is already closed", code = "ERR_INVALID_STATE")
                }
                state == StreamState.ERRORING || state == StreamState.ERRORED -> {
                    rejectWith = storedError ?: KNodeException("WritableStream is errored")
                }
                else -> {
                    closeRequest = resolvers
                    writerToUpdate = activeWriter
                }
            }
        }

        if (rejectWith != null) {
            return KNodePromise.reject(rejectWith, eventLoop)
        }
        writerToUpdate?.setReadyState(false)
        advanceQueue()
        return resolvers.promise
    }

    internal fun abortInternal(reason: Throwable?): KNodePromise<Unit> {
        val effectiveReason = reason ?: KNodeException("WritableStream aborted", code = "ABORT_ERR")
        val abortResolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        var alreadyClosed = false
        var existingErr: Throwable? = null

        lock.withLock {
            when (state) {
                StreamState.CLOSED -> alreadyClosed = true
                StreamState.ERRORED -> existingErr = storedError
                StreamState.ERRORING -> {
                    pendingAbortRequest = effectiveReason to abortResolvers
                }
                StreamState.WRITABLE -> {
                    state = StreamState.ERRORING
                    storedError = effectiveReason
                    pendingAbortRequest = effectiveReason to abortResolvers
                }
            }
        }

        if (alreadyClosed) return KNodePromise.resolve(Unit, eventLoop)
        if (existingErr != null) return KNodePromise.resolve(Unit, eventLoop)

        finishErroringIfIdle()
        return abortResolvers.promise
    }

    internal fun errorInternal(reason: Throwable) {
        val transitioned = lock.withLock {
            if (state != StreamState.WRITABLE) {
                false
            } else {
                state = StreamState.ERRORING
                storedError = reason
                true
            }
        }
        if (transitioned) {
            finishErroringIfIdle()
        }
    }

    private fun advanceQueue() {
        var nextReq: WriteRequest? = null
        var pendingClose: KNodePromiseResolvers<Unit>? = null
        var isErroring = false

        val shouldProceed = lock.withLock {
            if (!started || inFlightWrite) {
                false
            } else if (state == StreamState.ERRORING) {
                isErroring = true
                true
            } else if (state != StreamState.WRITABLE) {
                false
            } else if (writeQueue.isNotEmpty()) {
                nextReq = writeQueue.removeFirst()
                inFlightWrite = true
                true
            } else {
                pendingClose = closeRequest
                true
            }
        }
        if (!shouldProceed) return

        if (isErroring) {
            finishErroringIfIdle()
            return
        }

        val req = nextReq
        if (req != null) {
            executeWrite(req)
            return
        }

        val closeToRun = pendingClose
        if (closeToRun != null) {
            executeClose(closeToRun)
        }
    }

    private fun executeWrite(req: WriteRequest) {
        val promise = try {
            underlyingSink?.write(req.chunk)
        } catch (t: Throwable) {
            onWriteFailed(req, t)
            return
        }
        if (promise != null) {
            promise.then(
                onFulfilled = { onWriteSucceeded(req) },
                onRejected = { err -> onWriteFailed(req, err) }
            )
        } else {
            onWriteSucceeded(req)
        }
    }

    private fun onWriteSucceeded(req: WriteRequest) {
        var writerToUpdate: WritableStreamDefaultWriter? = null
        var readyNow = false
        lock.withLock {
            inFlightWrite = false
            queueTotalSize = (queueTotalSize - req.size).coerceAtLeast(0)
            if (state == StreamState.WRITABLE && closeRequest == null) {
                writerToUpdate = activeWriter
                readyNow = (queuingStrategy.highWaterMark - queueTotalSize) > 0
            }
        }
        req.resolvers.resolve(Unit)
        writerToUpdate?.setReadyState(readyNow)
        if (lock.withLock { state == StreamState.ERRORING }) {
            finishErroringIfIdle()
        } else {
            advanceQueue()
        }
    }

    private fun onWriteFailed(req: WriteRequest, err: Throwable) {
        lock.withLock {
            inFlightWrite = false
            queueTotalSize = (queueTotalSize - req.size).coerceAtLeast(0)
            if (state == StreamState.WRITABLE) {
                state = StreamState.ERRORING
                storedError = err
            }
        }
        req.resolvers.reject(err)
        finishErroringIfIdle()
    }

    private fun executeClose(closeResolvers: KNodePromiseResolvers<Unit>) {
        val promise = try {
            underlyingSink?.close()
        } catch (t: Throwable) {
            onCloseFailed(closeResolvers, t)
            return
        }
        if (promise != null) {
            promise.then(
                onFulfilled = { onCloseSucceeded(closeResolvers) },
                onRejected = { err -> onCloseFailed(closeResolvers, err) }
            )
        } else {
            onCloseSucceeded(closeResolvers)
        }
    }

    private fun onCloseSucceeded(closeResolvers: KNodePromiseResolvers<Unit>) {
        val writer = lock.withLock {
            state = StreamState.CLOSED
            activeWriter
        }
        closeResolvers.resolve(Unit)
        writer?.resolveClosed()
    }

    private fun onCloseFailed(closeResolvers: KNodePromiseResolvers<Unit>, err: Throwable) {
        val writer = lock.withLock {
            state = StreamState.ERRORED
            storedError = err
            activeWriter
        }
        closeResolvers.reject(err)
        writer?.rejectClosed(err)
    }

    private fun finishErroringIfIdle() {
        var queuedToFail: List<WriteRequest> = emptyList()
        var closeToFail: KNodePromiseResolvers<Unit>? = null
        var abortPair: Pair<Throwable, KNodePromiseResolvers<Unit>>? = null
        var writer: WritableStreamDefaultWriter? = null
        var reason: Throwable = KNodeException("WritableStream errored")

        val shouldFinish = lock.withLock {
            if (state != StreamState.ERRORING || inFlightWrite) {
                false
            } else {
                state = StreamState.ERRORED
                reason = storedError ?: KNodeException("WritableStream errored")
                queuedToFail = writeQueue.toList()
                writeQueue.clear()
                queueTotalSize = 0
                closeToFail = closeRequest
                closeRequest = null
                abortPair = pendingAbortRequest
                pendingAbortRequest = null
                writer = activeWriter
                true
            }
        }
        if (!shouldFinish) return

        for (req in queuedToFail) {
            req.resolvers.reject(reason)
        }
        closeToFail?.reject(reason)
        writer?.rejectReady(reason)
        writer?.rejectClosed(reason)

        val resolvedAbort = abortPair
        if (resolvedAbort != null) {
            val (abortReason, abortResolvers) = resolvedAbort
            val sinkAbortPromise = try {
                underlyingSink?.abort(abortReason)
            } catch (t: Throwable) {
                abortResolvers.reject(t)
                return
            }
            if (sinkAbortPromise != null) {
                sinkAbortPromise.then(
                    onFulfilled = { abortResolvers.resolve(Unit) },
                    onRejected = { err -> abortResolvers.reject(err) }
                )
            } else {
                abortResolvers.resolve(Unit)
            }
        }
    }
}
