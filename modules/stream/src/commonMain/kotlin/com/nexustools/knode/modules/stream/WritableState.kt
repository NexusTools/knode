package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Shared writable stream state machine backing [Writable], [Duplex], [Transform], and [PassThrough].
 */
internal class WritableState(
    private val emitter: KNodeEventEmitter,
    private val options: KNodeStreamOptions,
    private val chunkCommitter: (KNodeBuffer) -> KNodePromise<Unit>,
    private val finalizer: (() -> KNodePromise<Unit>)? = null
) {
    private val lock = KNodePlatformLock()
    private val pendingChunks = ArrayDeque<KNodeBuffer>()
    private var bufferedBytes = 0
    private var bytesWrittenCount = 0L
    private var needDrain = false
    private var writing = false
    private var endingRequested = false
    private var finishedFlag = false
    private var disposedFlag = false
    private var errored: Throwable? = null
    private val flushWaiters = mutableListOf<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>>()
    private val endWaiters = mutableListOf<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>>()

    var highWaterMark: Int = options.highWaterMark
    var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    val isWritable: Boolean
        get() = lock.withLock { !disposedFlag && !endingRequested && !finishedFlag && errored == null }

    val isFinished: Boolean
        get() = lock.withLock { finishedFlag }

    val bytesWritten: Long
        get() = lock.withLock { bytesWrittenCount }

    val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    fun write(buffer: KNodeBuffer): Boolean {
        val errToThrow = lock.withLock {
            when {
                disposedFlag -> KNodeException("Cannot write after stream destroyed", code = "ERR_STREAM_DESTROYED")
                endingRequested || finishedFlag -> KNodeException("Cannot write after stream end", code = "ERR_STREAM_WRITE_AFTER_END")
                errored != null -> errored
                else -> null
            }
        }
        if (errToThrow != null) throw errToThrow

        val (ok, shouldPump) = lock.withLock {
            if (buffer.length > 0) {
                pendingChunks.addLast(buffer)
                bufferedBytes += buffer.length
                bytesWrittenCount += buffer.length.toLong()
            }
            val withinHwm = bufferedBytes < highWaterMark
            if (!withinHwm) needDrain = true
            val startPump = !writing && pendingChunks.isNotEmpty()
            if (startPump) writing = true
            withinHwm to startPump
        }
        if (shouldPump) {
            pumpNext()
        }
        return ok
    }

    fun flush(): KNodePromise<Unit> {
        var immediateErr: Throwable? = null
        var alreadyDrained = false
        var resolver: com.nexustools.knode.promise.KNodePromiseResolvers<Unit>? = null
        lock.withLock {
            immediateErr = errored
            if (immediateErr != null) return@withLock
            if (!writing && pendingChunks.isEmpty()) {
                alreadyDrained = true
            } else {
                val res = KNodePromise.withResolvers<Unit>(KNodeEventLoop.current())
                flushWaiters.add(res)
                resolver = res
            }
        }
        if (immediateErr != null) return KNodePromise.reject(immediateErr!!)
        if (alreadyDrained) return KNodePromise.resolve(Unit)
        return resolver!!.promise
    }

    fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        val immediateErr = lock.withLock {
            when {
                errored != null -> errored
                disposedFlag && !finishedFlag -> KNodeException("Stream destroyed before finish", code = "ERR_STREAM_DESTROYED")
                else -> null
            }
        }
        if (immediateErr != null) return KNodePromise.reject(immediateErr)

        var shouldFinishNow = false
        var shouldPump = false
        val resolver = KNodePromise.withResolvers<Unit>(KNodeEventLoop.current())
        val alreadyDone = lock.withLock {
            if (finishedFlag) {
                true
            } else {
                if (finalBuffer != null && finalBuffer.length > 0 && !endingRequested) {
                    pendingChunks.addLast(finalBuffer)
                    bufferedBytes += finalBuffer.length
                    bytesWrittenCount += finalBuffer.length.toLong()
                }
                endingRequested = true
                endWaiters.add(resolver)
                if (!writing && pendingChunks.isEmpty()) {
                    shouldFinishNow = true
                } else if (!writing) {
                    writing = true
                    shouldPump = true
                }
                false
            }
        }
        if (alreadyDone) {
            resolver.resolve(Unit)
            return resolver.promise
        }
        if (shouldFinishNow) {
            runFinalizer()
        } else if (shouldPump) {
            pumpNext()
        }
        return resolver.promise
    }

    fun fail(error: Throwable) {
        var flushes: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
        var ends: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
        val didFail = lock.withLock {
            if (errored != null || disposedFlag) return@withLock false
            errored = error
            writing = false
            pendingChunks.clear()
            bufferedBytes = 0
            flushes = flushWaiters.toList()
            flushWaiters.clear()
            ends = endWaiters.toList()
            endWaiters.clear()
            true
        }
        if (!didFail) return
        for (w in flushes) w.reject(error)
        for (w in ends) w.reject(error)
        emitter.emit("error", error)
    }

    fun markDisposed() {
        var flushes: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
        var ends: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
        val didDispose = lock.withLock {
            if (disposedFlag) return@withLock false
            disposedFlag = true
            pendingChunks.clear()
            bufferedBytes = 0
            flushes = flushWaiters.toList()
            flushWaiters.clear()
            ends = endWaiters.toList()
            endWaiters.clear()
            true
        }
        if (!didDispose) return
        val err = KNodeException("Stream destroyed", code = "ERR_STREAM_DESTROYED")
        for (w in flushes) w.resolve(Unit)
        for (w in ends) {
            if (lock.withLock { finishedFlag }) w.resolve(Unit) else w.reject(err)
        }
    }

    private fun pumpNext() {
        val next = lock.withLock {
            if (disposedFlag || errored != null || pendingChunks.isEmpty()) {
                writing = false
                null
            } else {
                pendingChunks.removeFirst()
            }
        }
        if (next == null) {
            checkDrainedAndEnd()
            return
        }
        val commitPromise = try {
            chunkCommitter(next)
        } catch (err: Throwable) {
            fail(err)
            return
        }
        commitPromise.then {
            var emitDrain = false
            var hasMore = false
            var flushes: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
            lock.withLock {
                bufferedBytes = (bufferedBytes - next.length).coerceAtLeast(0)
                if (pendingChunks.isNotEmpty() && !disposedFlag && errored == null) {
                    hasMore = true
                } else {
                    writing = false
                    if (needDrain && bufferedBytes < highWaterMark) {
                        needDrain = false
                        emitDrain = true
                    }
                    flushes = flushWaiters.toList()
                    flushWaiters.clear()
                }
            }
            if (hasMore) {
                pumpNext()
            } else {
                for (w in flushes) w.resolve(Unit)
                if (emitDrain) emitter.emit("drain")
                checkDrainedAndEnd()
            }
        }.catchError { err ->
            fail(err)
        }
    }

    private fun checkDrainedAndEnd() {
        val shouldFinalize = lock.withLock {
            endingRequested && !finishedFlag && !writing && pendingChunks.isEmpty() && !disposedFlag && errored == null
        }
        if (shouldFinalize) {
            runFinalizer()
        }
    }

    private fun runFinalizer() {
        val promise = try {
            finalizer?.invoke() ?: KNodePromise.resolve(Unit)
        } catch (err: Throwable) {
            fail(err)
            return
        }
        promise.then {
            var ends: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
            var flushes: List<com.nexustools.knode.promise.KNodePromiseResolvers<Unit>> = emptyList()
            val emitFinishNow = lock.withLock {
                val shouldEmit = !finishedFlag
                finishedFlag = true
                ends = endWaiters.toList()
                endWaiters.clear()
                flushes = flushWaiters.toList()
                flushWaiters.clear()
                shouldEmit
            }
            for (w in flushes) w.resolve(Unit)
            for (w in ends) w.resolve(Unit)
            if (emitFinishNow) emitter.emit("finish")
        }.catchError { err ->
            fail(err)
        }
    }
}
