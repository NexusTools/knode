package com.nexustools.knode.ftp.server

import com.nexustools.knode.ftp.common.FtpFileEntry
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable

/**
 * Virtual filesystem Service Provider Interface backing [FtpServer].
 */
interface FtpFilesystem {
    suspend fun resolvePath(cwd: String, target: String): String
    suspend fun stat(path: String): FtpFileEntry?
    suspend fun list(path: String): List<FtpFileEntry>
    suspend fun openRead(path: String, offset: Long = 0L): KNodeReadable
    suspend fun openWrite(path: String, offset: Long = 0L, append: Boolean = false): KNodeWritable
    suspend fun mkdir(path: String): Boolean
    suspend fun rmdir(path: String): Boolean
    suspend fun delete(path: String): Boolean
    suspend fun rename(fromPath: String, toPath: String): Boolean
    suspend fun chmod(path: String, mode: Int): Boolean
}
