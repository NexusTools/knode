package com.nexustools.knode.modules.fs

import android.os.FileObserver
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.promise.KNodePromise
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class AndroidFsBackend : FsPlatformBackend {
    private val nextFd = AtomicInteger(3)
    private val openFiles = ConcurrentHashMap<Int, RandomAccessFile>()

    private val isRobolectricHost: Boolean by lazy {
        val fp = try {
            android.os.Build.FINGERPRINT?.equals("robolectric", ignoreCase = true) == true
        } catch (_: Throwable) {
            false
        }
        if (fp) return@lazy true
        try {
            Class.forName("org.robolectric.RuntimeEnvironment")
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun readFileSync(path: String): ByteArray {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "open", path = path)
        if (f.isDirectory) throw KNodeSystemException("EISDIR", -21, "read", path = path)
        return try {
            FileInputStream(f).use { it.readBytes() }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("read", err, path)
        }
    }

    override fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val f = File(path)
        try {
            FileOutputStream(f, false).use { it.write(data) }
            try {
                Os.chmod(path, mode)
            } catch (_: ErrnoException) {
                // Non-fatal on mocked/restricted filesystems
            } catch (_: RuntimeException) {
                // Host unit test android.system.Os stub
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("write", err, path)
        }
    }

    override fun appendFileSync(path: String, data: ByteArray) {
        try {
            FileOutputStream(File(path), true).use { it.write(data) }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("append", err, path)
        }
    }

    override fun accessSync(path: String, mode: Int) {
        if (!isRobolectricHost) {
            try {
                val osMode = when {
                    mode == KNodeFsConstants.F_OK -> OsConstants.F_OK
                    else -> {
                        var m = 0
                        if ((mode and KNodeFsConstants.R_OK) != 0) m = m or OsConstants.R_OK
                        if ((mode and KNodeFsConstants.W_OK) != 0) m = m or OsConstants.W_OK
                        if ((mode and KNodeFsConstants.X_OK) != 0) m = m or OsConstants.X_OK
                        m
                    }
                }
                if (!Os.access(path, osMode)) {
                    throw KNodeSystemException("EACCES", -13, "access", path = path)
                }
                return
            } catch (err: ErrnoException) {
                throw mapErrnoException("access", err, path)
            } catch (err: RuntimeException) {
                if (err.message?.contains("not mocked") != true) throw err
            }
        }
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "access", path = path)
        if ((mode and KNodeFsConstants.R_OK) != 0 && !f.canRead()) throw KNodeSystemException("EACCES", -13, "access", path = path)
        if ((mode and KNodeFsConstants.W_OK) != 0 && !f.canWrite()) throw KNodeSystemException("EACCES", -13, "access", path = path)
        if ((mode and KNodeFsConstants.X_OK) != 0 && !f.canExecute()) throw KNodeSystemException("EACCES", -13, "access", path = path)
    }

    override fun statSync(path: String): KNodeFsStats {
        return try {
            fromStructStat(Os.stat(path))
        } catch (err: ErrnoException) {
            throw mapErrnoException("stat", err, path)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
            fallbackStat(File(path))
        }
    }

    override fun lstatSync(path: String): KNodeFsStats {
        return try {
            fromStructStat(Os.lstat(path))
        } catch (err: ErrnoException) {
            throw mapErrnoException("lstat", err, path)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
            fallbackStat(File(path))
        }
    }

    override fun mkdirSync(path: String, mode: Int) {
        try {
            Os.mkdir(path, mode)
            return
        } catch (err: ErrnoException) {
            throw mapErrnoException("mkdir", err, path)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
        }
        val f = File(path)
        if (f.exists()) throw KNodeSystemException("EEXIST", -17, "mkdir", path = path)
        if (!f.mkdir()) throw KNodeSystemException("ENOENT", -2, "mkdir", path = path)
    }

    override fun createTempDirectorySync(candidatePath: String): Boolean {
        val f = File(candidatePath)
        if (f.exists()) return false
        return f.mkdir()
    }

    override fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> {
        val dir = File(path)
        if (!dir.exists()) throw KNodeSystemException("ENOENT", -2, "scandir", path = path)
        if (!dir.isDirectory) throw KNodeSystemException("ENOTDIR", -20, "scandir", path = path)
        val children = dir.listFiles() ?: throw KNodeSystemException("EACCES", -13, "scandir", path = path)
        return children.map { child ->
            val st = lstatSync(child.absolutePath)
            KNodeFsDirent(
                name = child.name,
                parentPath = path,
                isFile = st.isFile,
                isDirectory = st.isDirectory,
                isSymbolicLink = st.isSymbolicLink
            )
        }
    }

    override fun unlinkSync(path: String) {
        try {
            val st = Os.lstat(path)
            if (OsConstants.S_ISDIR(st.st_mode)) {
                throw KNodeSystemException("EPERM", -1, "unlink", path = path)
            }
            Os.remove(path)
            return
        } catch (err: ErrnoException) {
            throw mapErrnoException("unlink", err, path)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
        }
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "unlink", path = path)
        if (!f.delete()) throw KNodeSystemException("EIO", -5, "unlink", path = path)
    }

    override fun rmdirSync(path: String) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "rmdir", path = path)
        if (!f.isDirectory) throw KNodeSystemException("ENOTDIR", -20, "rmdir", path = path)
        if (!f.delete()) throw KNodeSystemException("ENOTEMPTY", -39, "rmdir", path = path)
    }

    override fun renameSync(oldPath: String, newPath: String) {
        try {
            Os.rename(oldPath, newPath)
            return
        } catch (err: ErrnoException) {
            throw mapErrnoException("rename", err, oldPath)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
        }
        val src = File(oldPath)
        if (!src.exists()) throw KNodeSystemException("ENOENT", -2, "rename", path = oldPath)
        if (!src.renameTo(File(newPath))) throw KNodeSystemException("EIO", -5, "rename", path = oldPath)
    }

    override fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        val srcFile = File(src)
        val destFile = File(dest)
        if (!srcFile.exists()) throw KNodeSystemException("ENOENT", -2, "copyfile", path = src)
        if (exclusive && destFile.exists()) throw KNodeSystemException("EEXIST", -17, "copyfile", path = dest)
        try {
            FileInputStream(srcFile).use { input ->
                FileOutputStream(destFile, false).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("copyfile", err, src, dest)
        }
    }

    override fun symlinkSync(target: String, path: String, type: String?) {
        try {
            Os.symlink(target, path)
        } catch (err: ErrnoException) {
            throw mapErrnoException("symlink", err, path)
        }
    }

    override fun readlinkSync(path: String): String = try {
        Os.readlink(path)
    } catch (err: ErrnoException) {
        throw mapErrnoException("readlink", err, path)
    }

    override fun realpathSync(path: String): String {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "realpath", path = path)
        return try {
            f.canonicalPath
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("realpath", err, path)
        }
    }

    override fun chmodSync(path: String, mode: Int) {
        try {
            Os.chmod(path, mode)
            return
        } catch (err: ErrnoException) {
            throw mapErrnoException("chmod", err, path)
        } catch (err: RuntimeException) {
            if (err.message?.contains("not mocked") != true) throw err
        }
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "chmod", path = path)
        f.setWritable((mode and 0x80) != 0)
        f.setReadable((mode and 0x100) != 0)
        f.setExecutable((mode and 0x40) != 0)
    }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        try {
            Os.chown(path, uid, gid)
        } catch (err: ErrnoException) {
            throw mapErrnoException("chown", err, path)
        }
    }

    override fun truncatePathSync(path: String, length: Long) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "truncate", path = path)
        try {
            RandomAccessFile(f, "rw").use { raf ->
                raf.channel.truncate(length.coerceAtLeast(0L))
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("truncate", err, path)
        }
    }

    override fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
        val f = File(path)
        if (flags.exclusive && f.exists()) {
            throw KNodeSystemException("EEXIST", -17, "open", path = path)
        }
        if (!flags.create && !f.exists()) {
            throw KNodeSystemException("ENOENT", -2, "open", path = path)
        }
        val modeStr = if (flags.write || flags.append || flags.create) "rw" else "r"
        val raf = try {
            RandomAccessFile(f, modeStr)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("open", err, path)
        }
        try {
            if (flags.truncate) {
                raf.setLength(0L)
            } else if (flags.append) {
                raf.seek(raf.length())
            }
        } catch (err: IOException) {
            raf.close()
            throw JvmCommonFsSupport.mapIoException("open", err, path)
        }
        val fd = nextFd.getAndIncrement()
        openFiles[fd] = raf
        return fd
    }

    override fun closeSync(fd: Int) {
        val raf = openFiles.remove(fd)
            ?: throw KNodeSystemException("EBADF", -9, "close", message = "Bad file descriptor: $fd")
        try {
            raf.close()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("close", err)
        }
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "read", message = "Bad file descriptor: $fd")
        if (length == 0) return 0
        return try {
            val ch = raf.channel
            val nio = ByteBuffer.wrap(buffer.backing, buffer.byteOffset + offset, length).slice()
            val n = if (position != null) ch.read(nio, position) else ch.read(nio)
            if (n < 0) 0 else n
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("read", err)
        }
    }

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "write", message = "Bad file descriptor: $fd")
        if (length == 0) return 0
        return try {
            val ch = raf.channel
            val nio = ByteBuffer.wrap(buffer.backing, buffer.byteOffset + offset, length).slice()
            var written = 0
            var pos = position
            while (nio.hasRemaining()) {
                val step = if (pos != null) {
                    val s = ch.write(nio, pos)
                    pos += s.toLong()
                    s
                } else {
                    ch.write(nio)
                }
                if (step <= 0) break
                written += step
            }
            written
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("write", err)
        }
    }

    override fun statFdSync(fd: Int): KNodeFsStats {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "fstat", message = "Bad file descriptor: $fd")
        val size = try {
            raf.length()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("fstat", err)
        }
        return KNodeFsStats(isFile = true, isDirectory = false, size = size, mode = 0x81A4)
    }

    override fun truncateFdSync(fd: Int, length: Long) {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "ftruncate", message = "Bad file descriptor: $fd")
        try {
            raf.setLength(length.coerceAtLeast(0L))
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("ftruncate", err)
        }
    }

    override fun syncFdSync(fd: Int, dataOnly: Boolean) {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "fsync", message = "Bad file descriptor: $fd")
        try {
            raf.channel.force(!dataOnly)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException(if (dataOnly) "fdatasync" else "fsync", err)
        }
    }

    @Suppress("DEPRECATION")
    override fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val target = File(filename)
        if (!target.exists()) throw KNodeSystemException("ENOENT", -2, "watch", path = filename)
        val mask = FileObserver.MODIFY or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        val observer = object : FileObserver(filename, mask) {
            override fun onEvent(event: Int, path: String?) {
                val evType = if ((event and FileObserver.MODIFY) != 0 || (event and FileObserver.CLOSE_WRITE) != 0) {
                    "change"
                } else {
                    "rename"
                }
                onEvent(KNodeFsWatchEvent(eventType = evType, filename = path ?: target.name))
            }
        }
        observer.startWatching()
        return object : FsWatchSession {
            override fun close() {
                observer.stopWatching()
            }
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> = JvmCommonFsSupport.submitAsync(work)

    override fun sleepMsSync(ms: Long) {
        Thread.sleep(ms)
    }

    override fun joinPath(parent: String, child: String): String = JvmCommonFsSupport.joinPath(parent, child)

    override fun parentDirectory(path: String): String? = JvmCommonFsSupport.parentDirectory(path)

    private fun fromStructStat(st: StructStat): KNodeFsStats {
        val m = st.st_mode
        return KNodeFsStats(
            isFile = OsConstants.S_ISREG(m),
            isDirectory = OsConstants.S_ISDIR(m),
            isSymbolicLink = OsConstants.S_ISLNK(m),
            isBlockDevice = OsConstants.S_ISBLK(m),
            isCharacterDevice = OsConstants.S_ISCHR(m),
            isFifo = OsConstants.S_ISFIFO(m),
            isSocket = OsConstants.S_ISSOCK(m),
            dev = st.st_dev,
            mode = m,
            nlink = st.st_nlink,
            uid = st.st_uid,
            gid = st.st_gid,
            rdev = st.st_rdev,
            size = st.st_size,
            blksize = st.st_blksize,
            blocks = st.st_blocks,
            atimeMs = st.st_atime * 1000.0,
            mtimeMs = st.st_mtime * 1000.0,
            ctimeMs = st.st_ctime * 1000.0,
            birthtimeMs = st.st_ctime * 1000.0
        )
    }

    private fun fallbackStat(f: File): KNodeFsStats {
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "stat", path = f.path)
        val typeBits = if (f.isDirectory) 0x4000 else 0x8000
        var perm = 0
        if (f.canRead()) perm = perm or 0x124
        if (f.canWrite()) perm = perm or 0x92
        if (f.canExecute() || f.isDirectory) perm = perm or 0x49
        val mtime = f.lastModified().toDouble()
        return KNodeFsStats(
            isFile = f.isFile,
            isDirectory = f.isDirectory,
            mode = typeBits or perm,
            size = if (f.isFile) f.length() else 0L,
            atimeMs = mtime,
            mtimeMs = mtime,
            ctimeMs = mtime,
            birthtimeMs = mtime
        )
    }

    private fun mapErrnoException(syscall: String, err: ErrnoException, path: String): KNodeSystemException {
        val code = when (err.errno) {
            OsConstants.ENOENT -> "ENOENT"
            OsConstants.EEXIST -> "EEXIST"
            OsConstants.EACCES -> "EACCES"
            OsConstants.EPERM -> "EPERM"
            OsConstants.ENOTDIR -> "ENOTDIR"
            OsConstants.EISDIR -> "EISDIR"
            OsConstants.EINVAL -> "EINVAL"
            else -> "POSIX_${err.errno}"
        }
        return KNodeSystemException(
            code = code,
            errno = -err.errno,
            syscall = syscall,
            path = path,
            message = err.message ?: "$syscall failed ($code)",
            cause = err
        )
    }
}
