package com.nexustools.knode.modules.zlib

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Streaming [KNodeTransform] implementation backing `zlib.createGzip`, `createGunzip`,
 * `createDeflate`, `createInflate`, `createDeflateRaw`, `createInflateRaw`,
 * `createBrotliCompress`, and `createBrotliDecompress`.
 */
internal class ZlibTransformStream(
    private val chunkProcessor: (ByteArray, Boolean) -> KNodePromise<KNodeBuffer>,
    private val onDispose: () -> Unit = {},
    initialHighWaterMark: Int = 16384,
    private val stateful: Boolean = true
) : KNodeEventEmitter(), KNodeTransform {
    constructor(
        asyncProcessor: (KNodeBuffer) -> KNodePromise<KNodeBuffer>,
        initialHighWaterMark: Int = 16384
    ) : this(
        chunkProcessor = { bytes, _ -> asyncProcessor(KNodeBuffer.wrap(bytes)) },
        onDispose = {},
        initialHighWaterMark = initialHighWaterMark,
        stateful = false
    )
    private val lock = KNodePlatformLock()
    private val inputChunks = mutableListOf<ByteArray>()
    private val outputQueue = ArrayDeque<KNodeBuffer>()
    private var pausedFlag = false
    private var endedFlag = false
    private var completedCleanly = false
    private var finishedFlag = false
    private var disposedFlag = false
    private var drainScheduled = false
    private var flushedInput = false
    private var pendingFlush: KNodePromise<Unit>? = null
    private var failureError: Throwable? = null
    private var bufferedInputBytes = 0
    private var bytesReadCount = 0L
    private var bytesWrittenCount = 0L

    override var highWaterMark: Int = initialHighWaterMark
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isReadable: Boolean
        get() = lock.withLock { !disposedFlag && (!endedFlag || outputQueue.isNotEmpty()) }

    override val isPaused: Boolean
        get() = lock.withLock { pausedFlag }

    override val isEnded: Boolean
        get() = lock.withLock { endedFlag }

    override val bytesRead: Long
        get() = lock.withLock { bytesReadCount }

    override val isWritable: Boolean
        get() = lock.withLock { !disposedFlag && !finishedFlag }

    override val isFinished: Boolean
        get() = lock.withLock { finishedFlag }

    override val bytesWritten: Long
        get() = lock.withLock { bytesWrittenCount }

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> {
        if (chunk.length == 0) {
            return KNodePromise.resolve(null)
        }
        val raw = chunk.toByteArray()
        lock.withLock {
            ensureNotDisposed()
            bytesWrittenCount += chunk.length.toLong()
            if (!stateful) {
                inputChunks.add(raw)
                bufferedInputBytes += chunk.length
                return KNodePromise.resolve(null)
            }
        }
        return chunkProcessor(raw, false).then { result ->
            if (result.length > 0) {
                lock.withLock {
                    bytesReadCount += result.length.toLong()
                }
                result
            } else {
                null
            }
        }
    }

    override fun flushTransform(): KNodePromise<KNodeBuffer?> {
        val combined = lock.withLock {
            if (disposedFlag) throw KNodeException("Zlib transform stream is disposed", code = "ERR_STREAM_DESTROYED")
            bufferedInputBytes = 0
            if (inputChunks.isEmpty()) ByteArray(0) else mergeChunks(inputChunks).also { inputChunks.clear() }
        }
        return chunkProcessor(combined, true).then { result ->
            if (result.length > 0) {
                lock.withLock {
                    bytesReadCount += result.length.toLong()
                }
                result
            } else {
                null
            }
        }
    }

    override fun write(buffer: KNodeBuffer): Boolean {
        val bufferedBytes = lock.withLock {
            if (disposedFlag || finishedFlag) {
                throw KNodeException("Cannot write after stream end", code = "ERR_STREAM_WRITE_AFTER_END")
            }
            if (buffer.length > 0) {
                inputChunks.add(buffer.toByteArray())
                bufferedInputBytes += buffer.length
                bytesWrittenCount += buffer.length.toLong()
            }
            bufferedInputBytes
        }
        if (bufferedBytes >= highWaterMark) {
            val shouldScheduleDrain = lock.withLock {
                if (!disposedFlag && !finishedFlag && !drainScheduled) {
                    drainScheduled = true
                    true
                } else {
                    false
                }
            }
            if (shouldScheduleDrain) {
                KNodeEventLoop.current().nextTick {
                    val canEmit = lock.withLock {
                        drainScheduled = false
                        !disposedFlag && !finishedFlag
                    }
                    if (canEmit) emit("drain")
                }
            }
            return false
        }
        return true
    }

    override fun write(text: String, encoding: KNodeBufferEncoding): Boolean =
        write(KNodeBuffer.from(text, encoding))

    override fun flush(): KNodePromise<Unit> {
        var destroyed = false
        var empty = false
        var combined = ByteArray(0)
        var hadDrain = false
        var priorFlush: KNodePromise<Unit>? = null
        lock.withLock {
            if (disposedFlag || finishedFlag) {
                destroyed = true
            } else if (inputChunks.isEmpty()) {
                empty = true
                priorFlush = pendingFlush
            } else {
                combined = mergeChunks(inputChunks)
                inputChunks.clear()
                bufferedInputBytes = 0
                flushedInput = true
                hadDrain = drainScheduled
                drainScheduled = false
                priorFlush = pendingFlush
            }
        }
        if (destroyed) {
            return KNodePromise.reject(
                KNodeException("Zlib transform stream is destroyed", code = "ERR_STREAM_DESTROYED")
            )
        }
        if (empty) {
            return priorFlush ?: KNodePromise.resolve(Unit)
        }

        fun runFlush(): KNodePromise<Unit> {
            return chunkProcessor(combined, false).then { out ->
                val emitChunk = if (out.length > 0) out else null
                val (directEmit, emitDrain) = lock.withLock {
                    if (disposedFlag) {
                        false to false
                    } else {
                        if (emitChunk != null) {
                            bytesReadCount += emitChunk.length.toLong()
                        }
                        val direct = emitChunk != null && listenerCount("data") > 0 && !pausedFlag
                        if (emitChunk != null && !direct) {
                            outputQueue.addLast(emitChunk)
                        }
                        direct to (hadDrain && !finishedFlag)
                    }
                }
                if (directEmit && emitChunk != null) {
                    emit("data", emitChunk)
                }
                if (emitDrain) {
                    emit("drain")
                }
                Unit
            }.catchError { err ->
                val emitErr = lock.withLock {
                    if (disposedFlag && failureError != null) {
                        false
                    } else {
                        failureError = err
                        listenerCount("error") > 0
                    }
                }
                if (emitErr) {
                    emit("error", err)
                }
                throw err
            }
        }

        val currentFlush = priorFlush?.thenCompose(
            onFulfilled = { runFlush() },
            onRejected = { runFlush() }
        ) ?: runFlush()
        lock.withLock {
            pendingFlush = currentFlush
        }
        currentFlush.then(
            onFulfilled = {
                lock.withLock {
                    if (pendingFlush === currentFlush) {
                        pendingFlush = null
                    }
                }
            },
            onRejected = {
                lock.withLock {
                    if (pendingFlush === currentFlush) {
                        pendingFlush = null
                    }
                }
            }
        )
        return currentFlush
    }

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        val (combined, alreadyFlushed, priorFlush) = lock.withLock {
            if (disposedFlag) throw KNodeException("Stream is disposed", code = "ERR_STREAM_DESTROYED")
            if (finalBuffer != null && finalBuffer.length > 0) {
                inputChunks.add(finalBuffer.toByteArray())
                bytesWrittenCount += finalBuffer.length.toLong()
            }
            val merged = mergeChunks(inputChunks)
            inputChunks.clear()
            bufferedInputBytes = 0
            finishedFlag = true
            Triple(merged, flushedInput, pendingFlush)
        }

        fun processEnd(): KNodePromise<Unit> {
            if (!stateful && combined.isEmpty() && alreadyFlushed) {
                val shouldEmit = lock.withLock {
                    if (disposedFlag) {
                        false
                    } else {
                        completedCleanly = true
                        endedFlag = true
                        true
                    }
                }
                if (shouldEmit) {
                    emit("finish")
                    emit("end")
                }
                return KNodePromise.resolve(Unit)
            }
            return chunkProcessor(combined, true).then { out ->
                val emitChunk = if (out.length > 0) out else null
                val (directEmit, emitLifecycle) = lock.withLock {
                    if (disposedFlag) {
                        false to false
                    } else {
                        if (emitChunk != null) {
                            bytesReadCount += emitChunk.length.toLong()
                        }
                        val direct = emitChunk != null && listenerCount("data") > 0 && !pausedFlag
                        if (emitChunk != null && !direct) {
                            outputQueue.addLast(emitChunk)
                        }
                        completedCleanly = true
                        endedFlag = true
                        direct to true
                    }
                }
                if (directEmit && emitChunk != null) {
                    emit("data", emitChunk)
                }
                if (emitLifecycle) {
                    emit("finish")
                    emit("end")
                }
                Unit
            }.catchError { err ->
                val emitErr = lock.withLock {
                    if (disposedFlag && failureError != null) {
                        false
                    } else {
                        failureError = err
                        endedFlag = true
                        listenerCount("error") > 0
                    }
                }
                if (emitErr) {
                    emit("error", err)
                }
                throw err
            }
        }

        return if (priorFlush != null) {
            priorFlush.thenCompose(
                onFulfilled = { processEnd() },
                onRejected = { err -> KNodePromise.reject(err) }
            )
        } else {
            processEnd()
        }
    }

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        val chunk = lock.withLock {
            if (outputQueue.isEmpty()) null else outputQueue.removeFirst()
        }
        return KNodePromise.resolve(chunk)
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        val snapshot = lock.withLock {
            val all = outputQueue.toList()
            outputQueue.clear()
            listOf(all, endedFlag, failureError, disposedFlag, completedCleanly)
        }
        @Suppress("UNCHECKED_CAST")
        val buffered = snapshot[0] as List<KNodeBuffer>
        val alreadyEnded = snapshot[1] as Boolean
        val err = snapshot[2] as Throwable?
        val alreadyDisposed = snapshot[3] as Boolean
        val wasClean = snapshot[4] as Boolean

        val loop = KNodeEventLoop.current()
        if (err != null) {
            return KNodePromise.reject(err, loop)
        }
        if (alreadyDisposed && !wasClean) {
            return KNodePromise.reject(
                KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE"),
                loop
            )
        }
        if (alreadyEnded) {
            return KNodePromise.resolve(
                if (buffered.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(buffered),
                loop
            )
        }
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(loop)
        val collected = buffered.toMutableList()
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
        endDisp = onEnd {
            val result = lock.withLock {
                if (settled) null else {
                    settled = true
                    while (outputQueue.isNotEmpty()) {
                        collected.add(outputQueue.removeFirst())
                    }
                    if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
                }
            }
            if (result != null) {
                cleanup()
                resolvers.resolve(result)
            }
        }
        errDisp = onError { asyncErr ->
            val shouldReject = lock.withLock {
                if (settled) false else {
                    settled = true
                    true
                }
            }
            if (shouldReject) {
                cleanup()
                resolvers.reject(asyncErr)
            }
        }
        closeDisp = onClose {
            val outcome = lock.withLock {
                if (settled) null else {
                    settled = true
                    val closedErr = failureError ?: if (disposedFlag && !completedCleanly) {
                        KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE")
                    } else {
                        null
                    }
                    if (closedErr != null) {
                        closedErr to null
                    } else {
                        while (outputQueue.isNotEmpty()) {
                            collected.add(outputQueue.removeFirst())
                        }
                        val buf = if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
                        null to buf
                    }
                }
            }
            if (outcome != null) {
                cleanup()
                val (closeErr, closeBuf) = outcome
                if (closeErr != null) {
                    resolvers.reject(closeErr)
                } else {
                    resolvers.resolve(closeBuf!!)
                }
            }
        }
        dataDisp = onData { chunk ->
            lock.withLock {
                if (!settled) {
                    collected.add(chunk)
                }
            }
        }
        val lateOutcome = lock.withLock {
            if (settled) {
                null
            } else if (failureError != null) {
                settled = true
                failureError to null
            } else if (disposedFlag && !completedCleanly) {
                settled = true
                KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE") to null
            } else if (endedFlag) {
                settled = true
                while (outputQueue.isNotEmpty()) {
                    collected.add(outputQueue.removeFirst())
                }
                val buf = if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
                null to buf
            } else {
                null
            }
        }
        if (lateOutcome != null) {
            cleanup()
            val (lateErr, lateResult) = lateOutcome
            if (lateErr != null) {
                resolvers.reject(lateErr)
            } else {
                resolvers.resolve(lateResult!!)
            }
            return resolvers.promise
        }
        resume()
        return resolvers.promise
    }

    override fun pause(): ZlibTransformStream {
        lock.withLock { pausedFlag = true }
        emit("pause")
        return this
    }

    override fun resume(): ZlibTransformStream {
        val queued = lock.withLock {
            pausedFlag = false
            val items = outputQueue.toList()
            outputQueue.clear()
            items
        }
        for (item in queued) {
            emit("data", item)
        }
        emit("resume")
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length == 0) return
        lock.withLock { outputQueue.addFirst(buffer) }
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val loop = KNodeEventLoop.current()
        val initialErr = lock.withLock {
            failureError ?: if (disposedFlag && !completedCleanly) {
                KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE")
            } else {
                null
            }
        }
        if (initialErr != null) {
            return KNodePromise.reject(initialErr, loop)
        }
        val resolvers = KNodePromise.withResolvers<Long>(loop)
        var settled = false
        var total = 0L
        var dataDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        var closeDisp: KNodeDisposable? = null
        var dstErrDisp: KNodeDisposable? = null
        fun cleanup() {
            dataDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
            closeDisp?.dispose()
            dstErrDisp?.dispose()
        }
        fun failPipe(err: Throwable) {
            val shouldReject = lock.withLock {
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
            val pendingOut = lock.withLock {
                if (settled) null else {
                    settled = true
                    val queued = outputQueue.toList()
                    outputQueue.clear()
                    queued
                }
            } ?: return
            cleanup()
            for (chunk in pendingOut) {
                total += chunk.length.toLong()
                destination.write(chunk)
            }
            val finalTotal = total
            if (endDestination) {
                destination.end().then {
                    resolvers.resolve(finalTotal)
                }.catchError { err ->
                    resolvers.reject(err)
                }
            } else {
                resolvers.resolve(finalTotal)
            }
        }
        endDisp = onEnd {
            finishPipe()
        }
        errDisp = onError { err ->
            failPipe(err)
        }
        closeDisp = onClose {
            val closeOutcome = lock.withLock {
                if (settled) null else {
                    failureError ?: if (disposedFlag && !completedCleanly) {
                        KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE")
                    } else {
                        null
                    }
                }
            }
            if (closeOutcome != null) {
                failPipe(closeOutcome)
            } else if (!lock.withLock { settled }) {
                finishPipe()
            }
        }
        dstErrDisp = destination.onError { err ->
            failPipe(err)
        }
        dataDisp = onData { chunk ->
            if (lock.withLock { settled }) return@onData
            try {
                total += chunk.length.toLong()
                destination.write(chunk)
            } catch (err: Throwable) {
                failPipe(err)
            }
        }
        val lateCheck = lock.withLock {
            if (settled) {
                null
            } else if (failureError != null) {
                failureError to false
            } else if (disposedFlag && !completedCleanly) {
                KNodeException("Zlib transform stream closed before completion", code = "ERR_STREAM_PREMATURE_CLOSE") to false
            } else if (endedFlag) {
                null to true
            } else {
                null
            }
        }
        if (lateCheck != null) {
            val (lateErr, shouldFinish) = lateCheck
            if (lateErr != null) {
                failPipe(lateErr)
            } else if (shouldFinish) {
                finishPipe()
            }
        } else {
            resume()
        }
        return resolvers.promise
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        val disp = subscribe("data", KNodeEventListener { args ->
            val buf = args.firstOrNull() as? KNodeBuffer ?: return@KNodeEventListener
            listener(buf)
        })
        if (!isPaused) {
            val pending = lock.withLock {
                val items = outputQueue.toList()
                outputQueue.clear()
                items
            }
            for (item in pending) {
                listener(item)
            }
        }
        return disp
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        subscribe("drain", KNodeEventListener { listener() })

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        subscribe("finish", KNodeEventListener { listener() })

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        subscribe("end", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun fail(error: Throwable): KNodeTransform {
        var shouldEmitError = false
        val shouldClose = lock.withLock {
            if (disposedFlag && failureError != null) {
                false
            } else {
                failureError = error
                completedCleanly = false
                finishedFlag = true
                endedFlag = true
                drainScheduled = false
                bufferedInputBytes = 0
                inputChunks.clear()
                outputQueue.clear()
                shouldEmitError = listenerCount("error") > 0
                val wasDisposed = disposedFlag
                disposedFlag = true
                !wasDisposed
            }
        }
        if (shouldEmitError) {
            emit("error", error)
        }
        if (shouldClose) {
            onDispose()
            emit("close")
        }
        return this
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        val shouldEmit = lock.withLock {
            if (disposedFlag) return@withLock false
            disposedFlag = true
            finishedFlag = true
            endedFlag = true
            drainScheduled = false
            bufferedInputBytes = 0
            inputChunks.clear()
            outputQueue.clear()
            true
        }
        if (shouldEmit) {
            onDispose()
            emit("close")
        }
    }

    private fun ensureNotDisposed() {
        if (disposedFlag) {
            throw KNodeException("Zlib transform stream is disposed", code = "ERR_STREAM_DESTROYED")
        }
    }

    private fun mergeChunks(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    }
}
