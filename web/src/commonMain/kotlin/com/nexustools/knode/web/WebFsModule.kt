@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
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
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 OPFS (`navigator.storage.getDirectory()`) and File System Access API
 * (`showOpenFilePicker` / `showSaveFilePicker` / `showDirectoryPicker`) implementation
 * for `node:fs`, failing honestly with [KNodeUnsupportedCapabilityException] on symlinks,
 * ownership/permissions, and synchronous main-thread FS calls.
 */
class WebFsModule : KNodeFsModule {
    private val pathHelper = WebPathModule()
    private var nextVirtualFd = 10

    override val constants: KNodeFsConstants
        get() = KNodeFsConstants

    fun showOpenFilePicker(multiple: Boolean = false): KNodePromise<List<KNodeFsFileHandle>> =
        WebPlatformBridge.showOpenFilePicker(multiple).then { handles ->
            handles.map { OpfsFileHandle(nextVirtualFd++, it) }
        }

    fun showSaveFilePicker(suggestedName: String? = null): KNodePromise<KNodeFsFileHandle> =
        WebPlatformBridge.showSaveFilePicker(suggestedName).then { handle ->
            OpfsFileHandle(nextVirtualFd++, handle)
        }

    fun showDirectoryPicker(): KNodePromise<List<KNodeFsDirent>> =
        WebPlatformBridge.showDirectoryPicker().thenCompose { dirHandle ->
            collectDirectoryDirents(dirHandle, parentPath = "/", recursive = false)
        }

    override fun readFile(path: String): KNodePromise<KNodeBuffer> =
        resolveFileHandle(path, create = false).thenCompose { handle ->
            readFileHandleBytes(handle, path)
        }

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        readFile(path).then { it.toString(encoding) }

    override fun readFileSync(path: String): KNodeBuffer = syncUnsupported("readFileSync")

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        syncUnsupported("readTextFileSync")

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        resolveFileHandle(path, create = true).thenCompose { handle ->
            writeFileHandleBytes(handle, data, path, keepExistingData = false, seekOffset = null)
        }

    override fun writeTextFile(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding,
        mode: Int
    ): KNodePromise<Unit> = writeFile(path, KNodeBuffer.from(data, encoding), mode)

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) = syncUnsupported("writeFileSync")

    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) =
        syncUnsupported("writeTextFileSync")

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        resolveFileHandle(path, create = true).thenCompose { handle ->
            val fp = WebPlatformBridge.call0(handle, "getFile")!!
            WebPromiseBridge.fromJsPromise(fp, "appendFile", path) { it!! }.thenCompose { file ->
                val size = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(file, "size"))?.toLong() ?: 0L
                writeFileHandleBytes(handle, data, path, keepExistingData = true, seekOffset = size)
            }
        }

    override fun appendFileSync(path: String, data: KNodeBuffer) = syncUnsupported("appendFileSync")

    override fun existsSync(path: String): Boolean = syncUnsupported("existsSync")

    override fun access(path: String, mode: Int): KNodePromise<Unit> =
        stat(path).then { Unit }

    override fun accessSync(path: String, mode: Int) = syncUnsupported("accessSync")

    override fun stat(path: String): KNodePromise<KNodeFsStats> {
        val segments = splitPath(path)
        if (segments.isEmpty()) {
            return WebPlatformBridge.opfsGetRootDirectory().then {
                KNodeFsStats(isFile = false, isDirectory = true)
            }
        }
        return resolveParentDir(segments, createParents = false, syscall = "stat", fullPath = path).thenCompose { (parent, name) ->
            val fp = WebPlatformBridge.call1(parent, "getFileHandle", WebPlatformBridge.fromString(name))!!
            WebPromiseBridge.fromJsPromise(fp, "stat", path) { it!! }.thenCompose { fileHandle ->
                val getFileP = WebPlatformBridge.call0(fileHandle, "getFile")!!
                WebPromiseBridge.fromJsPromise(getFileP, "stat", path) { fileObj ->
                    val f = fileObj!!
                    val size = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(f, "size"))?.toLong() ?: 0L
                    val mtime = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(f, "lastModified")) ?: 0.0
                    KNodeFsStats(
                        isFile = true,
                        isDirectory = false,
                        size = size,
                        atimeMs = mtime,
                        mtimeMs = mtime,
                        ctimeMs = mtime,
                        birthtimeMs = mtime
                    )
                }
            }.catchCompose {
                val dp = WebPlatformBridge.call1(parent, "getDirectoryHandle", WebPlatformBridge.fromString(name))!!
                WebPromiseBridge.fromJsPromise(dp, "stat", path) {
                    KNodeFsStats(isFile = false, isDirectory = true)
                }
            }
        }
    }

    override fun statSync(path: String): KNodeFsStats = syncUnsupported("statSync")

    override fun lstat(path: String): KNodePromise<KNodeFsStats> = stat(path)

    override fun lstatSync(path: String): KNodeFsStats = syncUnsupported("lstatSync")

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> {
        val segments = splitPath(path)
        if (segments.isEmpty()) return KNodePromise.resolve(null)
        return WebPlatformBridge.opfsGetRootDirectory().thenCompose { root ->
            if (options.recursive) {
                mkdirRecursiveStep(root, segments, index = 0, builtPath = "", firstCreated = null)
            } else {
                resolveDirChain(root, segments.dropLast(1), createParents = false, index = 0, fullPath = path).thenCompose { parent ->
                    val name = segments.last()
                    val existing = WebPlatformBridge.call1(parent, "getDirectoryHandle", WebPlatformBridge.fromString(name))!!
                    WebPromiseBridge.fromJsPromise(existing, "mkdir", path) { it }.thenCompose(
                        onFulfilled = {
                            KNodePromise.reject<String?>(KNodeSystemException("EEXIST", -17, "mkdir", path = path))
                        },
                        onRejected = {
                            val opts = WebPlatformBridge.newObject()
                            WebPlatformBridge.setProp(opts, "create", WebPlatformBridge.fromBoolean(true))
                            val cp = WebPlatformBridge.call2(parent, "getDirectoryHandle", WebPlatformBridge.fromString(name), opts)!!
                            WebPromiseBridge.fromJsPromise(cp, "mkdir", path) {
                                "/" + segments.joinToString("/")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? = syncUnsupported("mkdirSync")

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        readdirWithFileTypes(path, options).then { dirents ->
            val base = "/" + splitPath(path).joinToString("/")
            dirents.map { entry ->
                if (!options.recursive || entry.parentPath == base) {
                    entry.name
                } else {
                    val relParent = entry.parentPath.removePrefix(base).trimStart('/')
                    if (relParent.isEmpty()) entry.name else "$relParent/${entry.name}"
                }
            }
        }

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> = syncUnsupported("readdirSync")

    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> {
        val segments = splitPath(path)
        val normBase = "/" + segments.joinToString("/")
        return resolveDirectoryHandle(segments, createParents = false, syscall = "readdir", fullPath = path).thenCompose { dir ->
            collectDirectoryDirents(dir, normBase, options.recursive)
        }
    }

    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> =
        syncUnsupported("readdirWithFileTypesSync")

    override fun unlink(path: String): KNodePromise<Unit> {
        val segments = splitPath(path)
        if (segments.isEmpty()) {
            return KNodePromise.reject(KNodeSystemException("EISDIR", -21, "unlink", path = path))
        }
        return resolveParentDir(segments, createParents = false, syscall = "unlink", fullPath = path).thenCompose { (parent, name) ->
            val p = WebPlatformBridge.call1(parent, "removeEntry", WebPlatformBridge.fromString(name))!!
            WebPromiseBridge.fromJsPromise(p, "unlink", path) { Unit }
        }
    }

    override fun unlinkSync(path: String) = syncUnsupported("unlinkSync")

    override fun rmdir(path: String): KNodePromise<Unit> = unlink(path)

    override fun rmdirSync(path: String) = syncUnsupported("rmdirSync")

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> {
        val segments = splitPath(path)
        if (segments.isEmpty()) {
            return KNodePromise.reject(KNodeSystemException("EBUSY", -16, "rm", path = path))
        }
        val promise = resolveParentDir(segments, createParents = false, syscall = "rm", fullPath = path).thenCompose { (parent, name) ->
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "recursive", WebPlatformBridge.fromBoolean(options.recursive))
            val p = WebPlatformBridge.call2(parent, "removeEntry", WebPlatformBridge.fromString(name), opts)!!
            WebPromiseBridge.fromJsPromise(p, "rm", path) { Unit }
        }
        return if (options.force) {
            promise.catchCompose { err ->
                if (err is KNodeSystemException && err.code == "ENOENT") {
                    KNodePromise.resolve(Unit)
                } else {
                    KNodePromise.reject(err)
                }
            }
        } else {
            promise
        }
    }

    override fun rmSync(path: String, options: KNodeFsRmOptions) = syncUnsupported("rmSync")

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        readFile(oldPath).thenCompose { bytes ->
            writeFile(newPath, bytes)
        }.thenCompose {
            unlink(oldPath)
        }

    override fun renameSync(oldPath: String, newPath: String) = syncUnsupported("renameSync")

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> {
        val excl = (mode and KNodeFsConstants.COPYFILE_EXCL) != 0
        val checkDest = if (excl) {
            access(dest).thenCompose(
                onFulfilled = {
                    KNodePromise.reject<Unit>(KNodeSystemException("EEXIST", -17, "copyFile", path = dest))
                },
                onRejected = { KNodePromise.resolve(Unit) }
            )
        } else {
            KNodePromise.resolve(Unit)
        }
        return checkDest.thenCompose {
            readFile(src).thenCompose { data -> writeFile(dest, data) }
        }
    }

    override fun copyFileSync(src: String, dest: String, mode: Int) = syncUnsupported("copyFileSync")

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.symlink is not supported in browser OPFS"))

    override fun symlinkSync(target: String, path: String, type: String?) =
        throw KNodeUnsupportedCapabilityException("fs.symlinkSync is not supported in browser OPFS")

    override fun readlink(path: String): KNodePromise<String> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.readlink is not supported in browser OPFS"))

    override fun readlinkSync(path: String): String =
        throw KNodeUnsupportedCapabilityException("fs.readlinkSync is not supported in browser OPFS")

    override fun realpath(path: String): KNodePromise<String> =
        stat(path).then { "/" + splitPath(path).joinToString("/") }

    override fun realpathSync(path: String): String = syncUnsupported("realpathSync")

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.chmod is not supported in browser OPFS"))

    override fun chmodSync(path: String, mode: Int) =
        throw KNodeUnsupportedCapabilityException("fs.chmodSync is not supported in browser OPFS")

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        KNodePromise.reject(KNodeUnsupportedCapabilityException("fs.chown is not supported in browser OPFS"))

    override fun chownSync(path: String, uid: Int, gid: Int) =
        throw KNodeUnsupportedCapabilityException("fs.chownSync is not supported in browser OPFS")

    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        resolveFileHandle(path, create = false).thenCompose { handle ->
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "keepExistingData", WebPlatformBridge.fromBoolean(true))
            val wp = WebPlatformBridge.call1(handle, "createWritable", opts)!!
            WebPromiseBridge.fromJsPromise(wp, "truncate", path) { it!! }.thenCompose { writable ->
                val tp = WebPlatformBridge.call1(writable, "truncate", WebPlatformBridge.fromDouble(length.toDouble()))!!
                WebPromiseBridge.fromJsPromise(tp, "truncate", path) { Unit }.thenCompose {
                    val cp = WebPlatformBridge.call0(writable, "close")!!
                    WebPromiseBridge.fromJsPromise(cp, "truncate", path) { Unit }
                }
            }
        }

    override fun truncateSync(path: String, length: Long) = syncUnsupported("truncateSync")

    override fun mkdtemp(prefix: String): KNodePromise<String> {
        val suffix = WebPlatformBridge.cryptoRandomUuid().substring(0, 8)
        val path = "$prefix$suffix"
        return mkdir(path, KNodeFsMkdirOptions(recursive = true)).then { "/" + splitPath(path).joinToString("/") }
    }

    override fun mkdtempSync(prefix: String): String = syncUnsupported("mkdtempSync")

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> {
        val shouldCreate = flags.contains('w') || flags.contains('a') || flags.contains('+')
        return resolveFileHandle(path, create = shouldCreate).then { handle ->
            OpfsFileHandle(nextVirtualFd++, handle)
        }
    }

    override fun openSync(path: String, flags: String, mode: Int): Int = syncUnsupported("openSync")
    override fun closeSync(fd: Int) = syncUnsupported("closeSync")
    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        syncUnsupported("readSync")
    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        syncUnsupported("writeSync")

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable {
        val delegateResolvers = KNodePromise.withResolvers<KNodeReadable>(WebHelpers.activeEventLoop())
        resolveFileHandle(path, create = false).thenCompose { handle ->
            val fp = WebPlatformBridge.call0(handle, "getFile")!!
            WebPromiseBridge.fromJsPromise(fp, "createReadStream", path) { file ->
                val f = file!!
                val sliced = if (options.start > 0L || options.end != null) {
                    val endVal = options.end?.plus(1L)
                    if (endVal != null) {
                        WebPlatformBridge.call2(
                            f,
                            "slice",
                            WebPlatformBridge.fromDouble(options.start.toDouble()),
                            WebPlatformBridge.fromDouble(endVal.toDouble())
                        )!!
                    } else {
                        WebPlatformBridge.call1(f, "slice", WebPlatformBridge.fromDouble(options.start.toDouble()))!!
                    }
                } else {
                    f
                }
                val webStream = WebPlatformBridge.call0(sliced, "stream")!!
                WebReadableStreamAdapter(webStream) as KNodeReadable
            }
        }.then(
            onFulfilled = { r -> delegateResolvers.resolve(r) },
            onRejected = { err -> delegateResolvers.reject(err) }
        )
        return DeferredOpfsReadable(delegateResolvers.promise)
    }

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable {
        val chunks = mutableListOf<KNodeBuffer>()
        return WebMemoryWritable(
            highWaterMark = options.highWaterMark,
            onCommit = { chunk ->
                chunks.add(chunk)
                KNodePromise.resolve(Unit)
            }
        ).let { mem ->
            DeferredOpfsWritable(path, options, mem, chunks)
        }
    }

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = throw KNodeUnsupportedCapabilityException(
        capability = "fs.watch",
        message = "Recursive OS filesystem watching is not supported across browser OPFS handles"
    )

    private fun syncUnsupported(name: String): Nothing =
        throw KNodeUnsupportedCapabilityException(
            capability = "fs.$name",
            message = "Synchronous main-thread filesystem I/O ($name) is unsupported in browser environments; use async OPFS methods"
        )

    private fun splitPath(path: String): List<String> {
        val norm = pathHelper.posix.normalize(path)
        return norm.trim('/').split('/').filter { it.isNotEmpty() && it != "." }
    }

    private fun resolveParentDir(
        segments: List<String>,
        createParents: Boolean,
        syscall: String,
        fullPath: String
    ): KNodePromise<Pair<JsAny, String>> {
        val parentSegments = segments.dropLast(1)
        val leaf = segments.last()
        return resolveDirectoryHandle(parentSegments, createParents, syscall, fullPath).then { dir ->
            dir to leaf
        }
    }

    private fun resolveDirectoryHandle(
        segments: List<String>,
        createParents: Boolean,
        syscall: String,
        fullPath: String
    ): KNodePromise<JsAny> = WebPlatformBridge.opfsGetRootDirectory().thenCompose { root ->
        if (segments.isEmpty()) {
            KNodePromise.resolve(root)
        } else {
            resolveDirChain(root, segments, createParents, index = 0, fullPath = fullPath, syscall = syscall)
        }
    }

    private fun resolveDirChain(
        current: JsAny,
        segments: List<String>,
        createParents: Boolean,
        index: Int,
        fullPath: String,
        syscall: String = "fs"
    ): KNodePromise<JsAny> {
        if (index >= segments.size) return KNodePromise.resolve(current)
        val seg = segments[index]
        if (seg == "..") {
            return KNodePromise.reject(KNodeSystemException("EACCES", -13, syscall, path = fullPath))
        }
        val opts = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(opts, "create", WebPlatformBridge.fromBoolean(createParents))
        val p = WebPlatformBridge.call2(current, "getDirectoryHandle", WebPlatformBridge.fromString(seg), opts)!!
        return WebPromiseBridge.fromJsPromise(p, syscall, fullPath) { it!! }.thenCompose { next ->
            resolveDirChain(next, segments, createParents, index + 1, fullPath, syscall)
        }
    }

    private fun mkdirRecursiveStep(
        current: JsAny,
        segments: List<String>,
        index: Int,
        builtPath: String,
        firstCreated: String?
    ): KNodePromise<String?> {
        if (index >= segments.size) return KNodePromise.resolve(firstCreated)
        val seg = segments[index]
        val nextPath = "$builtPath/$seg"
        val checkP = WebPlatformBridge.call1(current, "getDirectoryHandle", WebPlatformBridge.fromString(seg))!!
        return WebPromiseBridge.fromJsPromise(checkP, "mkdir", nextPath) { it!! }.thenCompose(
            onFulfilled = { existing ->
                mkdirRecursiveStep(existing, segments, index + 1, nextPath, firstCreated)
            },
            onRejected = {
                val opts = WebPlatformBridge.newObject()
                WebPlatformBridge.setProp(opts, "create", WebPlatformBridge.fromBoolean(true))
                val createP = WebPlatformBridge.call2(current, "getDirectoryHandle", WebPlatformBridge.fromString(seg), opts)!!
                WebPromiseBridge.fromJsPromise(createP, "mkdir", nextPath) { it!! }.thenCompose { created ->
                    mkdirRecursiveStep(created, segments, index + 1, nextPath, firstCreated ?: nextPath)
                }
            }
        )
    }

    private fun resolveFileHandle(path: String, create: Boolean): KNodePromise<JsAny> {
        val segments = splitPath(path)
        if (segments.isEmpty()) {
            return KNodePromise.reject(KNodeSystemException("EISDIR", -21, "open", path = path))
        }
        return resolveParentDir(segments, createParents = false, syscall = "open", fullPath = path).thenCompose { (parent, name) ->
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "create", WebPlatformBridge.fromBoolean(create))
            val p = WebPlatformBridge.call2(parent, "getFileHandle", WebPlatformBridge.fromString(name), opts)!!
            WebPromiseBridge.fromJsPromise(p, "open", path) { it!! }
        }
    }

    private fun readFileHandleBytes(handle: JsAny, path: String): KNodePromise<KNodeBuffer> {
        val fp = WebPlatformBridge.call0(handle, "getFile")!!
        return WebPromiseBridge.fromJsPromise(fp, "readFile", path) { it!! }.thenCompose { file ->
            val abp = WebPlatformBridge.call0(file, "arrayBuffer")!!
            WebPromiseBridge.fromJsPromise(abp, "readFile", path) { ab ->
                WebPlatformBridge.arrayBufferToKNodeBuffer(ab!!)
            }
        }
    }

    private fun writeFileHandleBytes(
        handle: JsAny,
        data: KNodeBuffer,
        path: String,
        keepExistingData: Boolean,
        seekOffset: Long?
    ): KNodePromise<Unit> {
        val opts = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(opts, "keepExistingData", WebPlatformBridge.fromBoolean(keepExistingData))
        val wp = WebPlatformBridge.call1(handle, "createWritable", opts)!!
        return WebPromiseBridge.fromJsPromise(wp, "writeFile", path) { it!! }.thenCompose { writable ->
            val seekPromise = if (seekOffset != null && seekOffset > 0L) {
                val sp = WebPlatformBridge.call1(writable, "seek", WebPlatformBridge.fromDouble(seekOffset.toDouble()))!!
                WebPromiseBridge.fromJsPromise(sp, "seek", path) { Unit }
            } else {
                KNodePromise.resolve(Unit)
            }
            seekPromise.thenCompose {
                val writeP = WebPlatformBridge.call1(writable, "write", WebPlatformBridge.toUint8Array(data))!!
                WebPromiseBridge.fromJsPromise(writeP, "writeFile", path) { Unit }
            }.thenCompose {
                val closeP = WebPlatformBridge.call0(writable, "close")!!
                WebPromiseBridge.fromJsPromise(closeP, "writeFile", path) { Unit }
            }
        }
    }

    private fun collectDirectoryDirents(
        dirHandle: JsAny,
        parentPath: String,
        recursive: Boolean
    ): KNodePromise<List<KNodeFsDirent>> {
        val iterable = WebPlatformBridge.call0(dirHandle, "values")!!
        return WebPlatformBridge.collectAsyncIterable(iterable).thenCompose { handles ->
            val out = mutableListOf<KNodeFsDirent>()
            val childPromises = mutableListOf<KNodePromise<List<KNodeFsDirent>>>()
            for (h in handles) {
                val name = WebPlatformBridge.asString(WebPlatformBridge.getProp(h, "name")) ?: ""
                val kind = WebPlatformBridge.asString(WebPlatformBridge.getProp(h, "kind")) ?: "file"
                val isDir = kind == "directory"
                out.add(
                    KNodeFsDirent(
                        name = name,
                        parentPath = parentPath,
                        isFile = !isDir,
                        isDirectory = isDir
                    )
                )
                if (recursive && isDir) {
                    val childParent = if (parentPath == "/") "/$name" else "$parentPath/$name"
                    childPromises.add(collectDirectoryDirents(h, childParent, recursive = true))
                }
            }
            if (childPromises.isEmpty()) {
                KNodePromise.resolve(out)
            } else {
                KNodePromise.all(childPromises).then { nested ->
                    for (sub in nested) out.addAll(sub)
                    out
                }
            }
        }
    }

    internal inner class OpfsFileHandle(
        override val fd: Int,
        private val handle: JsAny
    ) : KNodeFsFileHandle {
        private var disposedFlag = false
        private var cursor: Long = 0L

        override val isDisposed: Boolean get() = disposedFlag

        override fun read(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, "read", path = "fd:$fd"))
            }
            val pos = position ?: cursor
            return readFile().then { full ->
                if (pos >= full.length) return@then 0
                val start = pos.toInt()
                val available = minOf(length, full.length - start)
                full.copy(buffer, targetStart = offset, sourceStart = start, sourceEnd = start + available)
                if (position == null) cursor += available
                available
            }
        }

        override fun readFile(): KNodePromise<KNodeBuffer> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, "readFile", path = "fd:$fd"))
            }
            return readFileHandleBytes(handle, "fd:$fd")
        }

        override fun write(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, "write", path = "fd:$fd"))
            }
            val pos = position ?: cursor
            val slice = buffer.subarray(offset, offset + length)
            return writeFileHandleBytes(handle, slice, "fd:$fd", keepExistingData = true, seekOffset = pos).then {
                if (position == null) cursor += slice.length
                slice.length
            }
        }

        override fun writeString(
            data: String,
            position: Long?,
            encoding: KNodeBufferEncoding
        ): KNodePromise<Int> {
            val buf = KNodeBuffer.from(data, encoding)
            return write(buf, 0, buf.length, position)
        }

        override fun stat(): KNodePromise<KNodeFsStats> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, "fstat", path = "fd:$fd"))
            }
            val fp = WebPlatformBridge.call0(handle, "getFile")!!
            return WebPromiseBridge.fromJsPromise(fp, "fstat", "fd:$fd") { fileObj ->
                val f = fileObj!!
                val size = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(f, "size"))?.toLong() ?: 0L
                val mtime = WebPlatformBridge.asDouble(WebPlatformBridge.getProp(f, "lastModified")) ?: 0.0
                KNodeFsStats(
                    isFile = true,
                    isDirectory = false,
                    size = size,
                    atimeMs = mtime,
                    mtimeMs = mtime,
                    ctimeMs = mtime,
                    birthtimeMs = mtime
                )
            }
        }

        override fun truncate(length: Long): KNodePromise<Unit> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, "ftruncate", path = "fd:$fd"))
            }
            val opts = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(opts, "keepExistingData", WebPlatformBridge.fromBoolean(true))
            val wp = WebPlatformBridge.call1(handle, "createWritable", opts)!!
            return WebPromiseBridge.fromJsPromise(wp, "ftruncate", "fd:$fd") { it!! }.thenCompose { writable ->
                val tp = WebPlatformBridge.call1(writable, "truncate", WebPlatformBridge.fromDouble(length.toDouble()))!!
                WebPromiseBridge.fromJsPromise(tp, "ftruncate", "fd:$fd") { Unit }.thenCompose {
                    val cp = WebPlatformBridge.call0(writable, "close")!!
                    WebPromiseBridge.fromJsPromise(cp, "ftruncate", "fd:$fd") { Unit }
                }
            }
        }

        override fun sync(): KNodePromise<Unit> = syncWithSyscall("fsync")

        override fun datasync(): KNodePromise<Unit> = syncWithSyscall("fdatasync")

        private fun syncWithSyscall(syscall: String): KNodePromise<Unit> {
            if (disposedFlag) {
                return KNodePromise.reject(KNodeSystemException("EBADF", -9, syscall, path = "fd:$fd"))
            }
            val flushMember = WebPlatformBridge.getProp(handle, "flush")
            if (WebPlatformBridge.typeOf(flushMember) != "function") {
                return KNodePromise.reject(
                    KNodeUnsupportedCapabilityException(
                        capability = "fs.FileHandle.sync",
                        message = "OPFS FileSystemFileHandle does not expose flush(); $syscall is not supported on this handle"
                    )
                )
            }
            return try {
                val res = WebPlatformBridge.call0(handle, "flush")
                if (res != null && WebPlatformBridge.typeOf(WebPlatformBridge.getProp(res, "then")) == "function") {
                    WebPromiseBridge.fromJsPromise(res, syscall, "fd:$fd") { Unit }
                } else {
                    KNodePromise.resolve(Unit)
                }
            } catch (t: Throwable) {
                KNodePromise.reject(t)
            }
        }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            return KNodePromise.resolve(Unit)
        }

        override fun dispose() {
            disposedFlag = true
        }
    }

    internal class DeferredOpfsReadable(
        private val delegatePromise: KNodePromise<KNodeReadable>
    ) : KNodeReadable {
        private var resolved: KNodeReadable? = null
        private var failedFlag: Boolean = false
        private var disposedFlag: Boolean = false
        private var pendingPauseState: Boolean? = null
        private var pendingByteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

        init {
            delegatePromise.then(
                onFulfilled = { inner ->
                    resolved = inner
                    inner.byteOrder = pendingByteOrder
                    if (disposedFlag) {
                        inner.dispose()
                    } else {
                        when (pendingPauseState) {
                            true -> inner.pause()
                            false -> inner.resume()
                            null -> Unit
                        }
                    }
                },
                onRejected = {
                    failedFlag = true
                }
            )
        }

        override val isReadable: Boolean
            get() = resolved?.isReadable ?: (!disposedFlag && !failedFlag)

        override val isPaused: Boolean
            get() = resolved?.isPaused ?: (pendingPauseState ?: true)

        override val isEnded: Boolean
            get() = resolved?.isEnded ?: false

        override val bytesRead: Long
            get() = resolved?.bytesRead ?: 0L

        override var byteOrder: KNodeByteOrder
            get() = resolved?.byteOrder ?: pendingByteOrder
            set(value) {
                pendingByteOrder = value
                resolved?.let { it.byteOrder = value }
            }

        override val isDisposed: Boolean
            get() = disposedFlag || (resolved?.isDisposed == true)

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> =
            resolved?.read(maxBytes) ?: delegatePromise.thenCompose { it.read(maxBytes) }

        override fun readAll(): KNodePromise<KNodeBuffer> =
            resolved?.readAll() ?: delegatePromise.thenCompose { it.readAll() }

        override fun pause(): KNodeReadable {
            pendingPauseState = true
            resolved?.pause()
            return this
        }

        override fun resume(): KNodeReadable {
            pendingPauseState = false
            resolved?.resume()
            return this
        }

        override fun unshift(buffer: KNodeBuffer) {
            val current = resolved
            if (current != null) {
                current.unshift(buffer)
            } else {
                delegatePromise.then(onFulfilled = { it.unshift(buffer) }, onRejected = {})
            }
        }

        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
            resolved?.pipe(destination, endDestination)
                ?: delegatePromise.thenCompose { it.pipe(destination, endDestination) }

        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
            val current = resolved
            if (current != null) return current.onData(listener)
            if (pendingPauseState == null) pendingPauseState = false
            var inner: KNodeDisposable? = null
            var cancelled = false
            delegatePromise.then(
                onFulfilled = { r ->
                    if (!cancelled) {
                        inner = r.onData(listener)
                        if (pendingPauseState == true) {
                            r.pause()
                        }
                    }
                },
                onRejected = {}
            )
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        cancelled = true
                        inner?.dispose()
                    }
                }
            }
        }

        override fun onEnd(listener: () -> Unit): KNodeDisposable {
            val current = resolved
            if (current != null) return current.onEnd(listener)
            var inner: KNodeDisposable? = null
            var cancelled = false
            delegatePromise.then(
                onFulfilled = { r ->
                    if (!cancelled) {
                        inner = r.onEnd(listener)
                    }
                },
                onRejected = {}
            )
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        cancelled = true
                        inner?.dispose()
                    }
                }
            }
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            val current = resolved
            if (current != null) return current.onError(listener)
            var inner: KNodeDisposable? = null
            var cancelled = false
            delegatePromise.then(
                onFulfilled = { r ->
                    if (!cancelled) {
                        inner = r.onError(listener)
                    }
                },
                onRejected = { err ->
                    if (!cancelled) {
                        listener(err)
                    }
                }
            )
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        cancelled = true
                        inner?.dispose()
                    }
                }
            }
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            val current = resolved
            if (current != null) return current.onClose(listener)
            var inner: KNodeDisposable? = null
            var cancelled = false
            delegatePromise.then(
                onFulfilled = { r ->
                    if (!cancelled) {
                        inner = r.onClose(listener)
                    }
                },
                onRejected = {}
            )
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        cancelled = true
                        inner?.dispose()
                    }
                }
            }
        }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            return resolved?.close() ?: delegatePromise.thenCompose { it.close() }
        }

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                resolved?.dispose()
            }
        }
    }

    private inner class DeferredOpfsWritable(
        private val path: String,
        private val options: KNodeFsWriteStreamOptions,
        private val delegate: WebMemoryWritable,
        private val chunks: MutableList<KNodeBuffer>
    ) : KNodeWritable by delegate {
        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
            if (finalBuffer != null && finalBuffer.length > 0) write(finalBuffer)
            val combined = KNodeBuffer.concat(chunks)
            val writeOp = if (options.flags.contains('a')) {
                appendFile(path, combined)
            } else if (options.start != null) {
                resolveFileHandle(path, create = true).thenCompose { handle ->
                    writeFileHandleBytes(handle, combined, path, keepExistingData = true, seekOffset = options.start)
                }
            } else {
                writeFile(path, combined, options.mode)
            }
            return writeOp.thenCompose {
                delegate.end(null)
            }
        }
    }
}
