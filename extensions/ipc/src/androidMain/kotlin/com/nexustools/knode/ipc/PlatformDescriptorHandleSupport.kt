package com.nexustools.knode.ipc

import android.os.ParcelFileDescriptor
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import java.io.IOException

internal actual object PlatformDescriptorHandleSupport {
    actual fun defaultKind(): IpcDescriptorHandle.Kind = IpcDescriptorHandle.Kind.POSIX_FD

    actual fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long {
        if (kind != IpcDescriptorHandle.Kind.POSIX_FD || rawHandle < 0L) {
            throw KNodeUnsupportedCapabilityException("Invalid Android POSIX fd: $rawHandle.")
        }
        return try {
            ParcelFileDescriptor.fromFd(rawHandle.toInt()).detachFd().toLong()
        } catch (e: IOException) {
            throw IpcException("ParcelFileDescriptor.fromFd failed for fd $rawHandle.", code = "EIO", cause = e)
        }
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.POSIX_FD && rawHandle >= 0L) {
            try {
                ParcelFileDescriptor.adoptFd(rawHandle.toInt()).close()
            } catch (e: IOException) {
                throw IpcException("Failed to close Android POSIX fd $rawHandle.", code = "EIO", cause = e)
            }
        }
    }
}
