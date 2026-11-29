package com.nexustools.knode.ipc

/**
 * Raw byte-addressable cross-process shared memory region mapped into this process address space.
 */
internal interface IpcSharedMemoryRegion {
    val name: String
    val totalByteSize: Int
    val descriptorHandle: IpcDescriptorHandle?
    val isClosed: Boolean

    fun readInt32Volatile(byteOffset: Int): Int
    fun writeInt32Volatile(byteOffset: Int, value: Int)
    fun readInt64Volatile(byteOffset: Int): Long
    fun writeInt64Volatile(byteOffset: Int, value: Long)
    fun memoryBarrier()

    fun readBytes(regionOffset: Int, dst: ByteArray, dstOffset: Int, length: Int)
    fun writeBytes(regionOffset: Int, src: ByteArray, srcOffset: Int, length: Int)
    fun close(unlinkOnClose: Boolean = false)
}
