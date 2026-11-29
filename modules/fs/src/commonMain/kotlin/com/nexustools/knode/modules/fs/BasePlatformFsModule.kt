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
import kotlin.random.Random

internal class BasePlatformFsModule(
    internal val backend: FsPlatformBackend
) : KNodeFsModule {
    override fun readFile(path: String): KNodePromise<KNodeBuffer> =
        backend.submitAsync { readFileSync(path) }

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        backend.submitAsync { readTextFileSync(path, encoding) }

    override fun readFileSync(path: String): KNodeBuffer =
        KNodeBuffer.wrap(backend.readFileSync(path))

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        readFileSync(path).toString(encoding)

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        backend.submitAsync { writeFileSync(path, data, mode) }

    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> =
        backend.submitAsync { writeTextFileSync(path, data, encoding, mode) }

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) {
        backend.writeFileSync(path, data.toByteArray(), mode)
    }

    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) {
        writeFileSync(path, KNodeBuffer.from(data, encoding), mode)
    }

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        backend.submitAsync { appendFileSync(path, data) }

    override fun appendFileSync(path: String, data: KNodeBuffer) {
        backend.appendFileSync(path, data.toByteArray())
    }

    override fun existsSync(path: String): Boolean {
        return try {
            backend.accessSync(path, KNodeFsConstants.F_OK)
            true
        } catch (err: KNodeSystemException) {
            if (err.code == "ENOENT" || err.code == "ENOTDIR") {
                false
            } else {
                false
            }
        }
    }

    override fun access(path: String, mode: Int): KNodePromise<Unit> =
        backend.submitAsync { accessSync(path, mode) }

    override fun accessSync(path: String, mode: Int) {
        backend.accessSync(path, mode)
    }

    override fun stat(path: String): KNodePromise<KNodeFsStats> =
        backend.submitAsync { statSync(path) }

    override fun statSync(path: String): KNodeFsStats =
        backend.statSync(path)

    override fun lstat(path: String): KNodePromise<KNodeFsStats> =
        backend.submitAsync { lstatSync(path) }

    override fun lstatSync(path: String): KNodeFsStats =
        backend.lstatSync(path)

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        backend.submitAsync { mkdirSync(path, options) }

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? {
        if (!options.recursive) {
            backend.mkdirSync(path, options.mode)
            return null
        }
        val toCreate = mutableListOf<String>()
        var cursor: String? = path
        while (cursor != null && cursor.isNotEmpty()) {
            val st = try {
                backend.statSync(cursor)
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
            val parent = backend.parentDirectory(cursor)
            if (parent == null || parent == cursor) break
            cursor = parent
        }
        if (toCreate.isEmpty()) return null
        var firstCreated: String? = null
        for (i in toCreate.size - 1 downTo 0) {
            val dir = toCreate[i]
            try {
                backend.mkdirSync(dir, options.mode)
                if (firstCreated == null) firstCreated = dir
            } catch (err: KNodeSystemException) {
                if (err.code == "EEXIST" && backend.statSync(dir).isDirectory) {
                    continue
                }
                throw err
            }
        }
        return firstCreated
    }

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        backend.submitAsync { readdirSync(path, options) }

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
        backend.submitAsync { readdirWithFileTypesSync(path, options) }

    override fun readdirWithFileTypesSync(
        path: String,
        options: KNodeFsReaddirOptions
    ): List<KNodeFsDirent> {
        val direct = backend.readdirWithFileTypesSync(path)
        if (!options.recursive) return direct
        val result = mutableListOf<KNodeFsDirent>()
        val queue = ArrayDeque<Pair<String, List<KNodeFsDirent>>>()
        queue.addLast(path to direct)
        while (queue.isNotEmpty()) {
            val (dirPath, entries) = queue.removeFirst()
            for (entry in entries) {
                result.add(entry)
                if (entry.isDirectory && !entry.isSymbolicLink) {
                    val subPath = backend.joinPath(dirPath, entry.name)
                    queue.addLast(subPath to backend.readdirWithFileTypesSync(subPath))
                }
            }
        }
        return result
    }

    override fun unlink(path: String): KNodePromise<Unit> =
        backend.submitAsync { unlinkSync(path) }

    override fun unlinkSync(path: String) {
        backend.unlinkSync(path)
    }

    override fun rmdir(path: String): KNodePromise<Unit> =
        backend.submitAsync { rmdirSync(path) }

    override fun rmdirSync(path: String) {
        backend.rmdirSync(path)
    }

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        backend.submitAsync { rmSync(path, options) }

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
                backend.sleepMsSync(options.retryDelayMs.coerceAtLeast(1L))
            }
        }
    }

    private fun rmInternalSync(path: String, options: KNodeFsRmOptions) {
        val st = try {
            backend.lstatSync(path)
        } catch (err: KNodeSystemException) {
            if (options.force && err.code == "ENOENT") return
            throw err
        }
        if (st.isDirectory && !st.isSymbolicLink) {
            if (!options.recursive) {
                throw KNodeSystemException("EISDIR", -21, "rm", path = path, message = "EISDIR: is a directory, rm '$path'")
            }
            for (entry in backend.readdirWithFileTypesSync(path)) {
                val child = backend.joinPath(path, entry.name)
                rmInternalSync(child, options)
            }
            backend.rmdirSync(path)
        } else {
            backend.unlinkSync(path)
        }
    }

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        backend.submitAsync { renameSync(oldPath, newPath) }

    override fun renameSync(oldPath: String, newPath: String) {
        backend.renameSync(oldPath, newPath)
    }

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        backend.submitAsync { copyFileSync(src, dest, mode) }

    override fun copyFileSync(src: String, dest: String, mode: Int) {
        backend.copyFileSync(src, dest, (mode and KNodeFsConstants.COPYFILE_EXCL) != 0)
    }

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        backend.submitAsync { symlinkSync(target, path, type) }

    override fun symlinkSync(target: String, path: String, type: String?) {
        backend.symlinkSync(target, path, type)
    }

    override fun readlink(path: String): KNodePromise<String> =
        backend.submitAsync { readlinkSync(path) }

    override fun readlinkSync(path: String): String =
        backend.readlinkSync(path)

    override fun realpath(path: String): KNodePromise<String> =
        backend.submitAsync { realpathSync(path) }

    override fun realpathSync(path: String): String =
        backend.realpathSync(path)

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> =
        backend.submitAsync { chmodSync(path, mode) }

    override fun chmodSync(path: String, mode: Int) {
        backend.chmodSync(path, mode)
    }

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        backend.submitAsync { chownSync(path, uid, gid) }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        backend.chownSync(path, uid, gid)
    }

    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        backend.submitAsync { truncateSync(path, length) }

    override fun truncateSync(path: String, length: Long) {
        backend.truncatePathSync(path, length.coerceAtLeast(0L))
    }

    override fun mkdtemp(prefix: String): KNodePromise<String> =
        backend.submitAsync { mkdtempSync(prefix) }

    override fun mkdtempSync(prefix: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        repeat(64) {
            val suffix = buildString(6) {
                repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) }
            }
            val candidate = prefix + suffix
            if (backend.createTempDirectorySync(candidate)) {
                return candidate
            }
        }
        throw KNodeSystemException("EEXIST", -17, "mkdtemp", path = prefix, message = "Unable to allocate unique temp directory for prefix '$prefix'")
    }

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        backend.submitAsync {
            val fd = openSync(path, flags, mode)
            FsFileHandle(backend, fd)
        }

    override fun openSync(path: String, flags: String, mode: Int): Int =
        backend.openSync(path, FsOpenFlags.parse(flags), mode)

    override fun closeSync(fd: Int) {
        backend.closeSync(fd)
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        validateBufferRange(buffer, offset, length)
        return backend.readSync(fd, buffer, offset, length, position)
    }

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        validateBufferRange(buffer, offset, length)
        return backend.writeSync(fd, buffer, offset, length, position)
    }

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable =
        FsReadStream(backend, path, options)

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable =
        FsWriteStream(backend, path, options)

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = FsWatcher(backend, filename, options, listener)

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
