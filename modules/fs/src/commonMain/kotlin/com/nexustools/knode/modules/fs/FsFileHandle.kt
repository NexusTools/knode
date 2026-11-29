package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

internal class FsFileHandle(
    private val backend: FsPlatformBackend,
    override val fd: Int
) : KNodeFsFileHandle {
    private val lock = KNodePlatformLock()
    private var closed = false

    override val isDisposed: Boolean
        get() = lock.withLock { closed }

    override fun read(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
        ensureOpen()
        return backend.submitAsync {
            backend.readSync(fd, buffer, offset, length, position)
        }
    }

    override fun readFile(): KNodePromise<KNodeBuffer> {
        ensureOpen()
        return backend.submitAsync {
            val st = backend.statFdSync(fd)
            val total = st.size.coerceAtLeast(0L)
            if (total == 0L) {
                val probe = KNodeBuffer.alloc(65536)
                val out = mutableListOf<ByteArray>()
                var pos = 0L
                while (true) {
                    val n = backend.readSync(fd, probe, 0, probe.length, pos)
                    if (n <= 0) break
                    out.add(probe.subarray(0, n).toByteArray())
                    pos += n.toLong()
                }
                if (out.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.from(combineChunks(out))
            } else {
                val cap = total.toInt()
                val buf = KNodeBuffer.alloc(cap)
                var pos = 0
                while (pos < cap) {
                    val n = backend.readSync(fd, buf, pos, cap - pos, pos.toLong())
                    if (n <= 0) break
                    pos += n
                }
                if (pos == cap) buf else buf.subarray(0, pos)
            }
        }
    }

    override fun write(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
        ensureOpen()
        return backend.submitAsync {
            backend.writeSync(fd, buffer, offset, length, position)
        }
    }

    override fun writeString(data: String, position: Long?, encoding: KNodeBufferEncoding): KNodePromise<Int> {
        val buf = KNodeBuffer.from(data, encoding)
        return write(buf, 0, buf.length, position)
    }

    override fun stat(): KNodePromise<KNodeFsStats> {
        ensureOpen()
        return backend.submitAsync { backend.statFdSync(fd) }
    }

    override fun truncate(length: Long): KNodePromise<Unit> {
        ensureOpen()
        return backend.submitAsync { backend.truncateFdSync(fd, length) }
    }

    override fun sync(): KNodePromise<Unit> {
        ensureOpen()
        return backend.submitAsync { backend.syncFdSync(fd, dataOnly = false) }
    }

    override fun datasync(): KNodePromise<Unit> {
        ensureOpen()
        return backend.submitAsync { backend.syncFdSync(fd, dataOnly = true) }
    }

    override fun close(): KNodePromise<Unit> {
        val closeNow = lock.withLock {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (!closeNow) return KNodePromise.resolve(Unit)
        return backend.submitAsync { backend.closeSync(fd) }
    }

    override fun dispose() {
        val closeNow = lock.withLock {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (closeNow) {
            backend.closeSync(fd)
        }
    }

    private fun ensureOpen() {
        if (lock.withLock { closed }) {
            throw KNodeException("FileHandle is closed", code = "ERR_INVALID_STATE")
        }
    }

    private fun combineChunks(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val result = ByteArray(total)
        var off = 0
        for (c in chunks) {
            c.copyInto(result, off)
            off += c.size
        }
        return result
    }
}
