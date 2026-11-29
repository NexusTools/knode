@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.convert
import kotlinx.cinterop.toCPointer
import platform.windows.CloseHandle
import platform.windows.CreateFileMappingW
import platform.windows.FILE_MAP_ALL_ACCESS
import platform.windows.GetLastError
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.MapViewOfFile
import platform.windows.OpenFileMappingW
import platform.windows.PAGE_READWRITE

internal actual object PlatformIpcSharedMemoryDriver {
    actual val isSupported: Boolean = true

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val winName = formatWin32MappingName(name)
        val hMap = WindowsNamedPipeSecurity.withCurrentUserPipeSecurityAttributes { saPtr ->
            CreateFileMappingW(
                INVALID_HANDLE_VALUE,
                saPtr,
                PAGE_READWRITE.toUInt(),
                0u,
                totalByteSize.toUInt(),
                winName
            )
        } ?: throw IpcException("CreateFileMappingW failed for '$winName' (err=${GetLastError()}).", code = "EIO")

        val view = MapViewOfFile(hMap, FILE_MAP_ALL_ACCESS.toUInt(), 0u, 0u, totalByteSize.convert())
        if (view == null) {
            val err = GetLastError()
            CloseHandle(hMap)
            throw IpcException("MapViewOfFile failed for '$winName' (err=$err).", code = "EIO")
        }
        return WindowsSharedMemoryRegion(winName, totalByteSize, hMap, view, ownsMappingHandle = true)
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val winName = formatWin32MappingName(name)
        val hMap = OpenFileMappingW(FILE_MAP_ALL_ACCESS.toUInt(), 0, winName)
            ?: throw IpcException("OpenFileMappingW failed for '$winName' (err=${GetLastError()}).", code = "ENOENT")

        val view = MapViewOfFile(hMap, FILE_MAP_ALL_ACCESS.toUInt(), 0u, 0u, totalByteSize.convert())
        if (view == null) {
            val err = GetLastError()
            CloseHandle(hMap)
            throw IpcException("MapViewOfFile failed for '$winName' (err=$err).", code = "EIO")
        }
        return WindowsSharedMemoryRegion(winName, totalByteSize, hMap, view, ownsMappingHandle = true)
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        if (!handle.isValid || handle.kind != IpcDescriptorHandle.Kind.WIN32_HANDLE) {
            throw IpcException("Invalid Win32 handle for shared memory.", code = "EBADF")
        }
        val hMap = handle.rawHandle.toCPointer<kotlinx.cinterop.CPointed>()
            ?: throw IpcException("Null Win32 shared memory handle.", code = "EBADF")
        val view = MapViewOfFile(hMap, FILE_MAP_ALL_ACCESS.toUInt(), 0u, 0u, totalByteSize.convert())
            ?: throw IpcException("MapViewOfFile failed on duplicated handle (err=${GetLastError()}).", code = "EIO")
        val label = handle.metadata["shmName"] ?: "handle:${handle.rawHandle}"
        return WindowsSharedMemoryRegion(label, totalByteSize, hMap, view, ownsMappingHandle = false)
    }

    private fun formatWin32MappingName(raw: String): String {
        val clean = raw.trim().replace('\\', '_').replace('/', '_')
        return if (clean.startsWith("Local_")) {
            "Local\\" + clean.removePrefix("Local_")
        } else {
            "Local\\knode.shm." + IpcHash.fnv1a64Hex(clean) + "." + IpcHash.sanitizeChannelStem(clean)
        }
    }
}
