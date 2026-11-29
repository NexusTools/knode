package com.nexustools.knode.ftp.common

/**
 * Unified directory entry parsed from RFC 3659 `MLSD`/`MLST`, UNIX `ls -l`, or DOS `LIST`.
 */
data class FtpFileEntry(
    val name: String,
    val type: FtpFileType,
    val size: Long = 0L,
    val modifiedAt: Long? = null,
    val modifiedAtRaw: String? = null,
    val permissions: String? = null,
    val owner: String? = null,
    val group: String? = null,
    val symlinkTarget: String? = null,
    val facts: Map<String, String> = emptyMap()
) {
    val isDirectory: Boolean
        get() = type == FtpFileType.DIRECTORY || type == FtpFileType.CURRENT_DIR || type == FtpFileType.PARENT_DIR

    val isFile: Boolean
        get() = type == FtpFileType.FILE

    val isSymlink: Boolean
        get() = type == FtpFileType.SYMLINK
}
