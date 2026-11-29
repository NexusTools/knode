@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.ipc

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toLong
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.memcpy
import platform.windows.CloseHandle
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.UnmapViewOfFile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong

/**
 * Win32 `CreateFileMappingW` / `MapViewOfFile` shared memory region (`mingwX64`).
 */
internal class WindowsSharedMemoryRegion(
    override val name: String,
    override val totalByteSize: Int,
    private val mappingHandle: HANDLE,
    private val viewPtr: CPointer<out CPointed>,
    private val ownsMappingHandle: Boolean = true
) : IpcSharedMemoryRegion {

    private val closedFlag = AtomicBoolean(false)
    private val fence = AtomicLong(0L)
    private val byteBase: CPointer<ByteVar> = viewPtr.reinterpret()

    override val isClosed: Boolean
        get() = closedFlag.load()

    override val descriptorHandle: IpcDescriptorHandle = IpcDescriptorHandle(
        rawHandle = mappingHandle.toLong(),
        kind = IpcDescriptorHandle.Kind.WIN32_HANDLE,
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
            memcpy(pinned.addressOf(dstOffset), byteBase + regionOffset, length.toULong())
        }
    }

    override fun writeBytes(regionOffset: Int, src: ByteArray, srcOffset: Int, length: Int) {
        if (length <= 0) return
        check(!isClosed) { "Shared memory region '$name' is closed." }
        src.usePinned { pinned ->
            memcpy(byteBase + regionOffset, pinned.addressOf(srcOffset), length.toULong())
        }
    }

    override fun close(unlinkOnClose: Boolean) {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        UnmapViewOfFile(viewPtr)
        if (ownsMappingHandle && mappingHandle != INVALID_HANDLE_VALUE) {
            CloseHandle(mappingHandle)
        }
    }
}
