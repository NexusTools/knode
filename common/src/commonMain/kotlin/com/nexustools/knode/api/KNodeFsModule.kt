package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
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
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:fs` module contract providing async [KNodePromise], sync, stream, and watch operations.
 */
interface KNodeFsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.FS

    val constants: KNodeFsConstants
        get() = KNodeFsConstants

    fun readFile(path: String): KNodePromise<KNodeBuffer>
    fun readTextFile(path: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodePromise<String>
    fun readFileSync(path: String): KNodeBuffer
    fun readTextFileSync(path: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): String

    fun writeFile(path: String, data: KNodeBuffer, mode: Int = 0x1B6): KNodePromise<Unit>
    fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8, mode: Int = 0x1B6): KNodePromise<Unit>
    fun writeFileSync(path: String, data: KNodeBuffer, mode: Int = 0x1B6)
    fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8, mode: Int = 0x1B6)

    fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit>
    fun appendFileSync(path: String, data: KNodeBuffer)

    fun existsSync(path: String): Boolean
    fun access(path: String, mode: Int = KNodeFsConstants.F_OK): KNodePromise<Unit>
    fun accessSync(path: String, mode: Int = KNodeFsConstants.F_OK)

    fun stat(path: String): KNodePromise<KNodeFsStats>
    fun statSync(path: String): KNodeFsStats
    fun lstat(path: String): KNodePromise<KNodeFsStats>
    fun lstatSync(path: String): KNodeFsStats

    fun mkdir(path: String, options: KNodeFsMkdirOptions = KNodeFsMkdirOptions()): KNodePromise<String?>
    fun mkdirSync(path: String, options: KNodeFsMkdirOptions = KNodeFsMkdirOptions()): String?

    fun readdir(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): KNodePromise<List<String>>
    fun readdirSync(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): List<String>
    fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): KNodePromise<List<KNodeFsDirent>>
    fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): List<KNodeFsDirent>

    fun unlink(path: String): KNodePromise<Unit>
    fun unlinkSync(path: String)
    fun rmdir(path: String): KNodePromise<Unit>
    fun rmdirSync(path: String)
    fun rm(path: String, options: KNodeFsRmOptions = KNodeFsRmOptions()): KNodePromise<Unit>
    fun rmSync(path: String, options: KNodeFsRmOptions = KNodeFsRmOptions())

    fun rename(oldPath: String, newPath: String): KNodePromise<Unit>
    fun renameSync(oldPath: String, newPath: String)
    fun copyFile(src: String, dest: String, mode: Int = 0): KNodePromise<Unit>
    fun copyFileSync(src: String, dest: String, mode: Int = 0)

    fun symlink(target: String, path: String, type: String? = null): KNodePromise<Unit>
    fun symlinkSync(target: String, path: String, type: String? = null)
    fun readlink(path: String): KNodePromise<String>
    fun readlinkSync(path: String): String
    fun realpath(path: String): KNodePromise<String>
    fun realpathSync(path: String): String

    fun chmod(path: String, mode: Int): KNodePromise<Unit>
    fun chmodSync(path: String, mode: Int)
    fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit>
    fun chownSync(path: String, uid: Int, gid: Int)
    fun truncate(path: String, length: Long = 0L): KNodePromise<Unit>
    fun truncateSync(path: String, length: Long = 0L)
    fun mkdtemp(prefix: String): KNodePromise<String>
    fun mkdtempSync(prefix: String): String

    fun open(path: String, flags: String = "r", mode: Int = 0x1B6): KNodePromise<KNodeFsFileHandle>
    fun openSync(path: String, flags: String = "r", mode: Int = 0x1B6): Int
    fun closeSync(fd: Int)
    fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int = 0, length: Int = buffer.length - offset, position: Long? = null): Int
    fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int = 0, length: Int = buffer.length - offset, position: Long? = null): Int

    fun createReadStream(path: String, options: KNodeFsReadStreamOptions = KNodeFsReadStreamOptions()): KNodeReadable
    fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions = KNodeFsWriteStreamOptions()): KNodeWritable
    fun watch(filename: String, options: KNodeFsWatchOptions = KNodeFsWatchOptions(), listener: ((KNodeFsWatchEvent) -> Unit)? = null): KNodeFsWatcher
}
