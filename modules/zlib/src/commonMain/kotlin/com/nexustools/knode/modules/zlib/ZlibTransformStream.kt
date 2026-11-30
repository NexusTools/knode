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
    private val asyncProcessor: (KNodeBuffer) -> KNodePromise<KNodeBuffer>,
    initialHighWaterMark: Int = 16384
) : KNodeEventEmitter(), KNodeTransform {
    private val lock = KNodePlatformLock()
    private val inputChunks = mutableListOf<ByteArray>()
    private val outputQueue = ArrayDeque<KNodeBuffer>()
    private var pausedFlag = false
    private var endedFlag = false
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
        lock.withLock {
            ensureNotDisposed()
            inputChunks.add(chunk.toByteArray())
            bufferedInputBytes += chunk.length
            bytesWrittenCount += chunk.length.toLong()
        }
        return KNodePromise.resolve(null)
    }

    override fun flushTransform(): KNodePromise<KNodeBuffer?> {
        val combined = lock.withLock {
            if (disposedFlag) throw KNodeException("Zlib transform stream is disposed", code = "ERR_STREAM_DESTROYED")
            bufferedInputBytes = 0
            if (inputChunks.isEmpty()) ByteArray(0) else mergeChunks(inputChunks).also { inputChunks.clear() }
        }
        return asyncProcessor(KNodeBuffer.from(combined)).then { result ->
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
            return asyncProcessor(KNodeBuffer.from(combined)).then { out ->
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
                lock.withLock {
                    failureError = err
                }
                emit("error", err)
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
            if (combined.isEmpty() && alreadyFlushed) {
                val shouldEmit = lock.withLock {
                    if (disposedFlag) {
                        false
                    } else {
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
            return asyncProcessor(KNodeBuffer.from(combined)).then { out ->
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
                lock.withLock {
                    failureError = err
                    endedFlag = true
                }
                emit("error", err)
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
        val (buffered, alreadyEnded, err) = lock.withLock {
            val all = outputQueue.toList()
            outputQueue.clear()
            Triple(all, endedFlag, failureError)
        }
        val loop = KNodeEventLoop.current()
        if (err != null) {
            return KNodePromise.reject(err, loop)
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
        fun cleanup() {
            dataDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
        }
        dataDisp = onData { chunk ->
            lock.withLock {
                if (!settled) {
                    collected.add(chunk)
                }
            }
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
        val (lateErr, lateResult) = lock.withLock {
            if (settled) {
                null to null
            } else if (failureError != null) {
                settled = true
                failureError to null
            } else if (endedFlag) {
                settled = true
                while (outputQueue.isNotEmpty()) {
                    collected.add(outputQueue.removeFirst())
                }
                val buf = if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
                null to buf
            } else {
                null to null
            }
        }
        if (lateErr != null) {
            cleanup()
            resolvers.reject(lateErr)
            return resolvers.promise
        }
        if (lateResult != null) {
            cleanup()
            resolvers.resolve(lateResult)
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
        val resolvers = KNodePromise.withResolvers<Long>(loop)
        var total = 0L
        var dataDisp: KNodeDisposable? = null
        var endDisp: KNodeDisposable? = null
        var errDisp: KNodeDisposable? = null
        fun cleanup() {
            dataDisp?.dispose()
            endDisp?.dispose()
            errDisp?.dispose()
        }
        dataDisp = onData { chunk ->
            total += chunk.length.toLong()
            destination.write(chunk)
        }
        endDisp = onEnd {
            cleanup()
            if (endDestination) {
                destination.end().then {
                    resolvers.resolve(total)
                }.catchError { err ->
                    resolvers.reject(err)
                }
            } else {
                resolvers.resolve(total)
            }
        }
        errDisp = onError { err ->
            cleanup()
            resolvers.reject(err)
        }
        resume()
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
