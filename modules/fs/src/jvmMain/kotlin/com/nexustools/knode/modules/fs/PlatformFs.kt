package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOError
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.UserPrincipalLookupService

internal actual object PlatformFs {
    private val watchScope by lazy { CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher) }
    actual fun readFileSync(path: String): ByteArray = try {
        Files.readAllBytes(Paths.get(path))
    } catch (err: IOException) {
        throw JvmCommonFsSupport.mapIoException("read", err, path)
    }

    actual fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val p = Paths.get(path)
        try {
            Files.write(p, data, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
            applyPosixModeQuietly(p, mode)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("write", err, path)
        }
    }

    actual fun appendFileSync(path: String, data: ByteArray) {
        val p = Paths.get(path)
        try {
            Files.write(p, data, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("append", err, path)
        }
    }

    actual fun accessSync(path: String, mode: Int) {
        val p = Paths.get(path)
        if (!Files.exists(p)) {
            throw KNodeSystemException("ENOENT", -2, "access", path = path, message = "ENOENT: no such file or directory, access '$path'")
        }
        val f = p.toFile()
        if ((mode and KNodeFsConstants.R_OK) != 0 && !f.canRead()) {
            throw KNodeSystemException("EACCES", -13, "access", path = path, message = "EACCES: permission denied, access '$path'")
        }
        if ((mode and KNodeFsConstants.W_OK) != 0 && !f.canWrite()) {
            throw KNodeSystemException("EACCES", -13, "access", path = path, message = "EACCES: permission denied, access '$path'")
        }
        if ((mode and KNodeFsConstants.X_OK) != 0 && !f.canExecute()) {
            throw KNodeSystemException("EACCES", -13, "access", path = path, message = "EACCES: permission denied, access '$path'")
        }
    }

    actual fun statSync(path: String): KNodeFsStats = readStats(Paths.get(path), followLinks = true)

    actual fun lstatSync(path: String): KNodeFsStats = readStats(Paths.get(path), followLinks = false)

    actual fun mkdirSync(path: String, mode: Int) {
        val p = Paths.get(path)
        try {
            Files.createDirectory(p)
            applyPosixModeQuietly(p, mode)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("mkdir", err, path)
        }
    }

    actual fun createTempDirectorySync(candidatePath: String): Boolean {
        val p = Paths.get(candidatePath)
        return try {
            Files.createDirectory(p)
            true
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            false
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("mkdtemp", err, candidatePath)
        }
    }

    actual fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> {
        val dir = Paths.get(path)
        if (!Files.exists(dir)) {
            throw KNodeSystemException("ENOENT", -2, "scandir", path = path)
        }
        if (!Files.isDirectory(dir)) {
            throw KNodeSystemException("ENOTDIR", -20, "scandir", path = path)
        }
        val result = mutableListOf<KNodeFsDirent>()
        try {
            Files.newDirectoryStream(dir).use { stream ->
                for (child in stream) {
                    val attrs = Files.readAttributes(child, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    result.add(
                        KNodeFsDirent(
                            name = child.fileName.toString(),
                            parentPath = path,
                            isFile = attrs.isRegularFile,
                            isDirectory = attrs.isDirectory,
                            isSymbolicLink = attrs.isSymbolicLink
                        )
                    )
                }
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("scandir", err, path)
        }
        return result
    }

    actual fun unlinkSync(path: String) {
        val p = Paths.get(path)
        try {
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
                throw KNodeSystemException("ENOENT", -2, "unlink", path = path)
            }
            if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(p)) {
                throw KNodeSystemException("EPERM", -1, "unlink", path = path)
            }
            Files.delete(p)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("unlink", err, path)
        }
    }

    actual fun rmdirSync(path: String) {
        val p = Paths.get(path)
        try {
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
                throw KNodeSystemException("ENOENT", -2, "rmdir", path = path)
            }
            if (!Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                throw KNodeSystemException("ENOTDIR", -20, "rmdir", path = path)
            }
            Files.delete(p)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("rmdir", err, path)
        }
    }

    actual fun renameSync(oldPath: String, newPath: String) {
        try {
            Files.move(Paths.get(oldPath), Paths.get(newPath), StandardCopyOption.REPLACE_EXISTING)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("rename", err, oldPath, newPath)
        }
    }

    actual fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        try {
            val s = Paths.get(src)
            val d = Paths.get(dest)
            if (exclusive) {
                Files.copy(s, d)
            } else {
                Files.copy(s, d, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("copyfile", err, src, dest)
        }
    }

    actual fun symlinkSync(target: String, path: String, type: String?) {
        try {
            Files.createSymbolicLink(Paths.get(path), Paths.get(target))
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("symlink", err, target, path)
        }
    }

    actual fun readlinkSync(path: String): String = try {
        Files.readSymbolicLink(Paths.get(path)).toString()
    } catch (err: IOException) {
        throw JvmCommonFsSupport.mapIoException("readlink", err, path)
    }

    actual fun realpathSync(path: String): String = try {
        Paths.get(path).toRealPath().toString()
    } catch (err: IOException) {
        throw JvmCommonFsSupport.mapIoException("realpath", err, path)
    }

    actual fun chmodSync(path: String, mode: Int) {
        val p = Paths.get(path)
        if (!Files.exists(p)) {
            throw KNodeSystemException("ENOENT", -2, "chmod", path = path)
        }
        val f = p.toFile()
        val posixView = Files.getFileAttributeView(p, java.nio.file.attribute.PosixFileAttributeView::class.java)
        if (posixView != null) {
            try {
                posixView.setPermissions(modeToPosixPermissions(mode))
                return
            } catch (err: IOException) {
                throw JvmCommonFsSupport.mapIoException("chmod", err, path)
            }
        }
        // On non-POSIX DOS/Windows filesystems, map owner write/readonly bit via DOS attributes/File.
        f.setWritable((mode and 0x80) != 0)
        f.setReadable((mode and 0x100) != 0)
        f.setExecutable((mode and 0x40) != 0)
    }

    actual fun chownSync(path: String, uid: Int, gid: Int) {
        val p = Paths.get(path)
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            throw KNodeSystemException("ENOENT", -2, "chown", path = path)
        }
        val posixView = Files.getFileAttributeView(p, java.nio.file.attribute.PosixFileAttributeView::class.java)
            ?: return // Non-POSIX filesystems (Windows NTFS) do not expose numeric uid/gid ownership via NIO.
        try {
            val lookup: UserPrincipalLookupService = p.fileSystem.userPrincipalLookupService
            if (uid >= 0) {
                posixView.setOwner(lookup.lookupPrincipalByName(uid.toString()))
            }
            if (gid >= 0) {
                posixView.setGroup(lookup.lookupPrincipalByGroupName(gid.toString()))
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("chown", err, path)
        }
    }

    actual fun truncatePathSync(path: String, length: Long) {
        try {
            FileChannel.open(Paths.get(path), StandardOpenOption.WRITE).use { ch ->
                val clamped = length.coerceAtLeast(0L)
                if (clamped < ch.size()) {
                    ch.truncate(clamped)
                } else if (clamped > ch.size()) {
                    ch.write(ByteBuffer.allocate(1), clamped - 1L)
                }
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("truncate", err, path)
        }
    }

    actual fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
        val fd = JvmCommonFsSupport.openChannel(path, flags)
        if (flags.create) {
            applyPosixModeQuietly(Paths.get(path), mode)
        }
        return fd
    }

    actual fun closeSync(fd: Int) = JvmCommonFsSupport.closeFd(fd)

    actual fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        JvmCommonFsSupport.readFd(fd, buffer, offset, length, position)

    actual fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        JvmCommonFsSupport.writeFd(fd, buffer, offset, length, position)

    actual fun statFdSync(fd: Int): KNodeFsStats {
        val ch = JvmCommonFsSupport.getChannel(fd)
        val size = try {
            ch.size()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("fstat", err)
        }
        return KNodeFsStats(isFile = true, isDirectory = false, size = size, mode = 0x81A4)
    }

    actual fun truncateFdSync(fd: Int, length: Long) = JvmCommonFsSupport.truncateFd(fd, length)

    actual fun syncFdSync(fd: Int, dataOnly: Boolean) = JvmCommonFsSupport.syncFd(fd, dataOnly)

    actual fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val target = Paths.get(filename).toAbsolutePath()
        if (!Files.exists(target)) {
            throw KNodeSystemException("ENOENT", -2, "watch", path = filename)
        }
        val watchService = try {
            FileSystems.getDefault().newWatchService()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("watch", err, filename)
        }
        val isDir = Files.isDirectory(target)
        val rootDir = if (isDir) target else target.parent
        val watchedFileName = if (isDir) null else target.fileName.toString()
        val keyDirs = HashMap<WatchKey, Path>()

        fun registerDir(dir: Path) {
            val key = dir.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY
            )
            keyDirs[key] = dir
        }

        try {
            if (isDir && options.recursive) {
                Files.walkFileTree(rootDir, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        registerDir(dir)
                        return FileVisitResult.CONTINUE
                    }
                })
            } else {
                registerDir(rootDir)
            }
        } catch (err: IOException) {
            watchService.close()
            throw JvmCommonFsSupport.mapIoException("watch", err, filename)
        }

        val closedFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        watchScope.launch {
            while (!closedFlag.get()) {
                val key = try {
                    watchService.take()
                } catch (_: ClosedWatchServiceException) {
                    break
                } catch (_: InterruptedException) {
                    break
                } catch (err: CancellationException) {
                    throw err
                } catch (err: IOError) {
                    onError(err)
                    break
                }
                val dir = keyDirs[key]
                for (event in key.pollEvents()) {
                    val kind = event.kind()
                    if (kind === StandardWatchEventKinds.OVERFLOW) continue
                    val contextPath = event.context() as? Path ?: continue
                    val eventFileName = contextPath.toString()
                    if (watchedFileName != null && eventFileName != watchedFileName) continue
                    val rel = if (dir != null && isDir) {
                        rootDir.relativize(dir.resolve(contextPath)).toString().replace('\\', '/')
                    } else {
                        eventFileName
                    }
                    val evType = if (kind === StandardWatchEventKinds.ENTRY_MODIFY) "change" else "rename"
                    onEvent(KNodeFsWatchEvent(eventType = evType, filename = rel))
                    if (isDir && options.recursive && kind === StandardWatchEventKinds.ENTRY_CREATE && dir != null) {
                        val child = dir.resolve(contextPath)
                        if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                            try {
                                registerDir(child)
                            } catch (err: IOException) {
                                onError(err)
                            }
                        }
                    }
                }
                if (!key.reset()) {
                    keyDirs.remove(key)
                    if (keyDirs.isEmpty()) break
                }
            }
        }
        return object : FsWatchSession {
            override fun close() {
                if (!closedFlag.compareAndSet(false, true)) return
                try {
                    watchService.close()
                } catch (err: IOException) {
                    onError(JvmCommonFsSupport.mapIoException("watch", err, filename))
                }
            }
        }
    }

    actual fun sleepMsSync(ms: Long) {
        Thread.sleep(ms)
    }

    actual fun joinPath(parent: String, child: String): String = JvmCommonFsSupport.joinPath(parent, child)

    actual fun parentDirectory(path: String): String? = JvmCommonFsSupport.parentDirectory(path)

    private fun readStats(path: Path, followLinks: Boolean): KNodeFsStats {
        val linkOpts = if (followLinks) emptyArray() else arrayOf(LinkOption.NOFOLLOW_LINKS)
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, *linkOpts)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException(if (followLinks) "stat" else "lstat", err, path.toString())
        }
        val posixAttrs = try {
            Files.readAttributes(path, PosixFileAttributes::class.java, *linkOpts)
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: IOException) {
            null
        }
        val typeBits = when {
            attrs.isSymbolicLink -> 0xA000
            attrs.isDirectory -> 0x4000
            attrs.isRegularFile -> 0x8000
            else -> 0x8000
        }
        val permBits = if (posixAttrs != null) {
            posixPermissionsToMode(posixAttrs.permissions())
        } else {
            val f = path.toFile()
            var bits = 0
            if (f.canRead()) bits = bits or 0x124
            if (f.canWrite()) bits = bits or 0x92
            if (f.canExecute() || attrs.isDirectory) bits = bits or 0x49
            bits
        }
        val mtimeMs = attrs.lastModifiedTime().toMillis().toDouble()
        val atimeMs = attrs.lastAccessTime().toMillis().toDouble()
        val ctimeMs = attrs.creationTime().toMillis().toDouble()
        return KNodeFsStats(
            isFile = attrs.isRegularFile,
            isDirectory = attrs.isDirectory,
            isSymbolicLink = attrs.isSymbolicLink,
            mode = typeBits or permBits,
            size = attrs.size(),
            atimeMs = atimeMs,
            mtimeMs = mtimeMs,
            ctimeMs = mtimeMs,
            birthtimeMs = ctimeMs
        )
    }

    private fun applyPosixModeQuietly(path: Path, mode: Int) {
        val posixView = Files.getFileAttributeView(path, java.nio.file.attribute.PosixFileAttributeView::class.java)
            ?: return
        posixView.setPermissions(modeToPosixPermissions(mode))
    }

    private fun modeToPosixPermissions(mode: Int): Set<PosixFilePermission> {
        val perms = mutableSetOf<PosixFilePermission>()
        if ((mode and 0x100) != 0) perms.add(PosixFilePermission.OWNER_READ)
        if ((mode and 0x80) != 0) perms.add(PosixFilePermission.OWNER_WRITE)
        if ((mode and 0x40) != 0) perms.add(PosixFilePermission.OWNER_EXECUTE)
        if ((mode and 0x20) != 0) perms.add(PosixFilePermission.GROUP_READ)
        if ((mode and 0x10) != 0) perms.add(PosixFilePermission.GROUP_WRITE)
        if ((mode and 0x8) != 0) perms.add(PosixFilePermission.GROUP_EXECUTE)
        if ((mode and 0x4) != 0) perms.add(PosixFilePermission.OTHERS_READ)
        if ((mode and 0x2) != 0) perms.add(PosixFilePermission.OTHERS_WRITE)
        if ((mode and 0x1) != 0) perms.add(PosixFilePermission.OTHERS_EXECUTE)
        return perms
    }

    private fun posixPermissionsToMode(perms: Set<PosixFilePermission>): Int {
        var m = 0
        if (PosixFilePermission.OWNER_READ in perms) m = m or 0x100
        if (PosixFilePermission.OWNER_WRITE in perms) m = m or 0x80
        if (PosixFilePermission.OWNER_EXECUTE in perms) m = m or 0x40
        if (PosixFilePermission.GROUP_READ in perms) m = m or 0x20
        if (PosixFilePermission.GROUP_WRITE in perms) m = m or 0x10
        if (PosixFilePermission.GROUP_EXECUTE in perms) m = m or 0x8
        if (PosixFilePermission.OTHERS_READ in perms) m = m or 0x4
        if (PosixFilePermission.OTHERS_WRITE in perms) m = m or 0x2
        if (PosixFilePermission.OTHERS_EXECUTE in perms) m = m or 0x1
        return m
    }
}
