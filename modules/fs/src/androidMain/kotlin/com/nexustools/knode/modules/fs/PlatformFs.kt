@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.modules.fs

import android.os.FileObserver
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.atomics.AtomicBoolean

internal actual object PlatformFs {
    private val defaultOsAdapter: AndroidFsOsAdapter by lazy { createDefaultAndroidFsOsAdapter() }
    internal var osAdapterOverride: AndroidFsOsAdapter? = null
    private val osAdapter: AndroidFsOsAdapter
        get() = osAdapterOverride ?: defaultOsAdapter

    private val nextFd by lazy { AtomicInteger(3) }
    private val openFiles by lazy { ConcurrentHashMap<Int, RandomAccessFile>() }

    actual fun readFileSync(path: String): ByteArray {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "open", path = path)
        if (f.isDirectory) throw KNodeSystemException("EISDIR", -21, "read", path = path)
        return try {
            FileInputStream(f).use { it.readBytes() }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("read", err, path)
        }
    }

    actual fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val f = File(path)
        try {
            FileOutputStream(f, false).use { it.write(data) }
            osAdapter.chmodBestEffort(path, mode)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("write", err, path)
        }
    }

    actual fun appendFileSync(path: String, data: ByteArray) {
        try {
            FileOutputStream(File(path), true).use { it.write(data) }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("append", err, path)
        }
    }

    actual fun accessSync(path: String, mode: Int) {
        osAdapter.access(path, mode)
    }

    actual fun statSync(path: String): KNodeFsStats = osAdapter.stat(path)

    actual fun lstatSync(path: String): KNodeFsStats = osAdapter.lstat(path)

    actual fun mkdirSync(path: String, mode: Int) {
        osAdapter.mkdir(path, mode)
    }

    actual fun createTempDirectorySync(candidatePath: String): Boolean {
        val f = File(candidatePath)
        if (f.exists()) return false
        return f.mkdir()
    }

    actual fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> {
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

    actual fun unlinkSync(path: String) {
        osAdapter.unlink(path)
    }

    actual fun rmdirSync(path: String) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "rmdir", path = path)
        if (!f.isDirectory) throw KNodeSystemException("ENOTDIR", -20, "rmdir", path = path)
        if (!f.delete()) throw KNodeSystemException("ENOTEMPTY", -39, "rmdir", path = path)
    }

    actual fun renameSync(oldPath: String, newPath: String) {
        osAdapter.rename(oldPath, newPath)
    }

    actual fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        val srcFile = File(src)
        val destFile = File(dest)
        if (!srcFile.exists()) throw KNodeSystemException("ENOENT", -2, "copyfile", path = src)
        if (exclusive) {
            val created = try {
                destFile.createNewFile()
            } catch (err: IOException) {
                throw JvmCommonFsSupport.mapIoException("copyfile", err, src, dest)
            }
            if (!created) throw KNodeSystemException("EEXIST", -17, "copyfile", path = dest)
        }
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

    actual fun symlinkSync(target: String, path: String, type: String?) {
        osAdapter.symlink(target, path)
    }

    actual fun readlinkSync(path: String): String = osAdapter.readlink(path)

    actual fun realpathSync(path: String): String {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "realpath", path = path)
        return try {
            f.canonicalPath
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("realpath", err, path)
        }
    }

    actual fun chmodSync(path: String, mode: Int) {
        osAdapter.chmod(path, mode)
    }

    actual fun chownSync(path: String, uid: Int, gid: Int) {
        osAdapter.chown(path, uid, gid)
    }

    actual fun truncatePathSync(path: String, length: Long) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "truncate", path = path)
        try {
            RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(length.coerceAtLeast(0L))
            }
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("truncate", err, path)
        }
    }

    actual fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
        val f = File(path)
        if (flags.exclusive) {
            val created = try {
                f.createNewFile()
            } catch (err: IOException) {
                throw JvmCommonFsSupport.mapIoException("open", err, path)
            }
            if (!created) {
                throw KNodeSystemException("EEXIST", -17, "open", path = path)
            }
        } else if (!flags.create && !f.exists()) {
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

    actual fun closeSync(fd: Int) {
        val raf = openFiles.remove(fd)
            ?: throw KNodeSystemException("EBADF", -9, "close", message = "Bad file descriptor: $fd")
        try {
            raf.close()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("close", err)
        }
    }

    actual fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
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

    actual fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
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

    actual fun statFdSync(fd: Int): KNodeFsStats {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "fstat", message = "Bad file descriptor: $fd")
        val size = try {
            raf.length()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("fstat", err)
        }
        return KNodeFsStats(isFile = true, isDirectory = false, size = size, mode = 0x81A4)
    }

    actual fun truncateFdSync(fd: Int, length: Long) {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "ftruncate", message = "Bad file descriptor: $fd")
        try {
            raf.setLength(length.coerceAtLeast(0L))
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("ftruncate", err)
        }
    }

    actual fun syncFdSync(fd: Int, dataOnly: Boolean) {
        val raf = openFiles[fd] ?: throw KNodeSystemException("EBADF", -9, "fsync", message = "Bad file descriptor: $fd")
        try {
            raf.channel.force(!dataOnly)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException(if (dataOnly) "fdatasync" else "fsync", err)
        }
    }

    @Suppress("DEPRECATION")
    actual fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val target = File(filename)
        if (!target.exists()) throw KNodeSystemException("ENOENT", -2, "watch", path = filename)
        val mask = FileObserver.MODIFY or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.DELETE_SELF or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        val closed = AtomicBoolean(false)
        val observers = ConcurrentHashMap<String, FileObserver>()
        val isDir = target.isDirectory
        val rootPrefix = target.absolutePath.trimEnd('/') + "/"

        fun relativeWatchName(dir: File, childPath: String?): String {
            if (!isDir) return target.name
            val dirAbs = dir.absolutePath.trimEnd('/')
            val relDir = if (dirAbs.startsWith(rootPrefix)) dirAbs.substring(rootPrefix.length) else ""
            return when {
                childPath.isNullOrEmpty() -> relDir.ifEmpty { target.name }
                relDir.isEmpty() -> childPath
                else -> "$relDir/$childPath"
            }
        }

        fun registerTree(startDir: File) {
            val queue = ArrayDeque<File>()
            queue.addLast(startDir)
            while (queue.isNotEmpty() && !closed.load()) {
                val dir = queue.removeFirst()
                val key = dir.absolutePath
                if (observers.containsKey(key)) continue
                val observer = object : FileObserver(key, mask) {
                    override fun onEvent(event: Int, path: String?) {
                        if (closed.load()) return
                        val evType = if ((event and FileObserver.MODIFY) != 0 || (event and FileObserver.CLOSE_WRITE) != 0) {
                            "change"
                        } else {
                            "rename"
                        }
                        onEvent(KNodeFsWatchEvent(eventType = evType, filename = relativeWatchName(dir, path)))
                        if (isDir && options.recursive && path != null) {
                            val child = File(dir, path)
                            if ((event and (FileObserver.CREATE or FileObserver.MOVED_TO)) != 0 && child.isDirectory) {
                                val st = try {
                                    lstatSync(child.absolutePath)
                                } catch (_: KNodeSystemException) {
                                    null
                                }
                                if (st != null && !st.isSymbolicLink) {
                                    registerTree(child)
                                }
                            } else if ((event and (FileObserver.DELETE or FileObserver.MOVED_FROM)) != 0) {
                                observers.remove(child.absolutePath)?.stopWatching()
                            }
                        }
                    }
                }
                val prev = observers.putIfAbsent(key, observer)
                if (prev == null) {
                    if (closed.load()) {
                        observers.remove(key)
                    } else {
                        observer.startWatching()
                    }
                }
                if (isDir && options.recursive) {
                    val children = dir.listFiles() ?: continue
                    for (child in children) {
                        if (child.isDirectory) {
                            val st = try {
                                lstatSync(child.absolutePath)
                            } catch (_: KNodeSystemException) {
                                null
                            }
                            if (st != null && !st.isSymbolicLink) {
                                queue.addLast(child)
                            }
                        }
                    }
                }
            }
        }

        registerTree(target)
        return object : FsWatchSession {
            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                val snapshot = observers.values.toList()
                observers.clear()
                for (obs in snapshot) {
                    obs.stopWatching()
                }
            }
        }
    }

    actual fun sleepMsSync(ms: Long) {
        Thread.sleep(ms)
    }

    actual fun joinPath(parent: String, child: String): String = JvmCommonFsSupport.joinPath(parent, child)

    actual fun parentDirectory(path: String): String? = JvmCommonFsSupport.parentDirectory(path)
}
