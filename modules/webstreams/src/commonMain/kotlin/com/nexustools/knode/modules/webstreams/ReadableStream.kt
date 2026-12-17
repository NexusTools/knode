package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebReadableStreamReader
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * WHATWG-compliant `ReadableStream` supporting default & BYOB readers, queuing backpressure,
 * `cancel`, `pipeTo`, `pipeThrough`, and `tee`.
 */
class ReadableStream(
    private val underlyingSource: KNodeWebReadableSource? = null,
    private val queuingStrategy: KNodeWebQueuingStrategy = CountQueuingStrategy(1),
    internal val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeWebReadableStream {
    private enum class StreamState {
        READABLE,
        CLOSED,
        ERRORED
    }

    private data class QueuedEntry(
        val buffer: KNodeBuffer,
        val size: Int
    )

    private val lock = KNodePlatformLock()
    private var state: StreamState = StreamState.READABLE
    private var storedError: Throwable? = null
    private var activeReader: Any? = null

    private val queue = ArrayDeque<QueuedEntry>()
    private var queueTotalSize: Int = 0
    private var started: Boolean = false
    private var pulling: Boolean = false
    private var pullAgain: Boolean = false
    private var closeRequested: Boolean = false

    init {
        if (underlyingSource != null) {
            eventLoop.withCurrent {
                val startResult = try {
                    underlyingSource.start(
                        enqueue = { chunk -> enqueue(chunk) },
                        close = { close() },
                        error = { err -> error(err) }
                    )
                } catch (t: Throwable) {
                    error(t)
                    null
                }
                if (startResult != null) {
                    startResult.then(
                        onFulfilled = {
                            lock.withLock { started = true }
                            callPullIfNeeded()
                        },
                        onRejected = { err ->
                            error(err)
                        }
                    )
                } else {
                    lock.withLock { started = true }
                    callPullIfNeeded()
                }
            }
        } else {
            started = true
        }
    }

    override val locked: Boolean
        get() = lock.withLock { activeReader != null }

    val desiredSize: Int?
        get() = lock.withLock {
            when (state) {
                StreamState.ERRORED -> null
                StreamState.CLOSED -> 0
                StreamState.READABLE -> queuingStrategy.highWaterMark - queueTotalSize
            }
        }

    override fun getReader(): KNodeWebReadableStreamReader {
        lock.withLock {
            if (activeReader != null) {
                throw KNodeException("ReadableStream is already locked to a reader", code = "ERR_INVALID_STATE")
            }
        }
        return ReadableStreamDefaultReader(this)
    }

    fun getBYOBReader(): ReadableStreamBYOBReader {
        lock.withLock {
            if (activeReader != null) {
                throw KNodeException("ReadableStream is already locked to a reader", code = "ERR_INVALID_STATE")
            }
        }
        return ReadableStreamBYOBReader(this)
    }

    fun enqueue(chunk: KNodeBuffer) {
        var defaultWaiter: KNodePromiseResolvers<KNodeWebStreamReadResult>? = null
        var byobWaiter: ReadableStreamBYOBReader.ByobRequest? = null
        var shouldPull = false
        var remainingForByob: KNodeBuffer? = null

        lock.withLock {
            if (state != StreamState.READABLE || closeRequested) {
                throw KNodeException("Cannot enqueue into a closed or errored ReadableStream", code = "ERR_INVALID_STATE")
            }
            val reader = activeReader
            if (reader is ReadableStreamDefaultReader) {
                val waiter = reader.pollPendingRead()
                if (waiter != null) {
                    defaultWaiter = waiter
                } else {
                    val sz = queuingStrategy.size(chunk).coerceAtLeast(0)
                    queue.addLast(QueuedEntry(chunk, sz))
                    queueTotalSize += sz
                }
            } else if (reader is ReadableStreamBYOBReader) {
                val waiter = reader.pollPendingRead()
                if (waiter != null) {
                    byobWaiter = waiter
                    val copied = chunk.copy(waiter.view, 0, 0, chunk.length)
                    if (copied < chunk.length) {
                        val rem = chunk.subarray(copied)
                        val sz = queuingStrategy.size(rem).coerceAtLeast(0)
                        queue.addLast(QueuedEntry(rem, sz))
                        queueTotalSize += sz
                    }
                    remainingForByob = waiter.view.subarray(0, copied)
                } else {
                    val sz = queuingStrategy.size(chunk).coerceAtLeast(0)
                    queue.addLast(QueuedEntry(chunk, sz))
                    queueTotalSize += sz
                }
            } else {
                val sz = queuingStrategy.size(chunk).coerceAtLeast(0)
                queue.addLast(QueuedEntry(chunk, sz))
                queueTotalSize += sz
            }
            shouldPull = shouldCallPullLocked()
        }

        val resolvedDefault = defaultWaiter
        val resolvedByob = byobWaiter
        if (resolvedDefault != null) {
            resolvedDefault.resolve(KNodeWebStreamReadResult(value = chunk, done = false))
        } else if (resolvedByob != null) {
            resolvedByob.resolvers.resolve(KNodeWebStreamReadResult(value = remainingForByob, done = false))
        }
        if (shouldPull) {
            callPullIfNeeded()
        }
    }

    fun close() {
        var defaultReadsToClose: List<KNodePromiseResolvers<KNodeWebStreamReadResult>> = emptyList()
        var byobReadsToClose: List<ReadableStreamBYOBReader.ByobRequest> = emptyList()
        var readerToNotify: Any? = null

        val shouldProcess = lock.withLock {
            if (state != StreamState.READABLE || closeRequested) {
                false
            } else {
                closeRequested = true
                if (queue.isEmpty()) {
                    state = StreamState.CLOSED
                    val reader = activeReader
                    readerToNotify = reader
                    if (reader is ReadableStreamDefaultReader) {
                        defaultReadsToClose = reader.drainPendingReads()
                    } else if (reader is ReadableStreamBYOBReader) {
                        byobReadsToClose = reader.drainPendingReads()
                    }
                }
                true
            }
        }
        if (!shouldProcess) return

        for (r in defaultReadsToClose) {
            r.resolve(KNodeWebStreamReadResult(value = null, done = true))
        }
        for (r in byobReadsToClose) {
            r.resolvers.resolve(KNodeWebStreamReadResult(value = null, done = true))
        }
        when (val notifyTarget = readerToNotify) {
            is ReadableStreamDefaultReader -> notifyTarget.resolveClosed()
            is ReadableStreamBYOBReader -> notifyTarget.resolveClosed()
        }
    }

    fun error(reason: Throwable) {
        var defaultReadsToFail: List<KNodePromiseResolvers<KNodeWebStreamReadResult>> = emptyList()
        var byobReadsToFail: List<ReadableStreamBYOBReader.ByobRequest> = emptyList()
        var readerToNotify: Any? = null

        val shouldProcess = lock.withLock {
            if (state != StreamState.READABLE) {
                false
            } else {
                state = StreamState.ERRORED
                storedError = reason
                queue.clear()
                queueTotalSize = 0
                val reader = activeReader
                readerToNotify = reader
                if (reader is ReadableStreamDefaultReader) {
                    defaultReadsToFail = reader.drainPendingReads()
                } else if (reader is ReadableStreamBYOBReader) {
                    byobReadsToFail = reader.drainPendingReads()
                }
                true
            }
        }
        if (!shouldProcess) return

        for (r in defaultReadsToFail) r.reject(reason)
        for (r in byobReadsToFail) r.resolvers.reject(reason)
        when (val notifyTarget = readerToNotify) {
            is ReadableStreamDefaultReader -> notifyTarget.rejectClosed(reason)
            is ReadableStreamBYOBReader -> notifyTarget.rejectClosed(reason)
        }
    }

    override fun cancel(reason: Throwable?): KNodePromise<Unit> {
        val isLocked = lock.withLock { activeReader != null }
        if (isLocked) {
            return KNodePromise.reject(
                KNodeException("Cannot cancel a locked ReadableStream", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        }
        return cancelInternal(reason)
    }

    override fun pipeTo(
        destination: KNodeWebWritableStream,
        signal: KNodeAbortSignal?
    ): KNodePromise<Unit> = pipeTo(
        destination = destination,
        signal = signal,
        preventClose = false,
        preventAbort = false,
        preventCancel = false
    )

    fun pipeTo(
        destination: KNodeWebWritableStream,
        signal: KNodeAbortSignal? = null,
        preventClose: Boolean = false,
        preventAbort: Boolean = false,
        preventCancel: Boolean = false
    ): KNodePromise<Unit> {
        if (locked) {
            return KNodePromise.reject(
                KNodeException("Cannot pipeTo from a locked ReadableStream", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        }
        if (destination.locked) {
            return KNodePromise.reject(
                KNodeException("Cannot pipeTo into a locked WritableStream", code = "ERR_INVALID_STATE"),
                eventLoop
            )
        }
        if (signal != null && signal.aborted) {
            val abortErr = signal.reason ?: KNodeAbortError()
            return shutdownPipeWithError(null, null, abortErr, destination, preventAbort, preventCancel)
        }

        val reader = getReader()
        val writer = destination.getWriter()
        // WHATWG ReadableStreamPipeTo sets [[PromiseIsHandled]] = true on internal reader/writer promises
        reader.closed.catchError { }
        writer.closed.catchError { }
        writer.ready.catchError { }
        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        val pipeLock = KNodePlatformLock()
        var shuttingDown = false
        var abortDisp: KNodeDisposable? = null

        fun finishSuccess() {
            val first = pipeLock.withLock {
                if (shuttingDown) false
                else {
                    shuttingDown = true
                    true
                }
            }
            if (!first) return
            abortDisp?.dispose()
            if (preventClose) {
                reader.releaseLock()
                writer.releaseLock()
                resolvers.resolve(Unit)
            } else {
                writer.close().then(
                    onFulfilled = {
                        reader.releaseLock()
                        writer.releaseLock()
                        resolvers.resolve(Unit)
                    },
                    onRejected = { err ->
                        reader.releaseLock()
                        writer.releaseLock()
                        resolvers.reject(err)
                    }
                )
            }
        }

        fun finishFailure(err: Throwable, abortDest: Boolean, cancelSrc: Boolean) {
            val first = pipeLock.withLock {
                if (shuttingDown) false
                else {
                    shuttingDown = true
                    true
                }
            }
            if (!first) return
            abortDisp?.dispose()
            val actions = mutableListOf<KNodePromise<Unit>>()
            if (abortDest && !preventAbort) {
                actions.add(writer.abort(err))
            }
            if (cancelSrc && !preventCancel) {
                actions.add(reader.cancel(err))
            }
            if (actions.isEmpty()) {
                reader.releaseLock()
                writer.releaseLock()
                resolvers.reject(err)
            } else {
                KNodePromise.allSettled(actions, eventLoop).then {
                    reader.releaseLock()
                    writer.releaseLock()
                    resolvers.reject(err)
                }
            }
        }

        if (signal != null) {
            abortDisp = signal.addAbortListener { reason ->
                finishFailure(reason, abortDest = true, cancelSrc = true)
            }
        }

        fun pump() {
            if (pipeLock.withLock { shuttingDown }) return
            writer.ready.then(
                onFulfilled = {
                    if (pipeLock.withLock { shuttingDown }) return@then
                    reader.read().then(
                        onFulfilled = { result ->
                            if (pipeLock.withLock { shuttingDown }) return@then
                            val chunk = result.value
                            if (result.done || chunk == null) {
                                finishSuccess()
                            } else {
                                writer.write(chunk).then(
                                    onFulfilled = { pump() },
                                    onRejected = { err -> finishFailure(err, abortDest = false, cancelSrc = true) }
                                )
                            }
                        },
                        onRejected = { err ->
                            finishFailure(err, abortDest = true, cancelSrc = false)
                        }
                    )
                },
                onRejected = { err ->
                    finishFailure(err, abortDest = false, cancelSrc = true)
                }
            )
        }

        pump()
        return resolvers.promise
    }

    override fun pipeThrough(
        transform: KNodeWebTransformStream,
        signal: KNodeAbortSignal?
    ): KNodeWebReadableStream {
        pipeTo(transform.writable, signal).catchError { /* Downstream readable/writable carries failure */ }
        return transform.readable
    }

    override fun tee(): Pair<KNodeWebReadableStream, KNodeWebReadableStream> {
        val reader = getReader()
        // WHATWG ReadableStreamTee tracks source errors via branch1/branch2; internal reader.closed is handled
        reader.closed.catchError { }
        val teeLock = KNodePlatformLock()
        var canceled1 = false
        var canceled2 = false
        var reason1: Throwable? = null
        var reason2: Throwable? = null
        val cancelResolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        var reading = false
        var readAgain = false
        var closedOrErrored = false

        lateinit var branch1: ReadableStream
        lateinit var branch2: ReadableStream

        fun pullLoop() {
            val shouldStart = teeLock.withLock {
                if (closedOrErrored) {
                    false
                } else if (reading) {
                    readAgain = true
                    false
                } else {
                    reading = true
                    true
                }
            }
            if (!shouldStart) return

            reader.read().then(
                onFulfilled = { res ->
                    var needAgain = false
                    var cancel1 = false
                    var cancel2 = false
                    teeLock.withLock {
                        reading = false
                        needAgain = readAgain
                        readAgain = false
                        cancel1 = canceled1
                        cancel2 = canceled2
                    }
                    val chunk = res.value
                    if (res.done || chunk == null) {
                        teeLock.withLock { closedOrErrored = true }
                        if (!cancel1) branch1.close()
                        if (!cancel2) branch2.close()
                        cancelResolvers.resolve(Unit)
                    } else {
                        if (!cancel1) branch1.enqueue(chunk)
                        if (!cancel2) branch2.enqueue(KNodeBuffer.from(chunk))
                        if (needAgain) pullLoop()
                    }
                },
                onRejected = { err ->
                    teeLock.withLock {
                        reading = false
                        closedOrErrored = true
                    }
                    branch1.error(err)
                    branch2.error(err)
                    cancelResolvers.resolve(Unit)
                }
            )
        }

        fun onBranchCancel(branchIndex: Int, reason: Throwable?): KNodePromise<Unit> {
            val bothCanceled = teeLock.withLock {
                if (branchIndex == 1) {
                    canceled1 = true
                    reason1 = reason
                } else {
                    canceled2 = true
                    reason2 = reason
                }
                canceled1 && canceled2
            }
            if (bothCanceled) {
                val composite = KNodeException(
                    message = "Both tee branches canceled",
                    cause = reason1 ?: reason2,
                    code = "ERR_STREAM_CANCELED"
                )
                reader.cancel(composite).then(
                    onFulfilled = { cancelResolvers.resolve(Unit) },
                    onRejected = { err -> cancelResolvers.reject(err) }
                )
            }
            return cancelResolvers.promise
        }

        branch1 = ReadableStream(
            underlyingSource = object : KNodeWebReadableSource {
                override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? {
                    pullLoop()
                    return null
                }

                override fun cancel(reason: Throwable?): KNodePromise<Unit> = onBranchCancel(1, reason)
            },
            eventLoop = eventLoop
        )

        branch2 = ReadableStream(
            underlyingSource = object : KNodeWebReadableSource {
                override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? {
                    pullLoop()
                    return null
                }

                override fun cancel(reason: Throwable?): KNodePromise<Unit> = onBranchCancel(2, reason)
            },
            eventLoop = eventLoop
        )

        return branch1 to branch2
    }

    internal fun attachDefaultReader(reader: ReadableStreamDefaultReader) {
        var notifyClosed = false
        var notifyErr: Throwable? = null
        lock.withLock {
            if (activeReader != null) {
                throw KNodeException("ReadableStream is already locked", code = "ERR_INVALID_STATE")
            }
            activeReader = reader
            when (state) {
                StreamState.CLOSED -> notifyClosed = true
                StreamState.ERRORED -> notifyErr = storedError
                StreamState.READABLE -> Unit
            }
        }
        if (notifyClosed) reader.resolveClosed()
        val err = notifyErr
        if (err != null) reader.rejectClosed(err)
    }

    internal fun attachByobReader(reader: ReadableStreamBYOBReader) {
        var notifyClosed = false
        var notifyErr: Throwable? = null
        lock.withLock {
            if (activeReader != null) {
                throw KNodeException("ReadableStream is already locked", code = "ERR_INVALID_STATE")
            }
            activeReader = reader
            when (state) {
                StreamState.CLOSED -> notifyClosed = true
                StreamState.ERRORED -> notifyErr = storedError
                StreamState.READABLE -> Unit
            }
        }
        if (notifyClosed) reader.resolveClosed()
        val err = notifyErr
        if (err != null) reader.rejectClosed(err)
    }

    internal fun detachReader(reader: Any) {
        lock.withLock {
            if (activeReader === reader) {
                activeReader = null
            }
        }
    }

    internal fun readFromDefaultReader(reader: ReadableStreamDefaultReader): KNodePromise<KNodeWebStreamReadResult> {
        var immediateResult: KNodePromise<KNodeWebStreamReadResult>? = null
        var shouldCloseAfterDrain = false
        var shouldPull = false
        val resolvers = KNodePromise.withResolvers<KNodeWebStreamReadResult>(eventLoop)

        lock.withLock {
            if (activeReader !== reader) {
                immediateResult = KNodePromise.reject(
                    KNodeException("Reader is not the active lock holder", code = "ERR_INVALID_STATE"),
                    eventLoop
                )
            } else if (queue.isNotEmpty()) {
                val entry = queue.removeFirst()
                queueTotalSize = (queueTotalSize - entry.size).coerceAtLeast(0)
                if (closeRequested && queue.isEmpty()) {
                    state = StreamState.CLOSED
                    shouldCloseAfterDrain = true
                }
                shouldPull = shouldCallPullLocked()
                immediateResult = KNodePromise.resolve(KNodeWebStreamReadResult(value = entry.buffer, done = false), eventLoop)
            } else {
                when (state) {
                    StreamState.CLOSED -> {
                        immediateResult = KNodePromise.resolve(KNodeWebStreamReadResult(value = null, done = true), eventLoop)
                    }
                    StreamState.ERRORED -> {
                        immediateResult = KNodePromise.reject(
                            storedError ?: KNodeException("ReadableStream is errored"),
                            eventLoop
                        )
                    }
                    StreamState.READABLE -> {
                        reader.addPendingRead(resolvers)
                        shouldPull = shouldCallPullLocked()
                    }
                }
            }
        }

        if (shouldCloseAfterDrain) {
            reader.resolveClosed()
        }
        if (shouldPull) {
            callPullIfNeeded()
        }
        return immediateResult ?: resolvers.promise
    }

    internal fun readFromByobReader(
        reader: ReadableStreamBYOBReader,
        view: KNodeBuffer
    ): KNodePromise<KNodeWebStreamReadResult> {
        var immediateResult: KNodePromise<KNodeWebStreamReadResult>? = null
        var shouldCloseAfterDrain = false
        var shouldPull = false
        val resolvers = KNodePromise.withResolvers<KNodeWebStreamReadResult>(eventLoop)

        lock.withLock {
            if (activeReader !== reader) {
                immediateResult = KNodePromise.reject(
                    KNodeException("BYOB reader is not the active lock holder", code = "ERR_INVALID_STATE"),
                    eventLoop
                )
            } else if (queue.isNotEmpty()) {
                val entry = queue.removeFirst()
                queueTotalSize = (queueTotalSize - entry.size).coerceAtLeast(0)
                val copied = entry.buffer.copy(view, 0, 0, entry.buffer.length)
                if (copied < entry.buffer.length) {
                    val rem = entry.buffer.subarray(copied)
                    val remSize = queuingStrategy.size(rem).coerceAtLeast(0)
                    queue.addFirst(QueuedEntry(rem, remSize))
                    queueTotalSize += remSize
                }
                if (closeRequested && queue.isEmpty()) {
                    state = StreamState.CLOSED
                    shouldCloseAfterDrain = true
                }
                shouldPull = shouldCallPullLocked()
                immediateResult = KNodePromise.resolve(
                    KNodeWebStreamReadResult(value = view.subarray(0, copied), done = false),
                    eventLoop
                )
            } else {
                when (state) {
                    StreamState.CLOSED -> {
                        immediateResult = KNodePromise.resolve(KNodeWebStreamReadResult(value = null, done = true), eventLoop)
                    }
                    StreamState.ERRORED -> {
                        immediateResult = KNodePromise.reject(
                            storedError ?: KNodeException("ReadableStream is errored"),
                            eventLoop
                        )
                    }
                    StreamState.READABLE -> {
                        reader.addPendingRead(ReadableStreamBYOBReader.ByobRequest(view, resolvers))
                        shouldPull = shouldCallPullLocked()
                    }
                }
            }
        }

        if (shouldCloseAfterDrain) {
            reader.resolveClosed()
        }
        if (shouldPull) {
            callPullIfNeeded()
        }
        return immediateResult ?: resolvers.promise
    }

    internal fun cancelInternal(reason: Throwable?): KNodePromise<Unit> {
        var alreadyDone = false
        var alreadyErr: Throwable? = null
        var defaultReadsToClose: List<KNodePromiseResolvers<KNodeWebStreamReadResult>> = emptyList()
        var byobReadsToClose: List<ReadableStreamBYOBReader.ByobRequest> = emptyList()
        var readerToNotify: Any? = null

        lock.withLock {
            when (state) {
                StreamState.CLOSED -> alreadyDone = true
                StreamState.ERRORED -> alreadyErr = storedError
                StreamState.READABLE -> {
                    state = StreamState.CLOSED
                    closeRequested = true
                    queue.clear()
                    queueTotalSize = 0
                    val reader = activeReader
                    readerToNotify = reader
                    if (reader is ReadableStreamDefaultReader) {
                        defaultReadsToClose = reader.drainPendingReads()
                    } else if (reader is ReadableStreamBYOBReader) {
                        byobReadsToClose = reader.drainPendingReads()
                    }
                }
            }
        }

        if (alreadyDone) return KNodePromise.resolve(Unit, eventLoop)
        val err = alreadyErr
        if (err != null) return KNodePromise.reject(err, eventLoop)

        for (r in defaultReadsToClose) {
            r.resolve(KNodeWebStreamReadResult(value = null, done = true))
        }
        for (r in byobReadsToClose) {
            r.resolvers.resolve(KNodeWebStreamReadResult(value = null, done = true))
        }
        when (val notifyTarget = readerToNotify) {
            is ReadableStreamDefaultReader -> notifyTarget.resolveClosed()
            is ReadableStreamBYOBReader -> notifyTarget.resolveClosed()
        }

        val cancelPromise = try {
            underlyingSource?.cancel(reason)
        } catch (t: Throwable) {
            return KNodePromise.reject(t, eventLoop)
        }
        return cancelPromise ?: KNodePromise.resolve(Unit, eventLoop)
    }

    private fun shutdownPipeWithError(
        reader: ReadableStreamDefaultReader?,
        writer: WritableStreamDefaultWriter?,
        err: Throwable,
        destination: KNodeWebWritableStream,
        preventAbort: Boolean,
        preventCancel: Boolean
    ): KNodePromise<Unit> {
        val actions = mutableListOf<KNodePromise<Unit>>()
        if (!preventAbort) {
            actions.add(destination.abort(err))
        }
        if (!preventCancel) {
            actions.add(cancelInternal(err))
        }
        return if (actions.isEmpty()) {
            reader?.releaseLock()
            writer?.releaseLock()
            KNodePromise.reject(err, eventLoop)
        } else {
            KNodePromise.allSettled(actions, eventLoop).thenCompose {
                reader?.releaseLock()
                writer?.releaseLock()
                KNodePromise.reject(err, eventLoop)
            }
        }
    }

    private fun shouldCallPullLocked(): Boolean {
        if (underlyingSource == null || !started || state != StreamState.READABLE || closeRequested) {
            return false
        }
        val desired = queuingStrategy.highWaterMark - queueTotalSize
        return desired > 0
    }

    private fun callPullIfNeeded() {
        val source = underlyingSource ?: return
        val canPull = lock.withLock {
            if (!shouldCallPullLocked()) return@withLock false
            if (pulling) {
                pullAgain = true
                return@withLock false
            }
            pulling = true
            true
        }
        if (!canPull) return

        val promise = try {
            source.pull(
                enqueue = { chunk -> enqueue(chunk) },
                close = { close() },
                error = { err -> error(err) }
            )
        } catch (t: Throwable) {
            error(t)
            return
        }

        fun onPullSettled() {
            val again = lock.withLock {
                pulling = false
                val r = pullAgain
                pullAgain = false
                r && shouldCallPullLocked()
            }
            if (again) {
                callPullIfNeeded()
            }
        }

        if (promise != null) {
            promise.then(
                onFulfilled = { onPullSettled() },
                onRejected = { err ->
                    lock.withLock { pulling = false; pullAgain = false }
                    error(err)
                }
            )
        } else {
            onPullSettled()
        }
    }
}
