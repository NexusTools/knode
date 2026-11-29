@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toLong
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.DUPLICATE_SAME_ACCESS
import platform.windows.DuplicateHandle
import platform.windows.GetCurrentProcess
import platform.windows.HANDLEVar
import platform.windows.INVALID_HANDLE_VALUE

internal actual object PlatformDescriptorHandleSupport {
    actual fun defaultKind(): IpcDescriptorHandle.Kind = IpcDescriptorHandle.Kind.WIN32_HANDLE

    actual fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long {
        if (kind != IpcDescriptorHandle.Kind.WIN32_HANDLE) {
            throw IpcException("Windows descriptor duplication requires WIN32_HANDLE kind.", code = "EINVAL")
        }
        val srcHandle = rawHandle.toCPointer<kotlinx.cinterop.CPointed>()
        if (srcHandle == null || srcHandle == INVALID_HANDLE_VALUE) {
            throw IpcException("Invalid Win32 handle.", code = "EBADF")
        }
        return memScoped {
            val outVar = alloc<HANDLEVar>()
            val proc = GetCurrentProcess()
            val ok = DuplicateHandle(
                proc,
                srcHandle,
                proc,
                outVar.ptr,
                0u,
                0,
                DUPLICATE_SAME_ACCESS.toUInt()
            )
            if (ok == 0 || outVar.value == null) {
                throw IpcException("DuplicateHandle failed for Win32 handle.", code = "EIO")
            }
            outVar.value.toLong()
        }
    }

    actual fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long) {
        if (kind == IpcDescriptorHandle.Kind.WIN32_HANDLE && rawHandle != 0L && rawHandle != -1L) {
            val handle = rawHandle.toCPointer<kotlinx.cinterop.CPointed>()
            if (handle != null && handle != INVALID_HANDLE_VALUE) {
                CloseHandle(handle)
            }
        }
    }
}
