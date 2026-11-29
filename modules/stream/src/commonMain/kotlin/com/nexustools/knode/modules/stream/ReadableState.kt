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
                if (queue.isEmpty()) {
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
            emitter.emit("data", emitFlowingChunk)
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
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks))
            }
        }
        errDisp = readable.onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        closeDisp = readable.onClose {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks))
            }
        }
        dataDisp = readable.onData { buf ->
            if (!settled) chunks.add(buf)
        }
        if (!settled && readable.isEnded) {
            settled = true
            cleanup()
            resolvers.resolve(if (chunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(chunks))
        } else if (!settled) {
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
        val resolvers = KNodePromise.withResolvers<Long>(loop)
        var totalBytes = 0L
        var settled = false
        var dataDisp: KNodeDisposable? = null
        var drainDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        var dstErrDisp: KNodeDisposable? = null

        fun cleanup() {
            dataDisp?.dispose()
            drainDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
            dstErrDisp?.dispose()
        }

        fun finishPipe() {
            if (settled) return
            settled = true
            cleanup()
            if (endDestination) {
                destination.end().then {
                    resolvers.resolve(totalBytes)
                }.catchError { err ->
                    resolvers.reject(err)
                }
            } else {
                resolvers.resolve(totalBytes)
            }
        }

        drainDisp = destination.onDrain {
            if (!settled) readable.resume()
        }
        endDisp = readable.onEnd {
            finishPipe()
        }
        errDisp = readable.onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        dstErrDisp = destination.onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        dataDisp = readable.onData { chunk ->
            totalBytes += chunk.length.toLong()
            val canContinue = destination.write(chunk)
            if (!canContinue) {
                readable.pause()
            }
        }
        if (!settled && readable.isEnded) {
            finishPipe()
        } else {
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

    fun fail(error: Throwable) {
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
        emitter.emit("error", error)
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
            if (eofPushed && !endEmitted) {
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
                }
                if (queue.isEmpty() && eofPushed && !endEmitted) {
                    endEmitted = true
                    shouldEmitEnd = true
                }
                true
            }
            if (!canDrain) return
            if (nextChunk != null) {
                emitter.emit("data", nextChunk)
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
