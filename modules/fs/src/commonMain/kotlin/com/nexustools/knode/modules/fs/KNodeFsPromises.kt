package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsFileHandle
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible `node:fs/promises` async file-system surface delegating to [KNodeFs].
 */
object KNodeFsPromises {
    val constants: KNodeFsConstants
        get() = KNodeFsConstants

    fun readFile(path: String): KNodePromise<KNodeBuffer> = KNodeFs.readFile(path)

    fun readTextFile(path: String, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodePromise<String> =
        KNodeFs.readTextFile(path, encoding)

    fun writeFile(path: String, data: KNodeBuffer, mode: Int = 0x1B6): KNodePromise<Unit> =
        KNodeFs.writeFile(path, data, mode)

    fun writeTextFile(
        path: String,
        data: String,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8,
        mode: Int = 0x1B6
    ): KNodePromise<Unit> = KNodeFs.writeTextFile(path, data, encoding, mode)

    fun appendFile(path: String, data: KNodeBuffer): KNodePromise<Unit> = KNodeFs.appendFile(path, data)

    fun access(path: String, mode: Int = KNodeFsConstants.F_OK): KNodePromise<Unit> = KNodeFs.access(path, mode)

    fun stat(path: String): KNodePromise<KNodeFsStats> = KNodeFs.stat(path)

    fun lstat(path: String): KNodePromise<KNodeFsStats> = KNodeFs.lstat(path)

    fun mkdir(path: String, options: KNodeFsMkdirOptions = KNodeFsMkdirOptions()): KNodePromise<String?> =
        KNodeFs.mkdir(path, options)

    fun readdir(path: String, options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()): KNodePromise<List<String>> =
        KNodeFs.readdir(path, options)

    fun readdirWithFileTypes(
        path: String,
        options: KNodeFsReaddirOptions = KNodeFsReaddirOptions()
    ): KNodePromise<List<KNodeFsDirent>> = KNodeFs.readdirWithFileTypes(path, options)

    fun unlink(path: String): KNodePromise<Unit> = KNodeFs.unlink(path)

    fun rmdir(path: String): KNodePromise<Unit> = KNodeFs.rmdir(path)

    fun rm(path: String, options: KNodeFsRmOptions = KNodeFsRmOptions()): KNodePromise<Unit> = KNodeFs.rm(path, options)

    fun rename(oldPath: String, newPath: String): KNodePromise<Unit> = KNodeFs.rename(oldPath, newPath)

    fun copyFile(src: String, dest: String, mode: Int = 0): KNodePromise<Unit> = KNodeFs.copyFile(src, dest, mode)

    fun symlink(target: String, path: String, type: String? = null): KNodePromise<Unit> =
        KNodeFs.symlink(target, path, type)

    fun readlink(path: String): KNodePromise<String> = KNodeFs.readlink(path)

    fun realpath(path: String): KNodePromise<String> = KNodeFs.realpath(path)

    fun chmod(path: String, mode: Int): KNodePromise<Unit> = KNodeFs.chmod(path, mode)

    fun chown(path: String, uid: Int, gid: Int): KNodePromise<Unit> = KNodeFs.chown(path, uid, gid)

    fun truncate(path: String, length: Long = 0L): KNodePromise<Unit> = KNodeFs.truncate(path, length)

    fun mkdtemp(prefix: String): KNodePromise<String> = KNodeFs.mkdtemp(prefix)

    fun open(path: String, flags: String = "r", mode: Int = 0x1B6): KNodePromise<KNodeFsFileHandle> =
        KNodeFs.open(path, flags, mode)
}
