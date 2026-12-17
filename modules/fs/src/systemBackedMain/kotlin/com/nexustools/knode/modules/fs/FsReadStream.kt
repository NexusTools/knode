package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher

internal class FsReadStream(
    private val path: String,
    private val readOptions: KNodeFsReadStreamOptions
) : Readable(KNodeStreamOptions(highWaterMark = readOptions.highWaterMark, autoDestroy = readOptions.autoClose)) {
    private val ioLock = KNodePlatformLock()
    private val parsedFlags = FsOpenFlags.parse(readOptions.flags)
    private var fd: Int? = null
    private var currentPos: Long = readOptions.start.coerceAtLeast(0L)
    private var reading = false
    private var pendingDemandRead = false
    private var eofReached = false
    private var closedFlag = false
    private val loop = KNodeEventLoop.current()

    override fun constructRead(size: Int) {
        triggerPump(allowWhenPaused = true)
    }

    override fun dispose() {
        val fdToClose = ioLock.withLock {
            closedFlag = true
            pendingDemandRead = false
            val current = fd
            fd = null
            current
        }
        if (fdToClose != null && readOptions.autoClose) {
            PlatformFs.closeSync(fdToClose)
        }
        super.dispose()
    }

    private fun triggerPump(allowWhenPaused: Boolean = false) {
        val shouldStart = ioLock.withLock {
            if (eofReached || closedFlag || isDisposed) {
                pendingDemandRead = false
                false
            } else if (reading) {
                if (allowWhenPaused) {
                    pendingDemandRead = true
                }
                false
            } else if (isPaused && !allowWhenPaused) {
                false
            } else {
                pendingDemandRead = false
                reading = true
                true
            }
        }
        if (!shouldStart) return

        loop.addRef()
        KNodeIoDispatcher.shared.submit(loop) {
            val existingFd = ioLock.withLock { fd }
            val handleFd = existingFd ?: PlatformFs.openSync(path, parsedFlags, readOptions.mode).also { opened ->
                val closeImmediate = ioLock.withLock {
                    if (closedFlag) {
                        true
                    } else {
                        fd = opened
                        false
                    }
                }
                if (closeImmediate) {
                    PlatformFs.closeSync(opened)
                    return@submit null
                }
                loop.enqueuePendingCallback { emit("open", opened) }
                loop.hook.wakeUp()
            }

            val pos = ioLock.withLock { currentPos }
            val endLimit = readOptions.end
            val maxToRead = if (endLimit != null) {
                val remaining = (endLimit - pos + 1L)
                if (remaining <= 0L) 0 else minOf(readOptions.highWaterMark.toLong(), remaining).toInt()
            } else {
                readOptions.highWaterMark.coerceAtLeast(1024)
            }
            if (maxToRead <= 0) {
                KNodeBuffer.EMPTY
            } else {
                val buf = KNodeBuffer.alloc(maxToRead)
                val n = PlatformFs.readSync(handleFd, buf, 0, maxToRead, pos)
                if (n <= 0) KNodeBuffer.EMPTY else buf.subarray(0, n)
            }
        }.then { chunk ->
            try {
                if (chunk == null || ioLock.withLock { closedFlag }) {
                    return@then Unit
                }
                if (chunk.length == 0) {
                    val fdToClose = ioLock.withLock {
                        reading = false
                        eofReached = true
                        if (readOptions.autoClose) {
                            val f = fd
                            fd = null
                            f
                        } else {
                            null
                        }
                    }
                    if (fdToClose != null) {
                        PlatformFs.closeSync(fdToClose)
                    }
                    push(null)
                    if (readOptions.autoClose) {
                        dispose()
                    }
                } else {
                    val shouldContinueDemand = ioLock.withLock {
                        currentPos += chunk.length.toLong()
                        reading = false
                        val demand = pendingDemandRead
                        pendingDemandRead = false
                        demand
                    }
                    val wantMore = push(chunk)
                    if (shouldContinueDemand || (wantMore && !isPaused)) {
                        triggerPump(allowWhenPaused = shouldContinueDemand)
                    }
                }
                Unit
            } finally {
                loop.removeRef()
            }
        }.catchError { err ->
            try {
                ioLock.withLock { reading = false }
                destroy(err)
            } finally {
                loop.removeRef()
            }
        }
    }
}
