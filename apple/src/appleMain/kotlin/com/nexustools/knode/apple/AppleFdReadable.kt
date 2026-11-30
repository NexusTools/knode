@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.EINTR
import platform.posix.close as posixClose
import platform.posix.posix_errno
import platform.posix.read as posixRead
import platform.posix.strerror

/**
 * Darwin POSIX file-descriptor [KNodeReadable] implementation (e.g. `stdin` fd 0)
 * executing blocking `read` syscalls off the event loop via [KNodeIoDispatcher].
 */
class AppleFdReadable(
    private val fd: Int,
    private val ioDispatcher: KNodeIoDispatcher = KNodeIoDispatcher.shared,
    private val closeUnderlyingOnDispose: Boolean = false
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
            var readLen: Int
            while (true) {
                readLen = buf.usePinned { pinned ->
                    posixRead(fd, pinned.addressOf(0), buf.size.convert()).toInt()
                }
                if (readLen >= 0) break
                val err = posix_errno()
                if (err == EINTR) continue
                val sysErr = posixSystemException("read", err)
                notifyError(sysErr)
                throw sysErr
            }
            if (readLen == 0) {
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
                val n = buf.usePinned { pinned ->
                    posixRead(fd, pinned.addressOf(0), buf.size.convert()).toInt()
                }
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    val sysErr = posixSystemException("read", err)
                    notifyError(sysErr)
                    throw sysErr
                }
                if (n == 0) {
                    lock.withLock { endedFlag = true }
                    notifyEnd()
                    break
                }
                val piece = KNodeBuffer.wrap(buf.copyOf(n))
                lock.withLock { totalBytesRead += n }
                chunks.add(piece)
                notifyData(piece)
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

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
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
            if (closeUnderlyingOnDispose) {
                posixClose(fd)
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
