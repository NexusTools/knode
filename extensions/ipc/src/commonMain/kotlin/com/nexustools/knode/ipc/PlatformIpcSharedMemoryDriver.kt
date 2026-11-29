package com.nexustools.knode.ipc

/**
 * Platform factory creating or opening cross-process shared memory regions.
 */
internal expect object PlatformIpcSharedMemoryDriver {
    val isSupported: Boolean

    fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion
    fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion
    fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion
}
