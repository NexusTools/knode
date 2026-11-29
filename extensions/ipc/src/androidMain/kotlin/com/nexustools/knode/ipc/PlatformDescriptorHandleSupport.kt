package com.nexustools.knode.ipc

import android.os.ParcelFileDescriptor
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

internal actual object PlatformDescriptorHandleSupport {
    actual fun defaultKind(): IpcDescriptorHandle.Kind = IpcDescriptorHandle.Kind.POSIX_FD

    actual fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long {
        if (kind != IpcDescriptorHandle.Kind.POSIX_FD || rawHandle < 0L) {
            throw KNodeUnsupportedCapabilityException("Invalid Android POSIX fd: $rawHandle.")
        }
        return try {
            ParcelFileDescriptor.adoptFd(rawHandle.toInt()).dup().detachFd().toLong()
        } catch (t: Throwable) {
            throw IpcException("ParcelFileDescriptor.dup failed for fd $rawHandle.", code = "EIO", cause = t)
        }
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.POSIX_FD && rawHandle >= 0L) {
            try {
                ParcelFileDescriptor.adoptFd(rawHandle.toInt()).close()
            } catch (_: Throwable) {
            }
        }
    }
}
