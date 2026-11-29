package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.promise.KNodePromise

internal interface FsWatchSession {
    fun close()
}

internal interface FsPlatformBackend {
    fun readFileSync(path: String): ByteArray
    fun writeFileSync(path: String, data: ByteArray, mode: Int)
    fun appendFileSync(path: String, data: ByteArray)
    fun accessSync(path: String, mode: Int)
    fun statSync(path: String): KNodeFsStats
    fun lstatSync(path: String): KNodeFsStats
    fun mkdirSync(path: String, mode: Int)
    fun createTempDirectorySync(candidatePath: String): Boolean
    fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent>
    fun unlinkSync(path: String)
    fun rmdirSync(path: String)
    fun renameSync(oldPath: String, newPath: String)
    fun copyFileSync(src: String, dest: String, exclusive: Boolean)
    fun symlinkSync(target: String, path: String, type: String?)
    fun readlinkSync(path: String): String
    fun realpathSync(path: String): String
    fun chmodSync(path: String, mode: Int)
    fun chownSync(path: String, uid: Int, gid: Int)
    fun truncatePathSync(path: String, length: Long)

    fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int
    fun closeSync(fd: Int)
    fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int
    fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int
    fun statFdSync(fd: Int): KNodeFsStats
    fun truncateFdSync(fd: Int, length: Long)
    fun syncFdSync(fd: Int, dataOnly: Boolean)

    fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession

    fun <T> submitAsync(work: () -> T): KNodePromise<T>
    fun sleepMsSync(ms: Long)
    fun joinPath(parent: String, child: String): String
    fun parentDirectory(path: String): String?
}
