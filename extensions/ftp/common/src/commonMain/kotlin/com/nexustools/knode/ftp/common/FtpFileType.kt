package com.nexustools.knode.ftp.common

/**
 * Entry type parsed from `MLSD`, `MLST`, UNIX `ls -l`, or DOS directory listings.
 */
enum class FtpFileType {
    FILE,
    DIRECTORY,
    SYMLINK,
    CURRENT_DIR,
    PARENT_DIR,
    UNKNOWN
}
