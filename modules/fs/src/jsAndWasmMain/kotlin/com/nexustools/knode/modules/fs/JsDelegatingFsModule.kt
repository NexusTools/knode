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

internal object JsDelegatingFsModule : KNodeFsModule {
    private fun requireRegistered(): KNodeFsModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.FS)
        if (loaded === this || loaded === KNodeFs) {
            throw KNodeUnsupportedCapabilityException(
                capability = "fs",
                message = "node:fs requires a registered JS/Node or OPFS runtime backend"
            )
        }
        return loaded as KNodeFsModule
    }

    override fun readFile(path: String): KNodePromise<KNodeBuffer> = requireRegistered().readFile(path)
    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        requireRegistered().readTextFile(path, encoding)
    override fun readFileSync(path: String): KNodeBuffer = requireRegistered().readFileSync(path)
    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        requireRegistered().readTextFileSync(path, encoding)
    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        requireRegistered().writeFile(path, data, mode)
    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> =
        requireRegistered().writeTextFile(path, data, encoding, mode)
    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) =
        requireRegistered().writeFileSync(path, data, mode)
    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) =
        requireRegistered().writeTextFileSync(path, data, encoding, mode)
    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        requireRegistered().appendFile(path, data)
    override fun appendFileSync(path: String, data: KNodeBuffer) = requireRegistered().appendFileSync(path, data)
    override fun existsSync(path: String): Boolean = requireRegistered().existsSync(path)
    override fun access(path: String, mode: Int): KNodePromise<Unit> = requireRegistered().access(path, mode)
    override fun accessSync(path: String, mode: Int) = requireRegistered().accessSync(path, mode)
    override fun stat(path: String): KNodePromise<KNodeFsStats> = requireRegistered().stat(path)
    override fun statSync(path: String): KNodeFsStats = requireRegistered().statSync(path)
    override fun lstat(path: String): KNodePromise<KNodeFsStats> = requireRegistered().lstat(path)
    override fun lstatSync(path: String): KNodeFsStats = requireRegistered().lstatSync(path)
    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        requireRegistered().mkdir(path, options)
    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? =
        requireRegistered().mkdirSync(path, options)
    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        requireRegistered().readdir(path, options)
    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> =
        requireRegistered().readdirSync(path, options)
    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> =
        requireRegistered().readdirWithFileTypes(path, options)
    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> =
        requireRegistered().readdirWithFileTypesSync(path, options)
    override fun unlink(path: String): KNodePromise<Unit> = requireRegistered().unlink(path)
    override fun unlinkSync(path: String) = requireRegistered().unlinkSync(path)
    override fun rmdir(path: String): KNodePromise<Unit> = requireRegistered().rmdir(path)
    override fun rmdirSync(path: String) = requireRegistered().rmdirSync(path)
    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        requireRegistered().rm(path, options)
    override fun rmSync(path: String, options: KNodeFsRmOptions) = requireRegistered().rmSync(path, options)
    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        requireRegistered().rename(oldPath, newPath)
    override fun renameSync(oldPath: String, newPath: String) = requireRegistered().renameSync(oldPath, newPath)
    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        requireRegistered().copyFile(src, dest, mode)
    override fun copyFileSync(src: String, dest: String, mode: Int) =
        requireRegistered().copyFileSync(src, dest, mode)
    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        requireRegistered().symlink(target, path, type)
    override fun symlinkSync(target: String, path: String, type: String?) =
        requireRegistered().symlinkSync(target, path, type)
    override fun readlink(path: String): KNodePromise<String> = requireRegistered().readlink(path)
    override fun readlinkSync(path: String): String = requireRegistered().readlinkSync(path)
    override fun realpath(path: String): KNodePromise<String> = requireRegistered().realpath(path)
    override fun realpathSync(path: String): String = requireRegistered().realpathSync(path)
    override fun chmod(path: String, mode: Int): KNodePromise<Unit> = requireRegistered().chmod(path, mode)
    override fun chmodSync(path: String, mode: Int) = requireRegistered().chmodSync(path, mode)
    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> =
        requireRegistered().chown(path, uid, gid)
    override fun chownSync(path: String, uid: Int, gid: Int) = requireRegistered().chownSync(path, uid, gid)
    override fun truncate(path: String, length: Long): KNodePromise<Unit> =
        requireRegistered().truncate(path, length)
    override fun truncateSync(path: String, length: Long) = requireRegistered().truncateSync(path, length)
    override fun mkdtemp(prefix: String): KNodePromise<String> = requireRegistered().mkdtemp(prefix)
    override fun mkdtempSync(prefix: String): String = requireRegistered().mkdtempSync(prefix)
    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        requireRegistered().open(path, flags, mode)
    override fun openSync(path: String, flags: String, mode: Int): Int =
        requireRegistered().openSync(path, flags, mode)
    override fun closeSync(fd: Int) = requireRegistered().closeSync(fd)
    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        requireRegistered().readSync(fd, buffer, offset, length, position)
    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        requireRegistered().writeSync(fd, buffer, offset, length, position)
    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable =
        requireRegistered().createReadStream(path, options)
    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable =
        requireRegistered().createWriteStream(path, options)
    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = requireRegistered().watch(filename, options, listener)
}
