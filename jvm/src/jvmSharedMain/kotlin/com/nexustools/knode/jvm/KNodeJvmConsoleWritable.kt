package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import java.io.IOException
import java.io.OutputStream

/**
 * Headless JVM/Android [KNodeWritable] adapter over an [OutputStream] such as [System.out] or [System.err].
 */
class KNodeJvmConsoleWritable(
    private val outputStream: OutputStream,
    private val closeUnderlyingOnDispose: Boolean = false
) : KNodeWritable {
    private val lock = KNodePlatformLock()
    private val drainListeners = mutableListOf<() -> Unit>()
    private val finishListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    private var finishedFlag: Boolean = false
    private var disposedFlag: Boolean = false
    private var totalBytesWritten: Long = 0L

    override val isWritable: Boolean
        get() = lock.withLock { !disposedFlag && !finishedFlag }

    override val isFinished: Boolean
        get() = lock.withLock { finishedFlag }

    override val bytesWritten: Long
        get() = lock.withLock { totalBytesWritten }

    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    override fun write(buffer: KNodeBuffer): Boolean {
        if (!isWritable) {
            throw KNodeSystemException("EPIPE", -32, "write", message = "Stream is not writable")
        }
        val len = buffer.length
        if (len == 0) return true
        try {
            outputStream.write(buffer.backing, buffer.byteOffset, len)
            outputStream.flush()
        } catch (err: IOException) {
            val sysErr = KNodeSystemException("EIO", -5, "write", message = err.message ?: "stdio write failed", cause = err)
            notifyError(sysErr)
            throw sysErr
        }
        lock.withLock {
            totalBytesWritten += len
        }
        return true
    }

    override fun flush(): KNodePromise<Unit> {
        try {
            outputStream.flush()
        } catch (err: IOException) {
            val sysErr = KNodeSystemException("EIO", -5, "flush", message = err.message ?: "stdio flush failed", cause = err)
            notifyError(sysErr)
            return KNodePromise.reject(sysErr)
        }
        val listeners = lock.withLock { drainListeners.toList() }
        for (listener in listeners) {
            listener()
        }
        return KNodePromise.resolve(Unit)
    }

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finalBuffer != null && finalBuffer.length > 0) {
            write(finalBuffer)
        }
        try {
            outputStream.flush()
        } catch (err: IOException) {
            val sysErr = KNodeSystemException("EIO", -5, "end", message = err.message ?: "stdio end flush failed", cause = err)
            notifyError(sysErr)
            return KNodePromise.reject(sysErr)
        }
        val shouldNotify = lock.withLock {
            if (finishedFlag) false
            else {
                finishedFlag = true
                true
            }
        }
        if (shouldNotify) {
            val listeners = lock.withLock { finishListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
        return KNodePromise.resolve(Unit)
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        registerListener(drainListeners, listener)

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        registerListener(finishListeners, listener)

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
                finishedFlag = true
                true
            }
        }
        if (shouldNotify) {
            if (closeUnderlyingOnDispose) {
                try {
                    outputStream.close()
                } catch (err: IOException) {
                    val sysErr = KNodeSystemException("EIO", -5, "close", message = err.message ?: "stdio close failed", cause = err)
                    notifyError(sysErr)
                    throw sysErr
                }
            }
            val listeners = lock.withLock { closeListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
    }

    private fun notifyError(error: Throwable) {
        val listeners = lock.withLock { errorListeners.toList() }
        for (listener in listeners) {
            listener(error)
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
