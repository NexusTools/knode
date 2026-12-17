package com.nexustools.knode.ipc

import java.io.IOException
import java.lang.invoke.VarHandle
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JVM memory-mapped shared memory region backed by [MappedByteBuffer] and [FileChannel].
 */
internal class JvmSharedMemoryRegion(
    override val name: String,
    override val totalByteSize: Int,
    private val path: Path,
    private val channel: FileChannel,
    private val mapped: MappedByteBuffer
) : IpcSharedMemoryRegion {

    private val closedFlag = AtomicBoolean(false)

    init {
        mapped.order(ByteOrder.LITTLE_ENDIAN)
    }

    override val descriptorHandle: IpcDescriptorHandle? = null

    override val isClosed: Boolean
        get() = closedFlag.get()

    override fun readInt32Volatile(byteOffset: Int): Int {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        VarHandle.acquireFence()
        return mapped.getInt(byteOffset)
    }

    override fun writeInt32Volatile(byteOffset: Int, value: Int) {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        mapped.putInt(byteOffset, value)
        VarHandle.releaseFence()
    }

    override fun readInt64Volatile(byteOffset: Int): Long {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        VarHandle.acquireFence()
        return mapped.getLong(byteOffset)
    }

    override fun writeInt64Volatile(byteOffset: Int, value: Long) {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        mapped.putLong(byteOffset, value)
        VarHandle.releaseFence()
    }

    override fun memoryBarrier() {
        VarHandle.fullFence()
    }

    override fun readBytes(regionOffset: Int, dst: ByteArray, dstOffset: Int, length: Int) {
        if (length <= 0) return
        check(!isClosed) { "Shared memory region '$name' is closed." }
        val view = mapped.duplicate()
        view.position(regionOffset)
        view.get(dst, dstOffset, length)
    }

    override fun writeBytes(regionOffset: Int, src: ByteArray, srcOffset: Int, length: Int) {
        if (length <= 0) return
        check(!isClosed) { "Shared memory region '$name' is closed." }
        val view = mapped.duplicate()
        view.position(regionOffset)
        view.put(src, srcOffset, length)
    }

    override fun close(unlinkOnClose: Boolean) {
        if (!closedFlag.compareAndSet(false, true)) return
        var closeFailure: IOException? = null
        try {
            channel.close()
        } catch (e: IOException) {
            closeFailure = e
        }
        if (unlinkOnClose) {
            try {
                Files.deleteIfExists(path)
            } catch (e: IOException) {
                if (closeFailure != null) {
                    closeFailure.addSuppressed(e)
                } else {
                    closeFailure = e
                }
            }
        }
        if (closeFailure != null) {
            throw IpcException("Failed to close shared memory region '$name'.", code = "EIO", cause = closeFailure)
        }
    }
}
