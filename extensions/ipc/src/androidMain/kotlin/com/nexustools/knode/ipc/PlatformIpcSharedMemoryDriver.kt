package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual object PlatformIpcSharedMemoryDriver {
    actual val isSupported: Boolean = false

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException(
            "Named POSIX shm_open rings are not supported directly on Android without ASharedMemory NDK integration."
        )
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException(
            "Named POSIX shm_open rings are not supported directly on Android."
        )
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException(
            "Opening shared memory from raw descriptor handles is not yet supported on Android."
        )
    }
}
