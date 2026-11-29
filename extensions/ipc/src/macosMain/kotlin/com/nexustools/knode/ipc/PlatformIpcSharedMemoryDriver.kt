@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.convert
import platform.posix.MAP_FAILED
import platform.posix.MAP_SHARED
import platform.posix.O_CREAT
import platform.posix.O_RDWR
import platform.posix.PROT_READ
import platform.posix.PROT_WRITE
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.close
import platform.posix.errno
import platform.posix.ftruncate
import platform.posix.mmap
import platform.posix.shm_open
import platform.posix.shm_unlink

internal actual object PlatformIpcSharedMemoryDriver {
    actual val isSupported: Boolean = true

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val shmName = formatDarwinShmName(name)
        val mode = (S_IRUSR or S_IWUSR).toInt()
        val fd = shm_open(shmName, O_CREAT or O_RDWR, mode)
        if (fd < 0) {
            throw IpcException("shm_open failed for '$shmName' (errno=$errno).", code = "EIO")
        }
        MacosUnixSocketSupport.setCloseOnExec(fd)

        if (ftruncate(fd, totalByteSize.convert()) != 0) {
            val err = errno
            close(fd)
            shm_unlink(shmName)
            throw IpcException("ftruncate($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            val err = errno
            close(fd)
            shm_unlink(shmName)
            throw IpcException("mmap($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        return MacosSharedMemoryRegion(shmName, totalByteSize, fd, mapped, isNamedShm = true)
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val shmName = formatDarwinShmName(name)
        val fd = shm_open(shmName, O_RDWR, 0)
        if (fd < 0) {
            throw IpcException("shm_open(O_RDWR) failed for '$shmName' (errno=$errno).", code = "ENOENT")
        }
        MacosUnixSocketSupport.setCloseOnExec(fd)
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            val err = errno
            close(fd)
            throw IpcException("mmap($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        return MacosSharedMemoryRegion(shmName, totalByteSize, fd, mapped, isNamedShm = true)
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        if (!handle.isValid || handle.kind != IpcDescriptorHandle.Kind.POSIX_FD) {
            throw IpcException("Invalid POSIX FD handle for shared memory.", code = "EBADF")
        }
        val fd = handle.rawHandle.toInt()
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            throw IpcException("mmap($totalByteSize) failed on fd $fd (errno=$errno).", code = "EIO")
        }
        val label = handle.metadata["shmName"] ?: "fd:$fd"
        return MacosSharedMemoryRegion(label, totalByteSize, -1, mapped, isNamedShm = false)
    }

    private fun formatDarwinShmName(raw: String): String {
        // Darwin PSHMNAMLEN max is 31 bytes including leading '/'; 19 bytes stays well within bounds.
        return "/k_${IpcHash.fnv1a64Hex(raw.trim()).take(16)}"
    }
}
