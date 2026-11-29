package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual object PlatformDescriptorHandleSupport {
    actual fun defaultKind(): IpcDescriptorHandle.Kind =
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            IpcDescriptorHandle.Kind.WIN32_HANDLE
        } else {
            IpcDescriptorHandle.Kind.POSIX_FD
        }

    actual fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long {
        if (kind == IpcDescriptorHandle.Kind.WIN32_HANDLE && JvmWindowsNamedPipeBridge.isSupported()) {
            return JvmWindowsNamedPipeBridge.duplicateHandleInCurrentProcess(rawHandle)
        }
        throw KNodeUnsupportedCapabilityException(
            "Local OS descriptor duplication is not supported directly in standard JVM runtime without Win32 FFM."
        )
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.WIN32_HANDLE && JvmWindowsNamedPipeBridge.isSupported()) {
            JvmWindowsNamedPipeBridge.closeRawHandle(rawHandle)
        }
    }
}
