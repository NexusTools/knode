@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.EINTR
import platform.posix.close as posixClose
import platform.posix.posix_errno
import platform.posix.strerror
import platform.posix.write as posixWrite

/**
 * Darwin POSIX file-descriptor [KNodeWritable] implementation (e.g. `stdout` fd 1 and `stderr` fd 2).
 */
class AppleFdWritable(
    private val fd: Int,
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
            val err = KNodeSystemException("EPIPE", -32, "write", message = "Stream is not writable")
            notifyError(err)
            throw err
        }
        val len = buffer.length
        if (len == 0) return true
        val bytes = buffer.toByteArray()
        bytes.usePinned { pinned ->
            var offset = 0
            while (offset < bytes.size) {
                val written = posixWrite(fd, pinned.addressOf(offset), (bytes.size - offset).convert()).toInt()
                if (written > 0) {
                    offset += written
                    continue
                }
                if (written < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    val sysErr = posixSystemException("write", err)
                    notifyError(sysErr)
                    throw sysErr
                }
                val sysErr = KNodeSystemException("EIO", -5, "write", message = "write returned 0 bytes")
                notifyError(sysErr)
                throw sysErr
            }
        }
        lock.withLock {
            totalBytesWritten += len
        }
        return true
    }

    override fun flush(): KNodePromise<Unit> {
        if (isDisposed) {
            val sysErr = KNodeSystemException("EBADF", -9, "flush", message = "Stream is closed")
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
            if (closeUnderlyingOnDispose && posixClose(fd) != 0) {
                val sysErr = posixSystemException("close", posix_errno())
                notifyError(sysErr)
                throw sysErr
            }
            val listeners = lock.withLock { closeListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
    }

    private fun posixSystemException(syscall: String, err: Int): KNodeSystemException {
        val code = AppleProcessBackend.posixErrnoToCode(err)
        val msg = strerror(err)?.toKString() ?: "errno=$err"
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            message = "$code: $msg, $syscall"
        )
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
