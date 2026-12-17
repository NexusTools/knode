package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlin.random.Random

/**
 * Built-in `node:fs` module implementation backed by native OS file-system APIs across
 * JVM, Android, Windows Win32, Linux POSIX, and Apple Darwin targets.
 */
actual object KNodeFs : KNodeFsModule {
    actual val promises: KNodeFsPromises
        get() = KNodeFsPromises

    override fun readFile(path: String): KNodePromise<KNodeBuffer> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { readFileSync(path) }

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { readTextFileSync(path, encoding) }

    override fun readFileSync(path: String): KNodeBuffer =
        KNodeBuffer.wrap(PlatformFs.readFileSync(path))

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        readFileSync(path).toString(encoding)

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { writeFileSync(path, data, mode) }

    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { writeTextFileSync(path, data, encoding, mode) }

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) {
        PlatformFs.writeFileSync(path, data.toByteArray(), mode)
    }

    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) {
        writeFileSync(path, KNodeBuffer.from(data, encoding), mode)
    }

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { appendFileSync(path, data) }

    override fun appendFileSync(path: String, data: KNodeBuffer) {
        PlatformFs.appendFileSync(path, data.toByteArray())
    }

    override fun existsSync(path: String): Boolean {
        return try {
            PlatformFs.accessSync(path, KNodeFsConstants.F_OK)
            true
        } catch (_: KNodeSystemException) {
            false
        }
    }

    override fun access(path: String, mode: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { accessSync(path, mode) }

    override fun accessSync(path: String, mode: Int) {
        PlatformFs.accessSync(path, mode)
    }

    override fun stat(path: String): KNodePromise<KNodeFsStats> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { statSync(path) }

    override fun statSync(path: String): KNodeFsStats =
        PlatformFs.statSync(path)

    override fun lstat(path: String): KNodePromise<KNodeFsStats> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { lstatSync(path) }

    override fun lstatSync(path: String): KNodeFsStats =
        PlatformFs.lstatSync(path)

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { mkdirSync(path, options) }

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? {
        if (!options.recursive) {
            PlatformFs.mkdirSync(path, options.mode)
            return null
        }
        val toCreate = mutableListOf<String>()
        var cursor: String? = path
        while (cursor != null && cursor.isNotEmpty()) {
            val st = try {
                PlatformFs.statSync(cursor)
            } catch (err: KNodeSystemException) {
                if (err.code == "ENOENT" || err.code == "ENOTDIR") null else throw err
            }
            if (st != null) {
                if (!st.isDirectory) {
                    throw KNodeSystemException("ENOTDIR", -20, "mkdir", path = cursor)
                }
                break
            }
            toCreate.add(cursor)
            val parent = PlatformFs.parentDirectory(cursor)
            if (parent == null || parent == cursor) break
            cursor = parent
        }
        if (toCreate.isEmpty()) return null
        var firstCreated: String? = null
        for (i in toCreate.size - 1 downTo 0) {
            val dir = toCreate[i]
            try {
                PlatformFs.mkdirSync(dir, options.mode)
                if (firstCreated == null) firstCreated = dir
            } catch (err: KNodeSystemException) {
                if (err.code == "EEXIST" && PlatformFs.statSync(dir).isDirectory) {
                    continue
                }
                throw err
            }
        }
        return firstCreated
    }

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { readdirSync(path, options) }

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> {
        val dirents = readdirWithFileTypesSync(path, options)
        val normRoot = normalizeSlash(path).trimEnd('/')
        return dirents.map { d ->
            val parent = normalizeSlash(d.parentPath).trimEnd('/')
            if (!options.recursive || parent == normRoot) {
                d.name
            } else if (parent.startsWith("$normRoot/")) {
                parent.substring(normRoot.length + 1) + "/" + d.name
            } else {
                d.name
            }
        }
    }

    override fun readdirWithFileTypes(
        path: String,
        options: KNodeFsReaddirOptions
    ): KNodePromise<List<KNodeFsDirent>> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { readdirWithFileTypesSync(path, options) }

    override fun readdirWithFileTypesSync(
        path: String,
        options: KNodeFsReaddirOptions
    ): List<KNodeFsDirent> {
        val direct = PlatformFs.readdirWithFileTypesSync(path)
        if (!options.recursive) return direct
        val result = mutableListOf<KNodeFsDirent>()
        val queue = ArrayDeque<Pair<String, List<KNodeFsDirent>>>()
        queue.addLast(path to direct)
        while (queue.isNotEmpty()) {
            val (dirPath, entries) = queue.removeFirst()
            for (entry in entries) {
                result.add(entry)
                if (entry.isDirectory && !entry.isSymbolicLink) {
                    val subPath = PlatformFs.joinPath(dirPath, entry.name)
                    queue.addLast(subPath to PlatformFs.readdirWithFileTypesSync(subPath))
                }
            }
        }
        return result
    }

    override fun unlink(path: String): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { unlinkSync(path) }

    override fun unlinkSync(path: String) {
        PlatformFs.unlinkSync(path)
    }

    override fun rmdir(path: String): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { rmdirSync(path) }

    override fun rmdirSync(path: String) {
        PlatformFs.rmdirSync(path)
    }

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { rmSync(path, options) }

    override fun rmSync(path: String, options: KNodeFsRmOptions) {
        var attempt = 0
        while (true) {
            try {
                rmInternalSync(path, options)
                return
            } catch (err: KNodeSystemException) {
                val transient = err.code == "EBUSY" || err.code == "ENOTEMPTY" || err.code == "EPERM"
                if (!transient || attempt >= options.maxRetries) {
                    throw err
                }
                attempt++
                PlatformFs.sleepMsSync(options.retryDelayMs.coerceAtLeast(1L))
            }
        }
    }

    private fun rmInternalSync(path: String, options: KNodeFsRmOptions) {
        val st = try {
            PlatformFs.lstatSync(path)
        } catch (err: KNodeSystemException) {
            if (options.force && err.code == "ENOENT") return
            throw err
        }
        if (st.isDirectory && !st.isSymbolicLink) {
            if (!options.recursive) {
                throw KNodeSystemException("EISDIR", -21, "rm", path = path, message = "EISDIR: is a directory, rm '$path'")
            }
            for (entry in PlatformFs.readdirWithFileTypesSync(path)) {
                val child = PlatformFs.joinPath(path, entry.name)
                rmInternalSync(child, options)
            }
            PlatformFs.rmdirSync(path)
        } else {
            PlatformFs.unlinkSync(path)
        }
    }

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { renameSync(oldPath, newPath) }

    override fun renameSync(oldPath: String, newPath: String) {
        PlatformFs.renameSync(oldPath, newPath)
    }

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { copyFileSync(src, dest, mode) }

    override fun copyFileSync(src: String, dest: String, mode: Int) {
        PlatformFs.copyFileSync(src, dest, (mode and KNodeFsConstants.COPYFILE_EXCL) != 0)
    }

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { symlinkSync(target, path, type) }

    override fun symlinkSync(target: String, path: String, type: String?) {
        PlatformFs.symlinkSync(target, path, type)
    }

    override fun readlink(path: String): KNodePromise<String> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { readlinkSync(path) }

    override fun readlinkSync(path: String): String =
        PlatformFs.readlinkSync(path)

    override fun realpath(path: String): KNodePromise<String> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { realpathSync(path) }

    override fun realpathSync(path: String): String =
        PlatformFs.realpathSync(path)

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { chmodSync(path, mode) }

    override fun chmodSync(path: String, mode: Int) {
        PlatformFs.chmodSync(path, mode)
    }

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { chownSync(path, uid, gid) }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        PlatformFs.chownSync(path, uid, gid)
    }

    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { truncateSync(path, length) }

    override fun truncateSync(path: String, length: Long) {
        PlatformFs.truncatePathSync(path, length.coerceAtLeast(0L))
    }

    override fun mkdtemp(prefix: String): KNodePromise<String> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) { mkdtempSync(prefix) }

    override fun mkdtempSync(prefix: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        repeat(64) {
            val suffix = buildString(6) {
                repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) }
            }
            val candidate = prefix + suffix
            if (PlatformFs.createTempDirectorySync(candidate)) {
                return candidate
            }
        }
        throw KNodeSystemException("EEXIST", -17, "mkdtemp", path = prefix, message = "Unable to allocate unique temp directory for prefix '$prefix'")
    }

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current()) {
            val fd = openSync(path, flags, mode)
            FsFileHandle(fd)
        }

    override fun openSync(path: String, flags: String, mode: Int): Int =
        PlatformFs.openSync(path, FsOpenFlags.parse(flags), mode)

    override fun closeSync(fd: Int) {
        PlatformFs.closeSync(fd)
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        validateBufferRange(buffer, offset, length)
        return PlatformFs.readSync(fd, buffer, offset, length, position)
    }

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        validateBufferRange(buffer, offset, length)
        return PlatformFs.writeSync(fd, buffer, offset, length, position)
    }

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable =
        FsReadStream(path, options)

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable =
        FsWriteStream(path, options)

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = FsWatcher(filename, options, listener)

    private fun validateBufferRange(buffer: KNodeBuffer, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || offset + length > buffer.length) {
            throw KNodeException(
                "Offset/length out of range: offset=$offset, length=$length, bufferLength=${buffer.length}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    private fun normalizeSlash(path: String): String = path.replace('\\', '/')
}
