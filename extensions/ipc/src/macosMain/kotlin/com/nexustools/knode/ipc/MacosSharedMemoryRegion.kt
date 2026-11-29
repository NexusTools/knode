@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.ipc

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.close
import platform.posix.memcpy
import platform.posix.munmap
import platform.posix.shm_unlink
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong

/**
 * macOS POSIX `shm_open` + `mmap` shared memory region (`macosArm64` & `macosX64`).
 */
internal class MacosSharedMemoryRegion(
    override val name: String,
    override val totalByteSize: Int,
    private val shmFd: Int,
    private val mapPtr: COpaquePointer,
    private val isNamedShm: Boolean
) : IpcSharedMemoryRegion {

    private val closedFlag = AtomicBoolean(false)
    private val fence = AtomicLong(0L)
    private val byteBase: kotlinx.cinterop.CPointer<ByteVar> = mapPtr.reinterpret()

    override val isClosed: Boolean
        get() = closedFlag.load()

    override val descriptorHandle: IpcDescriptorHandle = IpcDescriptorHandle(
        rawHandle = shmFd.toLong(),
        kind = IpcDescriptorHandle.Kind.POSIX_FD,
        ownsHandle = false,
        metadata = mapOf("shmName" to name, "totalByteSize" to totalByteSize.toString())
    )

    override fun readInt32Volatile(byteOffset: Int): Int {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        return (byteBase + byteOffset)!!.reinterpret<IntVar>().pointed.value
    }

    override fun writeInt32Volatile(byteOffset: Int, value: Int) {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        (byteBase + byteOffset)!!.reinterpret<IntVar>().pointed.value = value
    }

    override fun readInt64Volatile(byteOffset: Int): Long {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        return (byteBase + byteOffset)!!.reinterpret<LongVar>().pointed.value
    }

    override fun writeInt64Volatile(byteOffset: Int, value: Long) {
        check(!isClosed) { "Shared memory region '$name' is closed." }
        (byteBase + byteOffset)!!.reinterpret<LongVar>().pointed.value = value
    }

    override fun memoryBarrier() {
        fence.fetchAndAdd(1L)
    }

    override fun readBytes(regionOffset: Int, dst: ByteArray, dstOffset: Int, length: Int) {
        if (length <= 0) return
        check(!isClosed) { "Shared memory region '$name' is closed." }
        dst.usePinned { pinned ->
            memcpy(pinned.addressOf(dstOffset), byteBase + regionOffset, length.convert())
        }
    }

    override fun writeBytes(regionOffset: Int, src: ByteArray, srcOffset: Int, length: Int) {
        if (length <= 0) return
        check(!isClosed) { "Shared memory region '$name' is closed." }
        src.usePinned { pinned ->
            memcpy(byteBase + regionOffset, pinned.addressOf(srcOffset), length.convert())
        }
    }

    override fun close(unlinkOnClose: Boolean) {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        munmap(mapPtr, totalByteSize.convert())
        if (shmFd >= 0) {
            close(shmFd)
        }
        if (unlinkOnClose && isNamedShm && name.startsWith("/")) {
            shm_unlink(name)
        }
    }
}
