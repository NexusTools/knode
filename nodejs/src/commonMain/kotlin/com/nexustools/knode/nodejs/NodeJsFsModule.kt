@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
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
import kotlin.js.ExperimentalWasmJsInterop

internal var cachedNodeFs: NodeFsExternal? = null

internal var cachedNodeFsPromises: NodeFsPromisesExternal? = null

internal inline fun nodeFsRaw(): NodeFsExternal =
    cachedNodeFs ?: loadNodeBuiltin<NodeFsExternal>("node:fs").also { cachedNodeFs = it }

internal inline fun nodeFsPromisesRaw(): NodeFsPromisesExternal =
    cachedNodeFsPromises ?: (nodeFsRaw().promises ?: loadNodeBuiltin<NodeFsPromisesExternal>("node:fs/promises"))
        .also { cachedNodeFsPromises = it }

internal fun buildFsWriteOptions(mode: Int): NodeFsWriteOptionsExternal =
    newJsObjectAs<NodeFsWriteOptionsExternal>().apply { this.mode = mode }

internal fun buildFsMkdirOptions(options: KNodeFsMkdirOptions): NodeFsMkdirOptionsExternal =
    newJsObjectAs<NodeFsMkdirOptionsExternal>().apply {
        recursive = options.recursive
        mode = options.mode
    }

internal fun buildFsReaddirOptions(options: KNodeFsReaddirOptions, withFileTypes: Boolean): NodeFsReaddirOptionsExternal =
    newJsObjectAs<NodeFsReaddirOptionsExternal>().apply {
        recursive = options.recursive
        if (withFileTypes) {
            this.withFileTypes = true
        } else {
            encoding = options.encoding.canonicalName
        }
    }

internal fun buildFsRmOptions(options: KNodeFsRmOptions): NodeFsRmOptionsExternal =
    newJsObjectAs<NodeFsRmOptionsExternal>().apply {
        recursive = options.recursive
        force = options.force
        maxRetries = options.maxRetries
        retryDelay = options.retryDelayMs.toDouble()
    }

/**
 * 1:1 lazy wrapper over Node.js `node:fs` and `node:fs.promises`.
 */
class NodeJsFsModule : KNodeFsModule {
    override val constants: KNodeFsConstants
        get() = KNodeFsConstants

    override fun readFile(path: String): KNodePromise<KNodeBuffer> =
        jsPromiseToKNode(nodeFsPromisesRaw().readFile(path)) { jsViewToKBuffer(it!!) }

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        if (encoding == KNodeBufferEncoding.UTF8) {
            jsPromiseToKNode(nodeFsPromisesRaw().readFile(path, "utf8")) { jsAsString(it) ?: "" }
        } else {
            jsPromiseToKNode(nodeFsPromisesRaw().readFile(path)) { jsViewToKBuffer(it!!).toString(encoding) }
        }

    override fun readFileSync(path: String): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(nodeFsRaw().readFileSync(path)) }

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { nodeFsRaw().readFileSync(path, "utf8") }
        } else {
            readFileSync(path).toString(encoding)
        }

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().writeFile(path, kBufferToJsView(data), buildFsWriteOptions(mode))) { Unit }

    override fun writeTextFile(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding,
        mode: Int
    ): KNodePromise<Unit> = if (encoding == KNodeBufferEncoding.UTF8) {
        jsPromiseToKNode(nodeFsPromisesRaw().writeFile(path, data, buildFsWriteOptions(mode))) { Unit }
    } else {
        writeFile(path, KNodeBuffer.from(data, encoding), mode)
    }

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) {
        mapNodeError { nodeFsRaw().writeFileSync(path, kBufferToJsView(data), buildFsWriteOptions(mode)) }
    }

    override fun writeTextFileSync(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding,
        mode: Int
    ) {
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { nodeFsRaw().writeFileSync(path, data, buildFsWriteOptions(mode)) }
        } else {
            writeFileSync(path, KNodeBuffer.from(data, encoding), mode)
        }
    }

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().appendFile(path, kBufferToJsView(data))) { Unit }

    override fun appendFileSync(path: String, data: KNodeBuffer) {
        mapNodeError { nodeFsRaw().appendFileSync(path, kBufferToJsView(data)) }
    }

    override fun existsSync(path: String): Boolean =
        nodeFsRaw().existsSync(path)

    override fun access(path: String, mode: Int): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().access(path, mode)) { Unit }

    override fun accessSync(path: String, mode: Int) {
        mapNodeError { nodeFsRaw().accessSync(path, mode) }
    }

    override fun stat(path: String): KNodePromise<KNodeFsStats> =
        jsPromiseToKNode(nodeFsPromisesRaw().stat(path)) { mapStatsFast(it!!) }

    override fun statSync(path: String): KNodeFsStats =
        fsStatSyncFast(nodeFsRaw(), path)

    override fun lstat(path: String): KNodePromise<KNodeFsStats> =
        jsPromiseToKNode(nodeFsPromisesRaw().lstat(path)) { mapStatsFast(it!!) }

    override fun lstatSync(path: String): KNodeFsStats =
        fsLstatSyncFast(nodeFsRaw(), path)

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        jsPromiseToKNode(nodeFsPromisesRaw().mkdir(path, buildFsMkdirOptions(options))) { jsAsString(it) }

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? =
        mapNodeError { nodeFsRaw().mkdirSync(path, buildFsMkdirOptions(options)) }

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        jsPromiseToKNode(nodeFsPromisesRaw().readdir(path, buildFsReaddirOptions(options, withFileTypes = false))) {
            NodeJsHelpers.toKotlinStringList(it)
        }

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> =
        mapNodeError {
            NodeJsHelpers.toKotlinStringList(
                nodeFsRaw().readdirSync(path, buildFsReaddirOptions(options, withFileTypes = false))
            )
        }

    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> =
        jsPromiseToKNode(nodeFsPromisesRaw().readdir(path, buildFsReaddirOptions(options, withFileTypes = true))) {
            mapDirentArray(it, path)
        }

    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> =
        mapNodeError {
            mapDirentArray(
                nodeFsRaw().readdirSync(path, buildFsReaddirOptions(options, withFileTypes = true)),
                path
            )
        }

    override fun unlink(path: String): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().unlink(path)) { Unit }

    override fun unlinkSync(path: String) {
        mapNodeError { nodeFsRaw().unlinkSync(path) }
    }

    override fun rmdir(path: String): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().rmdir(path)) { Unit }

    override fun rmdirSync(path: String) {
        mapNodeError { nodeFsRaw().rmdirSync(path) }
    }

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().rm(path, buildFsRmOptions(options))) { Unit }

    override fun rmSync(path: String, options: KNodeFsRmOptions) {
        mapNodeError { nodeFsRaw().rmSync(path, buildFsRmOptions(options)) }
    }

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().rename(oldPath, newPath)) { Unit }

    override fun renameSync(oldPath: String, newPath: String) {
        mapNodeError { nodeFsRaw().renameSync(oldPath, newPath) }
    }

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().copyFile(src, dest, mode)) { Unit }

    override fun copyFileSync(src: String, dest: String, mode: Int) {
        mapNodeError { nodeFsRaw().copyFileSync(src, dest, mode) }
    }

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> {
        val p = if (type != null) {
            nodeFsPromisesRaw().symlink(target, path, type)
        } else {
            nodeFsPromisesRaw().symlink(target, path)
        }
        return jsPromiseToKNode(p) { Unit }
    }

    override fun symlinkSync(target: String, path: String, type: String?) {
        mapNodeError {
            if (type != null) {
                nodeFsRaw().symlinkSync(target, path, type)
            } else {
                nodeFsRaw().symlinkSync(target, path)
            }
        }
    }

    override fun readlink(path: String): KNodePromise<String> =
        jsPromiseToKNode(nodeFsPromisesRaw().readlink(path)) { jsAsString(it) ?: "" }

    override fun readlinkSync(path: String): String =
        mapNodeError { nodeFsRaw().readlinkSync(path) }

    override fun realpath(path: String): KNodePromise<String> =
        jsPromiseToKNode(nodeFsPromisesRaw().realpath(path)) { jsAsString(it) ?: "" }

    override fun realpathSync(path: String): String =
        mapNodeError { nodeFsRaw().realpathSync(path) }

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().chmod(path, mode)) { Unit }

    override fun chmodSync(path: String, mode: Int) {
        mapNodeError { nodeFsRaw().chmodSync(path, mode) }
    }

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().chown(path, uid, gid)) { Unit }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        mapNodeError { nodeFsRaw().chownSync(path, uid, gid) }
    }

    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().truncate(path, length.toDouble())) { Unit }

    override fun truncateSync(path: String, length: Long) {
        mapNodeError { nodeFsRaw().truncateSync(path, length.toDouble()) }
    }

    override fun mkdtemp(prefix: String): KNodePromise<String> =
        jsPromiseToKNode(nodeFsPromisesRaw().mkdtemp(prefix)) { jsAsString(it) ?: "" }

    override fun mkdtempSync(prefix: String): String =
        mapNodeError { nodeFsRaw().mkdtempSync(prefix) }

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        jsPromiseToKNode(nodeFsPromisesRaw().open(path, flags, mode)) { handle ->
            NativeFileHandle(castJsAny(handle!!))
        }

    override fun openSync(path: String, flags: String, mode: Int): Int =
        mapNodeError { nodeFsRaw().openSync(path, flags, mode) }

    override fun closeSync(fd: Int) {
        mapNodeError { nodeFsRaw().closeSync(fd) }
    }

    override fun readSync(
        fd: Int,
        buffer: KNodeBuffer,
        offset: Int,
        length: Int,
        position: Long?
    ): Int {
        val view = allocReadTargetView(buffer, offset, length)
        val n = mapNodeError {
            if (position != null) {
                nodeFsRaw().readSync(fd, view, 0, length, position.toDouble())
            } else {
                nodeFsRaw().readSync(fd, view, 0, length)
            }
        }
        commitReadTargetView(view, n, buffer, offset)
        return n
    }

    override fun writeSync(
        fd: Int,
        buffer: KNodeBuffer,
        offset: Int,
        length: Int,
        position: Long?
    ): Int {
        val slice = buffer.subarray(offset, offset + length)
        val view = kBufferToJsView(slice)
        return mapNodeError {
            if (position != null) {
                nodeFsRaw().writeSync(fd, view, 0, slice.length, position.toDouble())
            } else {
                nodeFsRaw().writeSync(fd, view, 0, slice.length)
            }
        }
    }

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable {
        val opts = newJsObjectAs<NodeFsReadStreamOptionsExternal>()
        opts.flags = options.flags
        opts.mode = options.mode
        opts.autoClose = options.autoClose
        opts.start = options.start.toDouble()
        options.end?.let { opts.end = it.toDouble() }
        opts.highWaterMark = options.highWaterMark
        return NodeJsReadableAdapter(mapNodeError { nodeFsRaw().createReadStream(path, opts) })
    }

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable {
        val opts = newJsObjectAs<NodeFsWriteStreamOptionsExternal>()
        opts.flags = options.flags
        opts.mode = options.mode
        opts.autoClose = options.autoClose
        options.start?.let { opts.start = it.toDouble() }
        opts.highWaterMark = options.highWaterMark
        return NodeJsWritableAdapter(mapNodeError { nodeFsRaw().createWriteStream(path, opts) })
    }

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher {
        val opts = newJsObjectAs<NodeFsWatchOptionsExternal>()
        opts.persistent = options.persistent
        opts.recursive = options.recursive
        opts.encoding = options.encoding.canonicalName
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        val rawWatcher = mapNodeError {
            if (listener != null) {
                val jsListener = jsFn2 { eventType, fname ->
                    listener(
                        KNodeFsWatchEvent(
                            eventType = jsAsString(eventType) ?: "change",
                            filename = jsAsString(fname)
                        )
                    )
                }
                nodeFsRaw().watch(filename, opts, jsListener)
            } else {
                nodeFsRaw().watch(filename, opts)
            }
        }
        return NativeFsWatcher(rawWatcher, sigDisp)
    }

    private fun mapDirentArray(raw: kotlin.js.JsAny?, fallbackParent: String): List<KNodeFsDirent> {
        if (raw == null || jsIsNullOrUndefined(raw)) return emptyList()
        val len = jsArrayLength(raw)
        return List(len) { i ->
            NodeJsHelpers.mapDirent(castJsAny(jsArrayGet(raw, i)!!), fallbackParent)
        }
    }

    private class NativeFileHandle(
        private val handle: NodeFsFileHandleExternal
    ) : KNodeFsFileHandle {
        private var disposedFlag = false

        override val fd: Int
            get() = handle.fd

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun read(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            val view = allocReadTargetView(buffer, offset, length)
            val p = if (position != null) {
                handle.read(view, 0, length, position.toDouble())
            } else {
                handle.read(view, 0, length)
            }
            return jsPromiseToKNode(p) { res ->
                val bytesRead = castJsAny<NodeFsReadResultExternal>(res!!).bytesRead
                commitReadTargetView(view, bytesRead, buffer, offset)
                bytesRead
            }
        }

        override fun readFile(): KNodePromise<KNodeBuffer> =
            jsPromiseToKNode(handle.readFile()) { jsViewToKBuffer(it!!) }

        override fun write(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            val slice = buffer.subarray(offset, offset + length)
            val view = kBufferToJsView(slice)
            val p = if (position != null) {
                handle.write(view, 0, slice.length, position.toDouble())
            } else {
                handle.write(view, 0, slice.length)
            }
            return jsPromiseToKNode(p) { res ->
                castJsAny<NodeFsWriteResultExternal>(res!!).bytesWritten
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

        override fun stat(): KNodePromise<KNodeFsStats> =
            jsPromiseToKNode(handle.stat()) { mapStatsFast(it!!) }

        override fun truncate(length: Long): KNodePromise<Unit> =
            jsPromiseToKNode(handle.truncate(length.toDouble())) { Unit }

        override fun sync(): KNodePromise<Unit> =
            jsPromiseToKNode(handle.sync()) { Unit }

        override fun datasync(): KNodePromise<Unit> =
            jsPromiseToKNode(handle.datasync()) { Unit }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            return jsPromiseToKNode(handle.close()) { Unit }
        }

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                handle.close()
            }
        }
    }

    private class NativeFsWatcher(
        private val rawWatcher: NodeFsWatcherExternal,
        private val signalDisposable: KNodeDisposable?
    ) : KNodeFsWatcher {
        private var disposedFlag = false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun onChange(listener: (KNodeFsWatchEvent) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawWatcher,
                "change",
                jsFn2 { eventType, fname ->
                    listener(
                        KNodeFsWatchEvent(
                            eventType = jsAsString(eventType) ?: "change",
                            filename = jsAsString(fname)
                        )
                    )
                }
            )

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawWatcher,
                "error",
                jsFn1 { err -> listener(mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(rawWatcher, "close", jsFn0(listener))

        override fun ref(): KNodeFsWatcher {
            rawWatcher.ref()
            return this
        }

        override fun unref(): KNodeFsWatcher {
            rawWatcher.unref()
            return this
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                signalDisposable?.dispose()
                rawWatcher.close()
            }
        }

        override fun dispose() {
            close()
        }
    }
}
