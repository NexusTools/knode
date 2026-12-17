@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.ERROR_BROKEN_PIPE
import platform.windows.ERROR_HANDLE_EOF
import platform.windows.ERROR_INVALID_HANDLE
import platform.windows.GetLastError
import platform.windows.GetStdHandle
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.ReadFile

/**
 * Windows Win32 standard-handle [KNodeReadable] implementation (e.g. `STD_INPUT_HANDLE`)
 * executing blocking `ReadFile` calls off the event loop via [KNodeIoDispatcher].
 */
class Win32StdReadable(
    private val stdHandleId: UInt,
    private val ioDispatcher: KNodeIoDispatcher = KNodeIoDispatcher.shared,
    private val closeUnderlyingOnDispose: Boolean = false
) : KNodeReadable {
    private val lock = KNodePlatformLock()
    private val pushback = ArrayDeque<KNodeBuffer>()
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val resumeListeners = mutableListOf<() -> Unit>()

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
            val handle = resolveHandle(loop, "read")
            val buf = ByteArray(maxBytes.coerceIn(1, 256 * 1024))
            var readCount = 0
            var eof = false
            memScoped {
                val readVar = alloc<UIntVar>()
                val ok = buf.usePinned { pinned ->
                    ReadFile(handle, pinned.addressOf(0), buf.size.toUInt(), readVar.ptr, null)
                }
                if (ok == 0) {
                    val err = GetLastError().toInt()
                    if (err == ERROR_HANDLE_EOF || err == ERROR_BROKEN_PIPE) {
                        eof = true
                    } else {
                        val sysErr = Win32ErrorTranslator.toSystemException("read", err.toUInt())
                        notifyError(loop, sysErr)
                        throw sysErr
                    }
                } else {
                    readCount = readVar.value.toInt()
                    if (readCount <= 0) {
                        eof = true
                    }
                }
            }
            if (eof) {
                lock.withLock { endedFlag = true }
                notifyEnd(loop)
                null
            } else {
                val out = KNodeBuffer.wrap(if (readCount == buf.size) buf else buf.copyOf(readCount))
                lock.withLock { totalBytesRead += readCount }
                notifyData(loop, out)
                out
            }
        }
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        val loop = KNodeEventLoop.current()
        return ioDispatcher.submit(loop) {
            val handle = resolveHandle(loop, "read")
            val chunks = ArrayList<KNodeBuffer>()
            lock.withLock {
                while (pushback.isNotEmpty()) {
                    chunks.add(pushback.removeFirst())
                }
            }
            val buf = ByteArray(16384)
            memScoped {
                val readVar = alloc<UIntVar>()
                while (!isDisposed && !isEnded) {
                    val ok = buf.usePinned { pinned ->
                        ReadFile(handle, pinned.addressOf(0), buf.size.toUInt(), readVar.ptr, null)
                    }
                    if (ok == 0) {
                        val err = GetLastError().toInt()
                        if (err == ERROR_HANDLE_EOF || err == ERROR_BROKEN_PIPE) {
                            lock.withLock { endedFlag = true }
                            notifyEnd(loop)
                            break
                        }
                        val sysErr = Win32ErrorTranslator.toSystemException("read", err.toUInt())
                        notifyError(loop, sysErr)
                        throw sysErr
                    }
                    val count = readVar.value.toInt()
                    if (count <= 0) {
                        lock.withLock { endedFlag = true }
                        notifyEnd(loop)
                        break
                    }
                    val piece = KNodeBuffer.wrap(buf.copyOf(count))
                    lock.withLock { totalBytesRead += count }
                    chunks.add(piece)
                    notifyData(loop, piece)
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
        val pendingResume = lock.withLock {
            pausedFlag = false
            if (resumeListeners.isEmpty()) emptyList()
            else resumeListeners.toList().also { resumeListeners.clear() }
        }
        for (cb in pendingResume) {
            cb()
        }
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length == 0) return
        lock.withLock {
            pushback.addFirst(buffer)
        }
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<Long>(loop)
        var totalBytes = 0L

        fun finishPipe() {
            val donePromise = if (endDestination) {
                destination.end(null)
            } else {
                destination.flush()
            }
            donePromise.then(
                onFulfilled = { resolvers.resolve(totalBytes) },
                onRejected = { err -> resolvers.reject(err) }
            )
        }

        fun pumpNext() {
            if (isDisposed || isEnded) {
                finishPipe()
                return
            }
            if (isPaused) {
                awaitResume(loop) { pumpNext() }
                return
            }
            read(16384).then(
                onFulfilled = { chunk ->
                    if (chunk == null) {
                        finishPipe()
                    } else {
                        totalBytes += chunk.length.toLong()
                        val canContinue = try {
                            destination.write(chunk)
                        } catch (err: Throwable) {
                            resolvers.reject(err)
                            return@then
                        }
                        if (canContinue) {
                            pumpNext()
                        } else {
                            var drainDisp: KNodeDisposable? = null
                            var errDisp: KNodeDisposable? = null
                            drainDisp = destination.onDrain {
                                drainDisp?.dispose()
                                errDisp?.dispose()
                                pumpNext()
                            }
                            errDisp = destination.onError { err ->
                                drainDisp.dispose()
                                errDisp?.dispose()
                                resolvers.reject(err)
                            }
                        }
                    }
                },
                onRejected = { err ->
                    resolvers.reject(err)
                }
            )
        }

        pumpNext()
        return resolvers.promise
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
        val (shouldNotify, pendingResume) = lock.withLock {
            if (disposedFlag) false to emptyList()
            else {
                disposedFlag = true
                endedFlag = true
                val pending = resumeListeners.toList()
                resumeListeners.clear()
                true to pending
            }
        }
        for (cb in pendingResume) {
            cb()
        }
        if (shouldNotify) {
            if (closeUnderlyingOnDispose) {
                val handle = GetStdHandle(stdHandleId)
                if (handle != null && handle != INVALID_HANDLE_VALUE) {
                    CloseHandle(handle)
                }
            }
            val listeners = lock.withLock { closeListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
    }

    private fun awaitResume(loop: KNodeEventLoop, callback: () -> Unit) {
        val runImmediately = lock.withLock {
            if (!pausedFlag || disposedFlag || endedFlag) {
                true
            } else {
                resumeListeners.add { loop.enqueuePendingCallback(callback) }
                false
            }
        }
        if (runImmediately) {
            loop.enqueuePendingCallback(callback)
        }
    }

    private fun resolveHandle(loop: KNodeEventLoop, syscall: String): HANDLE {
        val handle = GetStdHandle(stdHandleId)
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val err = GetLastError().let { if (it == 0u) ERROR_INVALID_HANDLE.toUInt() else it }
            val sysErr = Win32ErrorTranslator.toSystemException(syscall, err)
            notifyError(loop, sysErr)
            throw sysErr
        }
        return handle
    }

    private fun notifyData(loop: KNodeEventLoop, chunk: KNodeBuffer) {
        loop.enqueuePendingCallback {
            val listeners = lock.withLock { dataListeners.toList() }
            for (listener in listeners) {
                listener(chunk)
            }
        }
    }

    private fun notifyEnd(loop: KNodeEventLoop) {
        loop.enqueuePendingCallback {
            val listeners = lock.withLock { endListeners.toList() }
            for (listener in listeners) {
                listener()
            }
        }
    }

    private fun notifyError(loop: KNodeEventLoop, error: Throwable) {
        loop.enqueuePendingCallback {
            val listeners = lock.withLock { errorListeners.toList() }
            for (listener in listeners) {
                listener(error)
            }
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
