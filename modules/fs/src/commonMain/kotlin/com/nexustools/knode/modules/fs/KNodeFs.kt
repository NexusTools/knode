package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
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

/**
 * Built-in `node:fs` module implementation backed by native OS file-system APIs across
 * JVM, Android, Windows Win32, Linux POSIX, Apple Darwin, and JS/Wasm registry targets.
 */
object KNodeFs : KNodeFsModule {
    private val delegate: KNodeFsModule by lazy { createPlatformFsModule() }

    internal fun resolveBackend(): FsPlatformBackend? = (delegate as? BasePlatformFsModule)?.backend

    val promises: KNodeFsPromises
        get() = KNodeFsPromises

    override fun readFile(path: String): KNodePromise<KNodeBuffer> = delegate.readFile(path)

    override fun readTextFile(path: String, encoding: KNodeBufferEncoding): KNodePromise<String> =
        delegate.readTextFile(path, encoding)

    override fun readFileSync(path: String): KNodeBuffer = delegate.readFileSync(path)

    override fun readTextFileSync(path: String, encoding: KNodeBufferEncoding): String =
        delegate.readTextFileSync(path, encoding)

    override fun writeFile(path: String, data: KNodeBuffer, mode: Int): KNodePromise<Unit> =
        delegate.writeFile(path, data, mode)

    override fun writeTextFile(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int): KNodePromise<Unit> =
        delegate.writeTextFile(path, data, encoding, mode)

    override fun writeFileSync(path: String, data: KNodeBuffer, mode: Int) {
        delegate.writeFileSync(path, data, mode)
    }

    override fun writeTextFileSync(path: String, data: String, encoding: KNodeBufferEncoding, mode: Int) {
        delegate.writeTextFileSync(path, data, encoding, mode)
    }

    override fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> =
        delegate.appendFile(path, data)

    override fun appendFileSync(path: String, data: KNodeBuffer) {
        delegate.appendFileSync(path, data)
    }

    override fun existsSync(path: String): Boolean = delegate.existsSync(path)

    override fun access(path: String, mode: Int): KNodePromise<Unit> = delegate.access(path, mode)

    override fun accessSync(path: String, mode: Int) {
        delegate.accessSync(path, mode)
    }

    override fun stat(path: String): KNodePromise<KNodeFsStats> = delegate.stat(path)

    override fun statSync(path: String): KNodeFsStats = delegate.statSync(path)

    override fun lstat(path: String): KNodePromise<KNodeFsStats> = delegate.lstat(path)

    override fun lstatSync(path: String): KNodeFsStats = delegate.lstatSync(path)

    override fun mkdir(path: String, options: KNodeFsMkdirOptions): KNodePromise<String?> =
        delegate.mkdir(path, options)

    override fun mkdirSync(path: String, options: KNodeFsMkdirOptions): String? =
        delegate.mkdirSync(path, options)

    override fun readdir(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<String>> =
        delegate.readdir(path, options)

    override fun readdirSync(path: String, options: KNodeFsReaddirOptions): List<String> =
        delegate.readdirSync(path, options)

    override fun readdirWithFileTypes(path: String, options: KNodeFsReaddirOptions): KNodePromise<List<KNodeFsDirent>> =
        delegate.readdirWithFileTypes(path, options)

    override fun readdirWithFileTypesSync(path: String, options: KNodeFsReaddirOptions): List<KNodeFsDirent> =
        delegate.readdirWithFileTypesSync(path, options)

    override fun unlink(path: String): KNodePromise<Unit> = delegate.unlink(path)

    override fun unlinkSync(path: String) {
        delegate.unlinkSync(path)
    }

    override fun rmdir(path: String): KNodePromise<Unit> = delegate.rmdir(path)

    override fun rmdirSync(path: String) {
        delegate.rmdirSync(path)
    }

    override fun rm(path: String, options: KNodeFsRmOptions): KNodePromise<Unit> =
        delegate.rm(path, options)

    override fun rmSync(path: String, options: KNodeFsRmOptions) {
        delegate.rmSync(path, options)
    }

    override fun rename(oldPath: String, newPath: String): KNodePromise<Unit> =
        delegate.rename(oldPath, newPath)

    override fun renameSync(oldPath: String, newPath: String) {
        delegate.renameSync(oldPath, newPath)
    }

    override fun copyFile(src: String, dest: String, mode: Int): KNodePromise<Unit> =
        delegate.copyFile(src, dest, mode)

    override fun copyFileSync(src: String, dest: String, mode: Int) {
        delegate.copyFileSync(src, dest, mode)
    }

    override fun symlink(target: String, path: String, type: String?): KNodePromise<Unit> =
        delegate.symlink(target, path, type)

    override fun symlinkSync(target: String, path: String, type: String?) {
        delegate.symlinkSync(target, path, type)
    }

    override fun readlink(path: String): KNodePromise<String> = delegate.readlink(path)

    override fun readlinkSync(path: String): String = delegate.readlinkSync(path)

    override fun realpath(path: String): KNodePromise<String> = delegate.realpath(path)

    override fun realpathSync(path: String): String = delegate.realpathSync(path)

    override fun chmod(path: String, mode: Int): KNodePromise<Unit> = delegate.chmod(path, mode)

    override fun chmodSync(path: String, mode: Int) {
        delegate.chmodSync(path, mode)
    }

    override fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> = delegate.chown(path, uid, gid)

    override fun chownSync(path: String, uid: Int, gid: Int) {
        delegate.chownSync(path, uid, gid)
    }

    override fun truncate(path: String, length: Long): KNodePromise<Unit> = delegate.truncate(path, length)

    override fun truncateSync(path: String, length: Long) {
        delegate.truncateSync(path, length)
    }

    override fun mkdtemp(prefix: String): KNodePromise<String> = delegate.mkdtemp(prefix)

    override fun mkdtempSync(prefix: String): String = delegate.mkdtempSync(prefix)

    override fun open(path: String, flags: String, mode: Int): KNodePromise<KNodeFsFileHandle> =
        delegate.open(path, flags, mode)

    override fun openSync(path: String, flags: String, mode: Int): Int = delegate.openSync(path, flags, mode)

    override fun closeSync(fd: Int) {
        delegate.closeSync(fd)
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        delegate.readSync(fd, buffer, offset, length, position)

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int =
        delegate.writeSync(fd, buffer, offset, length, position)

    override fun createReadStream(path: String, options: KNodeFsReadStreamOptions): KNodeReadable =
        delegate.createReadStream(path, options)

    override fun createWriteStream(path: String, options: KNodeFsWriteStreamOptions): KNodeWritable =
        delegate.createWriteStream(path, options)

    override fun watch(
        filename: String,
        options: KNodeFsWatchOptions,
        listener: ((KNodeFsWatchEvent) -> Unit)?
    ): KNodeFsWatcher = delegate.watch(filename, options, listener)
}
