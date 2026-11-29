package com.nexustools.knode.ipc

import platform.posix.close
import platform.posix.dup

internal actual object PlatformDescriptorHandleSupport {
    actual fun defaultKind(): IpcDescriptorHandle.Kind = IpcDescriptorHandle.Kind.POSIX_FD

    actual fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long {
        if (kind != IpcDescriptorHandle.Kind.POSIX_FD || rawHandle < 0L) {
            throw IpcException("Invalid POSIX fd for duplication: $rawHandle.", code = "EBADF")
        }
        val duplicated = dup(rawHandle.toInt())
        if (duplicated < 0) {
            throw IpcException("dup($rawHandle) failed.", code = "EIO")
        }
        LinuxUnixSocketAddressHelper.setCloseOnExec(duplicated)
        return duplicated.toLong()
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.POSIX_FD && rawHandle >= 0L) {
            close(rawHandle.toInt())
        }
    }
}
