@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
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

/**
 * 1:1 lazy wrapper over Node.js `node:fs` and `node:fs.promises`.
 */
class NodeJsFsModule : KNodeFsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:fs")
    }

    private val rawPromises: JsAny by lazy {
        NodeJsModuleBridge.getProp(rawModule, "promises")
            ?: NodeJsModuleBridge.requireBuiltin("node:fs/promises")
    }

    override val constants: KNodeFsConstants
        get() = KNodeFsConstants

    override fun readFile(path: String): KNodePromise<KNodeBuffer> {
        val p = NodeJsModuleBridge.call1(rawPromises, "readFile", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKNodeBufferAny(it) }
    }

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> {
        val p = NodeJsModuleBridge.call1(rawPromises, "readFile", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKNodeBufferAny(it).toString(encoding) }
    }

    override fun readFileSync(path: String): KNodeBuffer {
        val raw = NodeJsModuleBridge.call1(rawModule, "readFileSync", NodeJsModuleBridge.fromString(path))
        return NodeJsHelpers.toKNodeBufferAny(raw)
    }

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        readFileSync(path).toString(encoding)

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(mode))
        val p = NodeJsModuleBridge.call3(
            rawPromises,
            "writeFile",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.toUint8Array(data),
            opts
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun writeTextFile(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding,
        mode: Int
    ): KNodePromise<Unit> = writeFile(path, KNodeBuffer.from(data, encoding), mode)

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(mode))
        NodeJsModuleBridge.call3(
            rawModule,
            "writeFileSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.toUint8Array(data),
            opts
        )
    }

    override fun writeTextFileSync(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding,
        mode: Int
    ) {
        writeFileSync(path, KNodeBuffer.from(data, encoding), mode)
    }

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "appendFile",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.toUint8Array(data)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun appendFileSync(path: String, data: KNodeBuffer) {
        NodeJsModuleBridge.call2(
            rawModule,
            "appendFileSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.toUint8Array(data)
        )
    }

    override fun existsSync(path: String): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "existsSync", NodeJsModuleBridge.fromString(path))
        ) ?: false

    override fun access(path: String, mode: Int): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "access",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(mode)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun accessSync(path: String, mode: Int) {
        NodeJsModuleBridge.call2(
            rawModule,
            "accessSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(mode)
        )
    }

    override fun stat(path: String): KNodePromise<KNodeFsStats> {
        val p = NodeJsModuleBridge.call1(rawPromises, "stat", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.mapStats(it!!) }
    }

    override fun statSync(path: String): KNodeFsStats {
        val raw = NodeJsModuleBridge.call1(rawModule, "statSync", NodeJsModuleBridge.fromString(path))!!
        return NodeJsHelpers.mapStats(raw)
    }

    override fun lstat(path: String): KNodePromise<KNodeFsStats> {
        val p = NodeJsModuleBridge.call1(rawPromises, "lstat", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.mapStats(it!!) }
    }

    override fun lstatSync(path: String): KNodeFsStats {
        val raw = NodeJsModuleBridge.call1(rawModule, "lstatSync", NodeJsModuleBridge.fromString(path))!!
        return NodeJsHelpers.mapStats(raw)
    }

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(options.mode))
        val p = NodeJsModuleBridge.call2(rawPromises, "mkdir", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asString(it) }
    }

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(options.mode))
        val res = NodeJsModuleBridge.call2(rawModule, "mkdirSync", NodeJsModuleBridge.fromString(path), opts)
        return NodeJsModuleBridge.asString(res)
    }

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "encoding", NodeJsModuleBridge.fromString(options.encoding.canonicalName))
        val p = NodeJsModuleBridge.call2(rawPromises, "readdir", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKotlinStringList(it) }
    }

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "encoding", NodeJsModuleBridge.fromString(options.encoding.canonicalName))
        val res = NodeJsModuleBridge.call2(rawModule, "readdirSync", NodeJsModuleBridge.fromString(path), opts)
        return NodeJsHelpers.toKotlinStringList(res)
    }

    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "withFileTypes", NodeJsModuleBridge.fromBoolean(true))
        val p = NodeJsModuleBridge.call2(rawPromises, "readdir", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw -> mapDirentArray(raw, path) }
    }

    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "withFileTypes", NodeJsModuleBridge.fromBoolean(true))
        val raw = NodeJsModuleBridge.call2(rawModule, "readdirSync", NodeJsModuleBridge.fromString(path), opts)
        return mapDirentArray(raw, path)
    }

    override fun unlink(path: String): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call1(rawPromises, "unlink", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun unlinkSync(path: String) {
        NodeJsModuleBridge.call1(rawModule, "unlinkSync", NodeJsModuleBridge.fromString(path))
    }

    override fun rmdir(path: String): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call1(rawPromises, "rmdir", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun rmdirSync(path: String) {
        NodeJsModuleBridge.call1(rawModule, "rmdirSync", NodeJsModuleBridge.fromString(path))
    }

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> {
        val opts = buildRmOptions(options)
        val p = NodeJsModuleBridge.call2(rawPromises, "rm", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun rmSync(path: String, options: KNodeFsRmOptions) {
        val opts = buildRmOptions(options)
        NodeJsModuleBridge.call2(rawModule, "rmSync", NodeJsModuleBridge.fromString(path), opts)
    }

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "rename",
            NodeJsModuleBridge.fromString(oldPath),
            NodeJsModuleBridge.fromString(newPath)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun renameSync(oldPath: String, newPath: String) {
        NodeJsModuleBridge.call2(
            rawModule,
            "renameSync",
            NodeJsModuleBridge.fromString(oldPath),
            NodeJsModuleBridge.fromString(newPath)
        )
    }

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call3(
            rawPromises,
            "copyFile",
            NodeJsModuleBridge.fromString(src),
            NodeJsModuleBridge.fromString(dest),
            NodeJsModuleBridge.fromInt(mode)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun copyFileSync(src: String, dest: String, mode: Int) {
        NodeJsModuleBridge.call3(
            rawModule,
            "copyFileSync",
            NodeJsModuleBridge.fromString(src),
            NodeJsModuleBridge.fromString(dest),
            NodeJsModuleBridge.fromInt(mode)
        )
    }

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> {
        val p = if (type != null) {
            NodeJsModuleBridge.call3(
                rawPromises,
                "symlink",
                NodeJsModuleBridge.fromString(target),
                NodeJsModuleBridge.fromString(path),
                NodeJsModuleBridge.fromString(type)
            )!!
        } else {
            NodeJsModuleBridge.call2(
                rawPromises,
                "symlink",
                NodeJsModuleBridge.fromString(target),
                NodeJsModuleBridge.fromString(path)
            )!!
        }
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun symlinkSync(target: String, path: String, type: String?) {
        if (type != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "symlinkSync",
                NodeJsModuleBridge.fromString(target),
                NodeJsModuleBridge.fromString(path),
                NodeJsModuleBridge.fromString(type)
            )
        } else {
            NodeJsModuleBridge.call2(
                rawModule,
                "symlinkSync",
                NodeJsModuleBridge.fromString(target),
                NodeJsModuleBridge.fromString(path)
            )
        }
    }

    override fun readlink(path: String): KNodePromise<String> {
        val p = NodeJsModuleBridge.call1(rawPromises, "readlink", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asString(it) ?: "" }
    }

    override fun readlinkSync(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "readlinkSync", NodeJsModuleBridge.fromString(path))
        ) ?: ""

    override fun realpath(path: String): KNodePromise<String> {
        val p = NodeJsModuleBridge.call1(rawPromises, "realpath", NodeJsModuleBridge.fromString(path))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asString(it) ?: "" }
    }

    override fun realpathSync(path: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "realpathSync", NodeJsModuleBridge.fromString(path))
        ) ?: ""

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "chmod",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(mode)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun chmodSync(path: String, mode: Int) {
        NodeJsModuleBridge.call2(
            rawModule,
            "chmodSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(mode)
        )
    }

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call3(
            rawPromises,
            "chown",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(uid),
            NodeJsModuleBridge.fromInt(gid)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        NodeJsModuleBridge.call3(
            rawModule,
            "chownSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromInt(uid),
            NodeJsModuleBridge.fromInt(gid)
        )
    }

    override fun truncate(path: String, length: Long): KNodePromise<Unit> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "truncate",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromDouble(length.toDouble())
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { Unit }
    }

    override fun truncateSync(path: String, length: Long) {
        NodeJsModuleBridge.call2(
            rawModule,
            "truncateSync",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromDouble(length.toDouble())
        )
    }

    override fun mkdtemp(prefix: String): KNodePromise<String> {
        val p = NodeJsModuleBridge.call1(rawPromises, "mkdtemp", NodeJsModuleBridge.fromString(prefix))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asString(it) ?: "" }
    }

    override fun mkdtempSync(prefix: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "mkdtempSync", NodeJsModuleBridge.fromString(prefix))
        ) ?: ""

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> {
        val p = NodeJsModuleBridge.call3(
            rawPromises,
            "open",
            NodeJsModuleBridge.fromString(path),
            NodeJsModuleBridge.fromString(flags),
            NodeJsModuleBridge.fromInt(mode)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { handle -> NativeFileHandle(handle!!) }
    }

    override fun openSync(path: String, flags: String, mode: Int): Int =
        NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call3(
                rawModule,
                "openSync",
                NodeJsModuleBridge.fromString(path),
                NodeJsModuleBridge.fromString(flags),
                NodeJsModuleBridge.fromInt(mode)
            )
        ) ?: -1

    override fun closeSync(fd: Int) {
        NodeJsModuleBridge.call1(rawModule, "closeSync", NodeJsModuleBridge.fromInt(fd))
    }

    override fun readSync(
        fd: Int,
        buffer: KNodeBuffer,
        offset: Int,
        length: Int,
        position: Long?
    ): Int {
        val u8 = NodeJsModuleBridge.bytesToUint8Array(ByteArray(length), 0, length)
        val n = NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call5(
                rawModule,
                "readSync",
                NodeJsModuleBridge.fromInt(fd),
                u8,
                NodeJsModuleBridge.fromInt(0),
                NodeJsModuleBridge.fromInt(length),
                position?.let { NodeJsModuleBridge.fromDouble(it.toDouble()) }
            )
        ) ?: 0
        if (n > 0) {
            NodeJsModuleBridge.copyUint8ArrayInto(u8, buffer, offset)
        }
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
        val u8 = NodeJsModuleBridge.toUint8Array(slice)
        return NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call5(
                rawModule,
                "writeSync",
                NodeJsModuleBridge.fromInt(fd),
                u8,
                NodeJsModuleBridge.fromInt(0),
                NodeJsModuleBridge.fromInt(slice.length),
                position?.let { NodeJsModuleBridge.fromDouble(it.toDouble()) }
            )
        ) ?: 0
    }

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "flags", NodeJsModuleBridge.fromString(options.flags))
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(options.mode))
        NodeJsModuleBridge.setProp(opts, "autoClose", NodeJsModuleBridge.fromBoolean(options.autoClose))
        NodeJsModuleBridge.setProp(opts, "start", NodeJsModuleBridge.fromDouble(options.start.toDouble()))
        options.end?.let { NodeJsModuleBridge.setProp(opts, "end", NodeJsModuleBridge.fromDouble(it.toDouble())) }
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(options.highWaterMark))
        val stream = NodeJsModuleBridge.call2(rawModule, "createReadStream", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsReadableAdapter(stream)
    }

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "flags", NodeJsModuleBridge.fromString(options.flags))
        NodeJsModuleBridge.setProp(opts, "mode", NodeJsModuleBridge.fromInt(options.mode))
        NodeJsModuleBridge.setProp(opts, "autoClose", NodeJsModuleBridge.fromBoolean(options.autoClose))
        options.start?.let { NodeJsModuleBridge.setProp(opts, "start", NodeJsModuleBridge.fromDouble(it.toDouble())) }
        NodeJsModuleBridge.setProp(opts, "highWaterMark", NodeJsModuleBridge.fromInt(options.highWaterMark))
        val stream = NodeJsModuleBridge.call2(rawModule, "createWriteStream", NodeJsModuleBridge.fromString(path), opts)!!
        return NodeJsWritableAdapter(stream)
    }

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "persistent", NodeJsModuleBridge.fromBoolean(options.persistent))
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "encoding", NodeJsModuleBridge.fromString(options.encoding.canonicalName))
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) {
            NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        }
        val rawWatcher = if (listener != null) {
            val jsListener = NodeJsModuleBridge.fn2 { eventType, fname ->
                listener(
                    KNodeFsWatchEvent(
                        eventType = NodeJsModuleBridge.asString(eventType) ?: "change",
                        filename = NodeJsModuleBridge.asString(fname)
                    )
                )
            }
            NodeJsModuleBridge.call3(rawModule, "watch", NodeJsModuleBridge.fromString(filename), opts, jsListener)!!
        } else {
            NodeJsModuleBridge.call2(rawModule, "watch", NodeJsModuleBridge.fromString(filename), opts)!!
        }
        return NativeFsWatcher(rawWatcher, sigDisp)
    }

    private fun buildRmOptions(options: KNodeFsRmOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "recursive", NodeJsModuleBridge.fromBoolean(options.recursive))
        NodeJsModuleBridge.setProp(opts, "force", NodeJsModuleBridge.fromBoolean(options.force))
        NodeJsModuleBridge.setProp(opts, "maxRetries", NodeJsModuleBridge.fromInt(options.maxRetries))
        NodeJsModuleBridge.setProp(opts, "retryDelay", NodeJsModuleBridge.fromDouble(options.retryDelayMs.toDouble()))
        return opts
    }

    private fun mapDirentArray(raw: JsAny?, fallbackParent: String): List<KNodeFsDirent> {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return emptyList()
        val len = NodeJsModuleBridge.arrayLength(raw)
        return List(len) { i ->
            val item = NodeJsModuleBridge.arrayGet(raw, i)!!
            NodeJsHelpers.mapDirent(item, fallbackParent)
        }
    }

    private class NativeFileHandle(
        private val handle: JsAny
    ) : KNodeFsFileHandle {
        private var disposedFlag = false

        override val fd: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(handle, "fd")) ?: -1

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun read(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            val temp = ByteArray(length)
            val u8 = NodeJsModuleBridge.bytesToUint8Array(temp, 0, length)
            val p = NodeJsModuleBridge.call4(
                handle,
                "read",
                u8,
                NodeJsModuleBridge.fromInt(0),
                NodeJsModuleBridge.fromInt(length),
                position?.let { NodeJsModuleBridge.fromDouble(it.toDouble()) }
            )!!
            return NodeJsModuleBridge.promiseToKNode(p) { res ->
                val bytesRead = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(res!!, "bytesRead")) ?: 0
                if (bytesRead > 0) {
                    NodeJsModuleBridge.copyUint8ArrayInto(u8, buffer, offset)
                }
                bytesRead
            }
        }

        override fun readFile(): KNodePromise<KNodeBuffer> {
            val p = NodeJsModuleBridge.call0(handle, "readFile")!!
            return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKNodeBufferAny(it) }
        }

        override fun write(buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): KNodePromise<Int> {
            val slice = buffer.subarray(offset, offset + length)
            val u8 = NodeJsModuleBridge.toUint8Array(slice)
            val p = NodeJsModuleBridge.call4(
                handle,
                "write",
                u8,
                NodeJsModuleBridge.fromInt(0),
                NodeJsModuleBridge.fromInt(slice.length),
                position?.let { NodeJsModuleBridge.fromDouble(it.toDouble()) }
            )!!
            return NodeJsModuleBridge.promiseToKNode(p) { res ->
                NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(res!!, "bytesWritten")) ?: 0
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
            val p = NodeJsModuleBridge.call0(handle, "stat")!!
            return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.mapStats(it!!) }
        }

        override fun truncate(length: Long): KNodePromise<Unit> {
            val p = NodeJsModuleBridge.call1(handle, "truncate", NodeJsModuleBridge.fromDouble(length.toDouble()))!!
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun sync(): KNodePromise<Unit> {
            val p = NodeJsModuleBridge.call0(handle, "sync")!!
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun datasync(): KNodePromise<Unit> {
            val p = NodeJsModuleBridge.call0(handle, "datasync")!!
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            val p = NodeJsModuleBridge.call0(handle, "close")!!
            return NodeJsModuleBridge.promiseToKNode(p) { Unit }
        }

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                NodeJsModuleBridge.call0(handle, "close")
            }
        }
    }

    private class NativeFsWatcher(
        private val rawWatcher: JsAny,
        private val signalDisposable: KNodeDisposable?
    ) : KNodeFsWatcher {
        private var disposedFlag = false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun onChange(listener: (KNodeFsWatchEvent) -> Unit): KNodeDisposable {
            val jsFn = NodeJsModuleBridge.fn2 { eventType, fname ->
                listener(
                    KNodeFsWatchEvent(
                        eventType = NodeJsModuleBridge.asString(eventType) ?: "change",
                        filename = NodeJsModuleBridge.asString(fname)
                    )
                )
            }
            return NodeJsHelpers.emitterListenerDisposable(rawWatcher, "change", jsFn)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawWatcher,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(rawWatcher, "close", NodeJsModuleBridge.fn0(listener))

        override fun ref(): KNodeFsWatcher {
            NodeJsModuleBridge.call0(rawWatcher, "ref")
            return this
        }

        override fun unref(): KNodeFsWatcher {
            NodeJsModuleBridge.call0(rawWatcher, "unref")
            return this
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                signalDisposable?.dispose()
                NodeJsModuleBridge.call0(rawWatcher, "close")
            }
        }

        override fun dispose() {
            close()
        }
    }
}
