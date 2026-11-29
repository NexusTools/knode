package com.nexustools.knode.ipc

import platform.posix.FD_CLOEXEC
import platform.posix.F_GETFD
import platform.posix.F_SETFD
import platform.posix.close
import platform.posix.dup
import platform.posix.fcntl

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
        val flags = fcntl(duplicated, F_GETFD)
        fcntl(duplicated, F_SETFD, if (flags >= 0) flags or FD_CLOEXEC else FD_CLOEXEC)
        return duplicated.toLong()
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.POSIX_FD && rawHandle >= 0L) {
            close(rawHandle.toInt())
        }
    }
}
