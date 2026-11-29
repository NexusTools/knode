@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import platform.linux.SYS_memfd_create
import platform.posix.MAP_FAILED
import platform.posix.MAP_SHARED
import platform.posix.O_CREAT
import platform.posix.O_RDWR
import platform.posix.PROT_READ
import platform.posix.PROT_WRITE
import platform.posix.S_IRUSR
import platform.posix.S_IWUSR
import platform.posix.close
import platform.posix.ftruncate
import platform.posix.mmap
import platform.posix.posix_errno
import platform.posix.shm_open
import platform.posix.shm_unlink
import platform.posix.syscall

internal actual object PlatformIpcSharedMemoryDriver {
    private const val MFD_CLOEXEC: UInt = 1u

    actual val isSupported: Boolean = true

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val shmName = formatPosixShmName(name)
        var fd = shm_open(shmName, O_CREAT or O_RDWR, (S_IRUSR or S_IWUSR).convert())
        var isNamed = true
        if (fd < 0) {
            // Fallback to anonymous memfd_create when /dev/shm is unavailable.
            fd = syscall(SYS_memfd_create.convert(), name.cstr, MFD_CLOEXEC).toInt()
            isNamed = false
        }
        if (fd < 0) {
            throw IpcException("shm_open / memfd_create failed for '$shmName' (errno=${posix_errno()}).", code = "EIO")
        }
        LinuxUnixSocketAddressHelper.setCloseOnExec(fd)

        if (ftruncate(fd, totalByteSize.convert()) != 0) {
            val err = posix_errno()
            close(fd)
            if (isNamed) shm_unlink(shmName)
            throw IpcException("ftruncate($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            val err = posix_errno()
            close(fd)
            if (isNamed) shm_unlink(shmName)
            throw IpcException("mmap($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        return LinuxSharedMemoryRegion(shmName, totalByteSize, fd, mapped, isNamedShm = isNamed)
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val shmName = formatPosixShmName(name)
        val fd = shm_open(shmName, O_RDWR, 0u)
        if (fd < 0) {
            throw IpcException("shm_open(O_RDWR) failed for '$shmName' (errno=${posix_errno()}).", code = "ENOENT")
        }
        LinuxUnixSocketAddressHelper.setCloseOnExec(fd)
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            val err = posix_errno()
            close(fd)
            throw IpcException("mmap($totalByteSize) failed for '$shmName' (errno=$err).", code = "EIO")
        }
        return LinuxSharedMemoryRegion(shmName, totalByteSize, fd, mapped, isNamedShm = true)
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        if (!handle.isValid || handle.kind != IpcDescriptorHandle.Kind.POSIX_FD) {
            throw IpcException("Invalid POSIX FD handle for shared memory.", code = "EBADF")
        }
        val fd = handle.rawHandle.toInt()
        val mapped = mmap(null, totalByteSize.convert(), PROT_READ or PROT_WRITE, MAP_SHARED, fd, 0)
        if (mapped == null || mapped == MAP_FAILED) {
            throw IpcException("mmap($totalByteSize) failed on fd $fd (errno=${posix_errno()}).", code = "EIO")
        }
        val label = handle.metadata["shmName"] ?: "fd:$fd"
        return LinuxSharedMemoryRegion(label, totalByteSize, -1, mapped, isNamedShm = false)
    }

    private fun formatPosixShmName(raw: String): String {
        val clean = raw.trim()
        return "/k_${IpcHash.fnv1a64Hex(clean).take(24)}"
    }
}
