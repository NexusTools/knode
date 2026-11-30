package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

internal class FsWriteStream(
    private val backend: FsPlatformBackend,
    private val path: String,
    private val writeOptions: KNodeFsWriteStreamOptions
) : Writable(KNodeStreamOptions(highWaterMark = writeOptions.highWaterMark, autoDestroy = writeOptions.autoClose)) {
    private val ioLock = KNodePlatformLock()
    private val parsedFlags = FsOpenFlags.parse(writeOptions.flags)
    private var fd: Int? = null
    private var writePos: Long? = writeOptions.start
    private var closedFlag = false
    private val loop = KNodeEventLoop.current()

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        return backend.submitAsync {
            val handleFd = ensureOpenSync()
            var written = 0
            while (written < chunk.length) {
                val pos = ioLock.withLock { writePos }
                val step = backend.writeSync(handleFd, chunk, written, chunk.length - written, pos)
                if (step <= 0) break
                written += step
                if (pos != null) {
                    ioLock.withLock { writePos = pos + step.toLong() }
                }
            }
            Unit
        }
    }

    override fun finalWrite(): KNodePromise<Unit> {
        return backend.submitAsync {
            ensureOpenSync()
            if (writeOptions.autoClose) {
                val fdToClose = ioLock.withLock {
                    val f = fd
                    fd = null
                    closedFlag = true
                    f
                }
                if (fdToClose != null) {
                    backend.closeSync(fdToClose)
                }
            }
            Unit
        }
    }

    override fun dispose() {
        val fdToClose = ioLock.withLock {
            closedFlag = true
            val f = fd
            fd = null
            f
        }
        if (fdToClose != null && writeOptions.autoClose) {
            backend.closeSync(fdToClose)
        }
        super.dispose()
    }

    private fun ensureOpenSync(): Int {
        val existing = ioLock.withLock { fd }
        if (existing != null) return existing
        val opened = backend.openSync(path, parsedFlags, writeOptions.mode)
        val closeImmediate = ioLock.withLock {
            if (closedFlag) true else {
                fd = opened
                false
            }
        }
        if (closeImmediate) {
            backend.closeSync(opened)
            throw IllegalStateException("WriteStream closed during open")
        }
        loop.enqueuePendingCallback { emit("open", opened) }
        loop.hook.wakeUp()
        return opened
    }
}
