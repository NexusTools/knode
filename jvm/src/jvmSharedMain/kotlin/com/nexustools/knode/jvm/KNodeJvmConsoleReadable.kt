package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.IOException
import java.io.InputStream

/**
 * Headless JVM/Android [KNodeReadable] adapter over an [InputStream] such as [System.in].
 */
class KNodeJvmConsoleReadable(
    private val inputStream: InputStream,
    private val ioDispatcher: KNodeIoDispatcher = KNodeIoDispatcher.shared
) : KNodeReadable {
    private val lock = KNodePlatformLock()
    private val pushback = ArrayDeque<KNodeBuffer>()
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    private var pausedFlag: Boolean = false
    private var endedFlag: Boolean = false
    private var disposedFlag: Boolean = false
    private var totalBytesRead: Long = 0L

    override val isReadable: Boolean
        get() = lock.withLock { !disposedFlag && !endedFlag }

    override val isPaused: Boolean
        get() = lock.withLock { pausedFlag }

    override val isEnded: Boolean
        get() = lock.withLock { endedFlag }

    override val bytesRead: Long
        get() = lock.withLock { totalBytesRead }

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (maxBytes <= 0 || isDisposed || isEnded) {
            return KNodePromise.resolve(null)
        }
        val queued = lock.withLock {
            if (pushback.isEmpty()) null else pushback.removeFirst()
        }
        if (queued != null) {
            return KNodePromise.resolve(queued)
        }
        val loop = KNodeEventLoop.current()
        return ioDispatcher.submit(loop) {
            val buf = ByteArray(maxBytes.coerceIn(1, 256 * 1024))
            val readLen = try {
                inputStream.read(buf)
            } catch (err: IOException) {
                throw KNodeSystemException("EIO", -5, "read", message = err.message ?: "stdin read failed", cause = err)
            }
            if (readLen < 0) {
                lock.withLock { endedFlag = true }
                notifyEnd()
                null
            } else {
                val out = KNodeBuffer.wrap(if (readLen == buf.size) buf else buf.copyOf(readLen))
                lock.withLock { totalBytesRead += readLen }
                notifyData(out)
                out
            }
        }
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        val loop = KNodeEventLoop.current()
        return ioDispatcher.submit(loop) {
            val chunks = ArrayList<KNodeBuffer>()
            lock.withLock {
                while (pushback.isNotEmpty()) {
                    chunks.add(pushback.removeFirst())
                }
            }
            val buf = ByteArray(16384)
            while (!isDisposed && !isEnded) {
                val n = try {
                    inputStream.read(buf)
                } catch (err: IOException) {
                    throw KNodeSystemException("EIO", -5, "read", message = err.message ?: "stdin readAll failed", cause = err)
                }
                if (n < 0) {
                    lock.withLock { endedFlag = true }
                    notifyEnd()
                    break
                }
                if (n > 0) {
                    val piece = KNodeBuffer.wrap(buf.copyOf(n))
                    lock.withLock { totalBytesRead += n }
                    chunks.add(piece)
                    notifyData(piece)
                }
            }
            KNodeBuffer.concat(chunks)
        }
    }

    override fun pause(): KNodeReadable {
        lock.withLock { pausedFlag = true }
        return this
    }

    override fun resume(): KNodeReadable {
        lock.withLock { pausedFlag = false }
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length == 0) return
        lock.withLock {
            pushback.addFirst(buffer)
        }
    }

    override fun pipe(destination: com.nexustools.knode.io.KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        return readAll().thenCompose(
            onFulfilled = { buf ->
                if (buf.length > 0) {
                    destination.write(buf)
                }
                val total = buf.length.toLong()
                if (endDestination) {
                    destination.end(null).then(onFulfilled = { total })
                } else {
                    destination.flush().then(onFulfilled = { total })
                }
            }
        )
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable =
        registerListener(dataListeners, listener)

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        registerListener(endListeners, listener)

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        registerListener(errorListeners, listener)

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        registerListener(closeListeners, listener)

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        val shouldNotify = lock.withLock {
            if (disposedFlag) false
            else {
                disposedFlag = true
                endedFlag = true
                true
            }
        }
        if (shouldNotify) {
            val listeners = lock.withLock { closeListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
    }

    private fun notifyData(chunk: KNodeBuffer) {
        val listeners = lock.withLock { dataListeners.toList() }
        for (listener in listeners) {
            listener(chunk)
        }
    }

    private fun notifyEnd() {
        val listeners = lock.withLock { endListeners.toList() }
        for (listener in listeners) {
            listener()
        }
    }

    private fun <T> registerListener(list: MutableList<T>, listener: T): KNodeDisposable = lock.withLock {
        list.add(listener)
        object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        list.remove(listener)
                    }
                }
            }
        }
    }
}
