package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption

internal actual object PlatformIpcSharedMemoryDriver {
    actual val isSupported: Boolean = true

    actual fun create(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val path = resolveBackingPath(name)
        val parent = path.parent
        if (parent != null) {
            Files.createDirectories(parent)
            try {
                JvmUnixDomainSocketBridge.applyOwnerOnlyDirPermissions(parent)
            } catch (_: UnsupportedOperationException) {
            }
        }
        val channel = FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE
        )
        return try {
            try {
                JvmUnixDomainSocketBridge.applyOwnerOnlyFilePermissions(path)
            } catch (_: UnsupportedOperationException) {
            }
            channel.truncate(totalByteSize.toLong())
            val mapped = channel.map(FileChannel.MapMode.READ_WRITE, 0L, totalByteSize.toLong())
            JvmSharedMemoryRegion(name, totalByteSize, path, channel, mapped)
        } catch (t: Throwable) {
            try {
                channel.close()
            } catch (_: Throwable) {
            }
            throw t
        }
    }

    actual fun open(name: String, totalByteSize: Int): IpcSharedMemoryRegion {
        val path = resolveBackingPath(name)
        if (!Files.exists(path)) {
            throw IpcException("Shared memory backing path does not exist for '$name'.", code = "ENOENT")
        }
        val channel = FileChannel.open(
            path,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE
        )
        return try {
            val mapped = channel.map(FileChannel.MapMode.READ_WRITE, 0L, totalByteSize.toLong())
            JvmSharedMemoryRegion(name, totalByteSize, path, channel, mapped)
        } catch (t: Throwable) {
            try {
                channel.close()
            } catch (_: Throwable) {
            }
            throw t
        }
    }

    actual fun openDescriptor(handle: IpcDescriptorHandle, totalByteSize: Int): IpcSharedMemoryRegion {
        throw KNodeUnsupportedCapabilityException(
            "Opening shared memory from raw OS descriptor handles is only available on native desktop targets."
        )
    }

    private fun resolveBackingPath(rawName: String): Path {
        val fileName = "knode_shm_${IpcHash.fnv1a64Hex(rawName.trim())}_${IpcHash.sanitizeChannelStem(rawName)}.shm"
        val devShm = Paths.get("/dev/shm")
        if (Files.isDirectory(devShm) && Files.isWritable(devShm)) {
            return devShm.resolve(fileName)
        }
        val tmpRoot = System.getProperty("java.io.tmpdir").orEmpty().ifBlank { "/tmp" }
        return Paths.get(tmpRoot, "knode-shm", fileName)
    }
}
