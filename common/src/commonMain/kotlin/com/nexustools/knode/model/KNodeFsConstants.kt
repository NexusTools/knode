package com.nexustools.knode.model

/**
 * Standard POSIX / Node.js `fs.constants` flags.
 */
object KNodeFsConstants {
    const val F_OK: Int = 0
    const val X_OK: Int = 1
    const val W_OK: Int = 2
    const val R_OK: Int = 4

    const val COPYFILE_EXCL: Int = 1
    const val COPYFILE_FICLONE: Int = 2
    const val COPYFILE_FICLONE_FORCE: Int = 4

    const val O_RDONLY: Int = 0
    const val O_WRONLY: Int = 1
    const val O_RDWR: Int = 2
    const val O_CREAT: Int = 64
    const val O_EXCL: Int = 128
    const val O_TRUNC: Int = 512
    const val O_APPEND: Int = 1024
}
