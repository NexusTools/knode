package com.nexustools.knode.model

/**
 * Directory entry returned by `fs.readdir` with dirent metadata enabled.
 */
data class KNodeFsDirent(
    val name: String,
    val parentPath: String,
    val isFile: Boolean,
    val isDirectory: Boolean,
    val isSymbolicLink: Boolean = false,
    val isBlockDevice: Boolean = false,
    val isCharacterDevice: Boolean = false,
    val isFifo: Boolean = false,
    val isSocket: Boolean = false
)
