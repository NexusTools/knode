package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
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
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:fs` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeFs : KNodeFsModule {
    actual val promises: KNodeFsPromises
        get() = KNodeFsPromises

    private inline fun target(): KNodeFsModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.FS) as KNodeFsModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("fs")
        return resolved
    }

    override fun readFile(path: String): KNodePromise<KNodeBuffer> = target().readFile(path)

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        target().readTextFile(path, encoding)

    override fun readFileSync(path: String): KNodeBuffer = target().readFileSync(path)

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        target().readTextFileSync(path, encoding)

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        target().writeFile(path, data, mode)

    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> =
        target().writeTextFile(path, data, encoding, mode)

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) =
        target().writeFileSync(path, data, mode)

    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) =
        target().writeTextFileSync(path, data, encoding, mode)

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        target().appendFile(path, data)

    override fun appendFileSync(path: String, data: KNodeBuffer) = target().appendFileSync(path, data)

    override fun existsSync(path: String): Boolean = target().existsSync(path)

    override fun access(path: String, mode: Int): KNodePromise<Unit> = target().access(path, mode)

    override fun accessSync(path: String, mode: Int) = target().accessSync(path, mode)

    override fun stat(path: String): KNodePromise<KNodeFsStats> = target().stat(path)

    override fun statSync(path: String): KNodeFsStats = target().statSync(path)

    override fun lstat(path: String): KNodePromise<KNodeFsStats> = target().lstat(path)

    override fun lstatSync(path: String): KNodeFsStats = target().lstatSync(path)

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        target().mkdir(path, options)

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? =
        target().mkdirSync(path, options)

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        target().readdir(path, options)

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> =
        target().readdirSync(path, options)

    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> =
        target().readdirWithFileTypes(path, options)

    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> =
        target().readdirWithFileTypesSync(path, options)

    override fun unlink(path: String): KNodePromise<Unit> = target().unlink(path)

    override fun unlinkSync(path: String) = target().unlinkSync(path)

    override fun rmdir(path: String): KNodePromise<Unit> = target().rmdir(path)

    override fun rmdirSync(path: String) = target().rmdirSync(path)

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        target().rm(path, options)

    override fun rmSync(path: String, options: KNodeFsRmOptions) = target().rmSync(path, options)

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        target().rename(oldPath, newPath)

    override fun renameSync(oldPath: String, newPath: String) = target().renameSync(oldPath, newPath)

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        target().copyFile(src, dest, mode)

    override fun copyFileSync(src: String, dest: String, mode: Int) = target().copyFileSync(src, dest, mode)

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        target().symlink(target, path, type)

    override fun symlinkSync(target: String, path: String, type: String?) = target().symlinkSync(target, path, type)

    override fun readlink(path: String): KNodePromise<String> = target().readlink(path)

    override fun readlinkSync(path: String): String = target().readlinkSync(path)

    override fun realpath(path: String): KNodePromise<String> = target().realpath(path)

    override fun realpathSync(path: String): String = target().realpathSync(path)

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> = target().chmod(path, mode)

    override fun chmodSync(path: String, mode: Int) = target().chmodSync(path, mode)

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        target().chown(path, uid, gid)

    override fun chownSync(path: String, uid: Int, gid: Int) = target().chownSync(path, uid, gid)

    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        target().truncate(path, length)

    override fun truncateSync(path: String, length: Long) = target().truncateSync(path, length)

    override fun mkdtemp(prefix: String): KNodePromise<String> = target().mkdtemp(prefix)

    override fun mkdtempSync(prefix: String): String = target().mkdtempSync(prefix)

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        target().open(path, flags, mode)

    override fun openSync(path: String, flags: String, mode: Int): Int =
        target().openSync(path, flags, mode)

    override fun closeSync(fd: Int) = target().closeSync(fd)

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        target().readSync(fd, buffer, offset, length, position)

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        target().writeSync(fd, buffer, offset, length, position)

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable =
        target().createReadStream(path, options)

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable =
        target().createWriteStream(path, options)

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = target().watch(filename, options, listener)
}
