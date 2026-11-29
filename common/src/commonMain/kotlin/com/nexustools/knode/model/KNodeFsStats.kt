package com.nexustools.knode.model

/**
 * File metadata returned by `fs.stat` / `fs.lstat`.
 */
data class KNodeFsStats(
    val isFile: Boolean,
    val isDirectory: Boolean,
    val isSymbolicLink: Boolean = false,
    val isBlockDevice: Boolean = false,
    val isCharacterDevice: Boolean = false,
    val isFifo: Boolean = false,
    val isSocket: Boolean = false,
    val dev: Long = 0L,
    val mode: Int = 0,
    val nlink: Long = 1L,
    val uid: Int = 0,
    val gid: Int = 0,
    val rdev: Long = 0L,
    val size: Long = 0L,
    val blksize: Long = 4096L,
    val blocks: Long = 0L,
    val atimeMs: Double = 0.0,
    val mtimeMs: Double = 0.0,
    val ctimeMs: Double = 0.0,
    val birthtimeMs: Double = 0.0
)
