package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Shared readable stream state machine backing [Readable], [Duplex], [Transform], and [PassThrough].
 */
internal class ReadableState(
    private val emitter: KNodeEventEmitter,
    private val options: KNodeStreamOptions,
    private val onDemandRead: ((Int) -> Unit)? = null
) {
    private val lock = KNodePlatformLock()
    private val queue = ArrayDeque<KNodeBuffer>()
    private var queuedBytes = 0
    private var bytesReadCount = 0L
    private var pausedFlag = true
    private var flowingActivated = false
    private var eofPushed = false
    private var endEmitted = false
    private var disposedFlag = false
    private var errored: Throwable? = null
    private var reading = false
    private var pushedDuringRead = false
    private var inFlightDataCount = 0
    private val waiters = mutableListOf<Pair<Int, com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>>>()

    var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    val isReadable: Boolean
        get() = lock.withLock { !disposedFlag && !endEmitted && errored == null }

    val isPaused: Boolean
        get() = lock.withLock { pausedFlag }

    val isEnded: Boolean
        get() = lock.withLock { endEmitted }

    val bytesRead: Long
        get() = lock.withLock { bytesReadCount }

    val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    fun push(chunk: KNodeBuffer?): Boolean {
        if (chunk == null) {
            var waitersToComplete: List<com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>> = emptyList()
            var emitEndNow = false
            val shouldContinue = lock.withLock {
                if (disposedFlag || eofPushed) return@withLock false
                eofPushed = true
                if (queue.isEmpty() && inFlightDataCount == 0) {
                    waitersToComplete = waiters.map { it.second }
                    waiters.clear()
                    if (!endEmitted) {
                        endEmitted = true
                        emitEndNow = true
                    }
                }
                true
            }
            if (!shouldContinue) return false
            for (w in waitersToComplete) w.resolve(null)
            if (emitEndNow) {
                emitter.emit("end")
            }
            return false
        }

        if (chunk.length == 0) {
            return lock.withLock { queuedBytes < options.highWaterMark && !eofPushed && !disposedFlag }
        }

        var directWaiter: com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>? = null
        var deliveredWaiterChunk: KNodeBuffer? = null
        var emitFlowingChunk: KNodeBuffer? = null
        val belowHwm: Boolean

        val accepted = lock.withLock {
            if (disposedFlag || eofPushed || errored != null) {
                return@withLock false
            }
            if (waiters.isNotEmpty() && queue.isEmpty()) {
                val (maxBytes, resolver) = waiters.removeAt(0)
                if (maxBytes in 1 until chunk.length) {
                    deliveredWaiterChunk = chunk.subarray(0, maxBytes)
                    val remainder = chunk.subarray(maxBytes)
                    queue.addLast(remainder)
                    queuedBytes += remainder.length
                } else {
                    deliveredWaiterChunk = chunk
                }
                bytesReadCount += deliveredWaiterChunk!!.length.toLong()
                directWaiter = resolver
            } else if (!pausedFlag && flowingActivated && emitter.listenerCount("data") > 0 && queue.isEmpty()) {
                bytesReadCount += chunk.length.toLong()
                inFlightDataCount++
                emitFlowingChunk = chunk
            } else {
                queue.addLast(chunk)
                queuedBytes += chunk.length
            }
            pushedDuringRead = true
            true
        }
        if (!accepted) return false
        belowHwm = lock.withLock { queuedBytes < options.highWaterMark }

        if (directWaiter != null && deliveredWaiterChunk != null) {
            directWaiter!!.resolve(deliveredWaiterChunk)
            return belowHwm
        }
        if (emitFlowingChunk != null) {
            try {
                emitter.emit("data", emitFlowingChunk)
            } finally {
                completeInFlightDataDelivery()
            }
            return belowHwm
        }
        if (!lock.withLock { pausedFlag }) {
            drainToFlowing()
        } else {
            emitter.emit("readable")
        }
        return belowHwm
    }

    fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (maxBytes <= 0) return KNodePromise.resolve(KNodeBuffer.EMPTY)
        if (lock.withLock { queuedBytes < maxBytes && !eofPushed && !disposedFlag && errored == null }) {
            pumpDemandRead(maxBytes, loopFlowing = false)
        }
        var immediate: KNodeBuffer? = null
        var eof = false
        var err: Throwable? = null
        var resolver: com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>? = null

        lock.withLock {
            err = errored
            if (err != null) return@withLock
            if (queue.isNotEmpty()) {
                immediate = dequeueBytesLocked(maxBytes)
                if (queue.isEmpty() && eofPushed && !endEmitted) {
                    endEmitted = true
                    eof = true
                }
            } else if (eofPushed || disposedFlag) {
                eof = !endEmitted
                endEmitted = true
            } else {
                val res = KNodePromise.withResolvers<KNodeBuffer?>(KNodeEventLoop.current())
                waiters.add(maxBytes to res)
                resolver = res
            }
        }

        if (err != null) return KNodePromise.reject(err!!)
        if (immediate != null) {
            if (eof) emitter.emit("end")
            return KNodePromise.resolve(immediate)
        }
        if (resolver != null) return resolver!!.promise
        if (eof) emitter.emit("end")
        return KNodePromise.resolve(null)
    }

    fun readAll(readable: KNodeReadable): KNodePromise<KNodeBuffer> {
        val loop = KNodeEventLoop.current()
        val initialErr = lock.withLock { errored }
        if (initialErr != null) {
            return KNodePromise.reject(initialErr, loop)
        }
        val readLock = KNodePlatformLock()
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(loop)
        val chunks = mutableListOf<KNodeBuffer>()
        var settled = false
        var dataDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        var closeDisp: KNodeDisposable? = null
        fun cleanup() {
            dataDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
            closeDisp?.dispose()
        }
        endDisp = readable.onEnd {
            val result = readLock.withLock {
                if (settled) null else {
                    settled = true
                    if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks)
                }
            }
            if (result != null) {
                cleanup()
                resolvers.resolve(result)
            }
        }
        errDisp = readable.onError { err ->
            val shouldReject = readLock.withLock {
                if (settled) false else {
                    settled = true
                    true
                }
            }
            if (shouldReject) {
                cleanup()
                resolvers.reject(err)
            }
        }
        closeDisp = readable.onClose {
            val streamErr = lock.withLock { errored }
            val outcome = readLock.withLock {
                if (settled) null else {
                    settled = true
                    if (streamErr != null) {
                        streamErr to null
                    } else {
                        val buf = if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks)
                        null to buf
                    }
                }
            }
            if (outcome != null) {
                cleanup()
                val (err, buf) = outcome
                if (err != null) {
                    resolvers.reject(err)
                } else {
                    resolvers.resolve(buf!!)
                }
            }
        }
        dataDisp = readable.onData { buf ->
            readLock.withLock {
                if (!settled) chunks.add(buf)
            }
        }
        val lateErr = lock.withLock { errored }
        if (lateErr != null) {
            val shouldReject = readLock.withLock {
                if (settled) false else {
                    settled = true
                    true
                }
            }
            if (shouldReject) {
                cleanup()
                resolvers.reject(lateErr)
            }
            return resolvers.promise
        }
        if (readable.isEnded) {
            val result = readLock.withLock {
                if (settled) null else {
                    settled = true
                    if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks)
                }
            }
            if (result != null) {
                cleanup()
                resolvers.resolve(result)
            }
        } else if (!readLock.withLock { settled }) {
            readable.resume()
        }
        return resolvers.promise
    }

    fun pause() {
        val changed = lock.withLock {
            if (!pausedFlag) {
                pausedFlag = true
                true
            } else {
                false
            }
        }
        if (changed) emitter.emit("pause")
    }

    fun resume() {
        val wasPaused = lock.withLock {
            val prev = pausedFlag
            pausedFlag = false
            flowingActivated = true
            prev
        }
        pumpDemandRead(options.highWaterMark, loopFlowing = true)
        drainToFlowing()
        if (wasPaused) emitter.emit("resume")
    }

    fun unshift(buffer: KNodeBuffer) {
        if (buffer.length == 0) return
        lock.withLock {
            if (disposedFlag) throw KNodeException("Cannot unshift on destroyed stream", code = "ERR_STREAM_DESTROYED")
            queue.addFirst(buffer)
            queuedBytes += buffer.length
        }
    }

    fun pipe(readable: KNodeReadable, destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val loop = KNodeEventLoop.current()
        val initialErr = lock.withLock { errored }
        if (initialErr != null) {
            return KNodePromise.reject(initialErr, loop)
        }
        val pipeLock = KNodePlatformLock()
        val resolvers = KNodePromise.withResolvers<Long>(loop)
        var totalBytes = 0L
        var settled = false
        var dataDisp: KNodeDisposable? = null
        var drainDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        var closeDisp: KNodeDisposable? = null
        var dstErrDisp: KNodeDisposable? = null

        fun cleanup() {
            dataDisp?.dispose()
            drainDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
            closeDisp?.dispose()
            dstErrDisp?.dispose()
        }

        fun failPipe(err: Throwable) {
            val shouldReject = pipeLock.withLock {
                if (settled) false else {
                    settled = true
                    true
                }
            }
            if (shouldReject) {
                cleanup()
                resolvers.reject(err)
            }
        }

        fun finishPipe() {
            val finalBytes = pipeLock.withLock {
                if (settled) null else {
                    settled = true
                    totalBytes
                }
            } ?: return
            cleanup()
            if (endDestination) {
                destination.end().then {
                    resolvers.resolve(finalBytes)
                }.catchError { err ->
                    resolvers.reject(err)
                }
            } else {
                resolvers.resolve(finalBytes)
            }
        }

        drainDisp = destination.onDrain {
            if (!pipeLock.withLock { settled }) readable.resume()
        }
        endDisp = readable.onEnd {
            finishPipe()
        }
        errDisp = readable.onError { err ->
            failPipe(err)
        }
        closeDisp = readable.onClose {
            val streamErr = lock.withLock { errored }
            if (streamErr != null) {
                failPipe(streamErr)
            } else if (!readable.isEnded) {
                failPipe(KNodeException("Readable stream closed before end", code = "ERR_STREAM_PREMATURE_CLOSE"))
            } else {
                finishPipe()
            }
        }
        dstErrDisp = destination.onError { err ->
            failPipe(err)
        }
        dataDisp = readable.onData { chunk ->
            if (pipeLock.withLock { settled }) return@onData
            val canContinue = try {
                pipeLock.withLock { totalBytes += chunk.length.toLong() }
                destination.write(chunk)
            } catch (err: Throwable) {
                failPipe(err)
                return@onData
            }
            if (!canContinue) {
                readable.pause()
            }
        }
        val lateErr = lock.withLock { errored }
        if (lateErr != null) {
            failPipe(lateErr)
        } else if (readable.isEnded) {
            finishPipe()
        } else if (!pipeLock.withLock { settled }) {
            readable.resume()
        }
        return resolvers.promise
    }

    fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        val disp = StreamListenerHandle(emitter, "data", KNodeEventListener { args ->
            val buf = args.firstOrNull() as? KNodeBuffer ?: return@KNodeEventListener
            listener(buf)
        })
        lock.withLock {
            pausedFlag = false
            flowingActivated = true
        }
        pumpDemandRead(options.highWaterMark, loopFlowing = true)
        drainToFlowing()
        return disp
    }

    fun fail(error: Throwable, emitOnlyIfListened: Boolean = false) {
        var waitersCopy: List<com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>> = emptyList()
        val shouldEmit = lock.withLock {
            if (errored != null || disposedFlag) return@withLock false
            errored = error
            waitersCopy = waiters.map { it.second }
            waiters.clear()
            true
        }
        if (!shouldEmit) return
        for (w in waitersCopy) w.reject(error)
        if (!emitOnlyIfListened || emitter.listenerCount("error") > 0) {
            emitter.emit("error", error)
        }
    }

    fun markDisposed() {
        var waitersCopy: List<com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>> = emptyList()
        var emitEndNow = false
        val didDispose = lock.withLock {
            if (disposedFlag) return@withLock false
            disposedFlag = true
            queue.clear()
            queuedBytes = 0
            waitersCopy = waiters.map { it.second }
            waiters.clear()
            if (eofPushed && !endEmitted && inFlightDataCount == 0) {
                endEmitted = true
                emitEndNow = true
            }
            true
        }
        if (!didDispose) return
        for (w in waitersCopy) w.resolve(null)
        if (emitEndNow) emitter.emit("end")
    }

    private fun pumpDemandRead(size: Int, loopFlowing: Boolean) {
        val reader = onDemandRead ?: return
        while (true) {
            val shouldInvoke = lock.withLock {
                if (reading || disposedFlag || eofPushed || errored != null) {
                    false
                } else if (pausedFlag && queuedBytes >= options.highWaterMark) {
                    false
                } else {
                    reading = true
                    pushedDuringRead = false
                    true
                }
            }
            if (!shouldInvoke) return
            try {
                reader(size)
            } catch (t: Throwable) {
                lock.withLock {
                    reading = false
                    pushedDuringRead = false
                }
                throw t
            }
            val continueLoop = lock.withLock {
                reading = false
                val didPush = pushedDuringRead
                pushedDuringRead = false
                loopFlowing &&
                    didPush &&
                    !pausedFlag &&
                    flowingActivated &&
                    !eofPushed &&
                    !disposedFlag &&
                    errored == null &&
                    queuedBytes < options.highWaterMark &&
                    emitter.listenerCount("data") > 0
            }
            if (!continueLoop) return
        }
    }

    private fun completeInFlightDataDelivery() {
        var waitersToComplete: List<com.nexustools.knode.promise.KNodePromiseResolvers<KNodeBuffer?>> = emptyList()
        var emitEndNow = false
        lock.withLock {
            if (inFlightDataCount > 0) inFlightDataCount--
            if (inFlightDataCount == 0 && queue.isEmpty() && eofPushed && !endEmitted) {
                endEmitted = true
                emitEndNow = true
                waitersToComplete = waiters.map { it.second }
                waiters.clear()
            }
        }
        for (w in waitersToComplete) w.resolve(null)
        if (emitEndNow) {
            emitter.emit("end")
        }
    }

    private fun drainToFlowing() {
        while (true) {
            var nextChunk: KNodeBuffer? = null
            var shouldEmitEnd = false
            val canDrain = lock.withLock {
                if (disposedFlag || pausedFlag || !flowingActivated || emitter.listenerCount("data") == 0) {
                    return@withLock false
                }
                if (queue.isNotEmpty()) {
                    nextChunk = dequeueBytesLocked(Int.MAX_VALUE)
                    inFlightDataCount++
                }
                if (nextChunk == null && queue.isEmpty() && eofPushed && !endEmitted && inFlightDataCount == 0) {
                    endEmitted = true
                    shouldEmitEnd = true
                }
                true
            }
            if (!canDrain) return
            if (nextChunk != null) {
                try {
                    emitter.emit("data", nextChunk)
                } finally {
                    val emitDeferredEnd = lock.withLock {
                        if (inFlightDataCount > 0) inFlightDataCount--
                        if (inFlightDataCount == 0 && queue.isEmpty() && eofPushed && !endEmitted &&
                            (pausedFlag || !flowingActivated || emitter.listenerCount("data") == 0)
                        ) {
                            endEmitted = true
                            true
                        } else {
                            false
                        }
                    }
                    if (emitDeferredEnd) {
                        emitter.emit("end")
                    }
                }
            }
            if (shouldEmitEnd) {
                emitter.emit("end")
                return
            }
            if (nextChunk == null) return
        }
    }

    private fun dequeueBytesLocked(maxBytes: Int): KNodeBuffer {
        val parts = mutableListOf<KNodeBuffer>()
        var remaining = maxBytes
        while (remaining > 0 && queue.isNotEmpty()) {
            val head = queue.removeFirst()
            if (head.length <= remaining) {
                parts.add(head)
                queuedBytes -= head.length
                remaining -= head.length
            } else {
                val slice = head.subarray(0, remaining)
                val rest = head.subarray(remaining)
                parts.add(slice)
                queue.addFirst(rest)
                queuedBytes -= slice.length
                remaining = 0
            }
        }
        val combined = if (parts.size == 1) parts[0] else KNodeBuffer.concat(parts)
        bytesReadCount += combined.length.toLong()
        return combined
    }
}
