package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual object PlatformIpcSharedMemoryDriver {
    actual val isSupported: Boolean = false

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException("Cross-process POSIX shared memory is not supported on iOS.")
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException("Cross-process POSIX shared memory is not supported on iOS.")
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException("Cross-process POSIX shared memory is not supported on iOS.")
    }
}
