@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Direct facade over Node.js `node:fs` and `node:fs.promises`.
 */
object NodeJsDirectFs {
    fun readFile(path: String): KNodePromise<KNodeBuffer> =
        jsPromiseToKNode(nodeFsPromisesRaw().readFile(path)) { jsViewToKBuffer(it!!) }

    fun readTextFile(path: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodePromise<String> =
        if (encoding == KNodeBufferEncoding.UTF8) {
            jsPromiseToKNode(nodeFsPromisesRaw().readFile(path, "utf8")) { jsAsString(it) ?: "" }
        } else {
            jsPromiseToKNode(nodeFsPromisesRaw().readFile(path)) { jsViewToKBuffer(it!!).toString(encoding) }
        }

    fun readFileSync(path: String): KNodeBuffer =
        mapNodeError { jsViewToKBuffer(nodeFsRaw().readFileSync(path)) }

    fun readTextFileSync(path: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): String =
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { nodeFsRaw().readFileSync(path, "utf8") }
        } else {
            readFileSync(path).toString(encoding)
        }

    fun writeFile(path: String, data: KNodeBuffer, mode: Int = 0x1B6): KNodePromise<Unit> =
        jsPromiseToKNode(nodeFsPromisesRaw().writeFile(path, kBufferToJsView(data), buildFsWriteOptions(mode))) { Unit }

    fun writeTextFile(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8,
        mode: Int = 0x1B6
    ): KNodePromise<Unit> = if (encoding == KNodeBufferEncoding.UTF8) {
        jsPromiseToKNode(nodeFsPromisesRaw().writeFile(path, data, buildFsWriteOptions(mode))) { Unit }
    } else {
        writeFile(path, KNodeBuffer.from(data, encoding), mode)
    }

    fun writeFileSync(path: String, data: KNodeBuffer, mode: Int = 0x1B6) {
        mapNodeError { nodeFsRaw().writeFileSync(path, kBufferToJsView(data), buildFsWriteOptions(mode)) }
    }

    fun writeTextFileSync(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8,
        mode: Int = 0x1B6
    ) {
        if (encoding == KNodeBufferEncoding.UTF8) {
            mapNodeError { nodeFsRaw().writeFileSync(path, data, buildFsWriteOptions(mode)) }
        } else {
            writeFileSync(path, KNodeBuffer.from(data, encoding), mode)
        }
    }

    fun appendFileSync(path: String, data: KNodeBuffer) {
        mapNodeError { nodeFsRaw().appendFileSync(path, kBufferToJsView(data)) }
    }

    fun existsSync(path: String): Boolean =
        nodeFsRaw().existsSync(path)

    fun statSync(path: String): KNodeFsStats =
        fsStatSyncFast(nodeFsRaw(), path)

    fun lstatSync(path: String): KNodeFsStats =
        fsLstatSyncFast(nodeFsRaw(), path)

    fun mkdirSync(path: String, options: KNodeFsMkdirOptions = KNodeFsMkdirOptions()): String? =
        mapNodeError { nodeFsRaw().mkdirSync(path, buildFsMkdirOptions(options)) }

    fun readdirSync(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): List<String> =
        mapNodeError {
            nodeToKotlinStringList(nodeFsRaw().readdirSync(path, buildFsReaddirOptions(options, withFileTypes = false)))
        }

    fun unlinkSync(path: String) {
        mapNodeError { nodeFsRaw().unlinkSync(path) }
    }

    fun rmSync(path: String, options: KNodeFsRmOptions = KNodeFsRmOptions()) {
        mapNodeError { nodeFsRaw().rmSync(path, buildFsRmOptions(options)) }
    }

    fun mkdtempSync(prefix: String): String =
        mapNodeError { nodeFsRaw().mkdtempSync(prefix) }

    fun openSync(path: String, flags: String = "r", mode: Int = 0x1B6): Int =
        mapNodeError { nodeFsRaw().openSync(path, flags, mode) }

    fun closeSync(fd: Int) {
        mapNodeError { nodeFsRaw().closeSync(fd) }
    }

    fun readSync(
        fd: Int,
        buffer: KNodeBuffer,
        offset: Int = 0,
        length: Int = buffer.length - offset,
        position: Long? = null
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

    fun writeSync(
        fd: Int,
        buffer: KNodeBuffer,
        offset: Int = 0,
        length: Int = buffer.length - offset,
        position: Long? = null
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
}
