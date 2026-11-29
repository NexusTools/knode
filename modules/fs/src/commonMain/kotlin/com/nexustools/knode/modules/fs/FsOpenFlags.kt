package com.nexustools.knode.modules.fs

import com.nexustools.knode.exception.KNodeException

internal data class FsOpenFlags(
    val read: Boolean,
    val write: Boolean,
    val create: Boolean,
    val exclusive: Boolean,
    val truncate: Boolean,
    val append: Boolean
) {
    companion object {
        fun parse(flags: String): FsOpenFlags = when (flags) {
            "r" -> FsOpenFlags(read = true, write = false, create = false, exclusive = false, truncate = false, append = false)
            "rs", "sr" -> FsOpenFlags(read = true, write = false, create = false, exclusive = false, truncate = false, append = false)
            "r+" -> FsOpenFlags(read = true, write = true, create = false, exclusive = false, truncate = false, append = false)
            "rs+", "sr+" -> FsOpenFlags(read = true, write = true, create = false, exclusive = false, truncate = false, append = false)
            "w" -> FsOpenFlags(read = false, write = true, create = true, exclusive = false, truncate = true, append = false)
            "wx", "xw" -> FsOpenFlags(read = false, write = true, create = true, exclusive = true, truncate = true, append = false)
            "w+" -> FsOpenFlags(read = true, write = true, create = true, exclusive = false, truncate = true, append = false)
            "wx+", "xw+" -> FsOpenFlags(read = true, write = true, create = true, exclusive = true, truncate = true, append = false)
            "a" -> FsOpenFlags(read = false, write = true, create = true, exclusive = false, truncate = false, append = true)
            "ax", "xa" -> FsOpenFlags(read = false, write = true, create = true, exclusive = true, truncate = false, append = true)
            "a+" -> FsOpenFlags(read = true, write = true, create = true, exclusive = false, truncate = false, append = true)
            "ax+", "xa+" -> FsOpenFlags(read = true, write = true, create = true, exclusive = true, truncate = false, append = true)
            else -> throw KNodeException("Unknown file open flag: $flags", code = "ERR_INVALID_ARG_VALUE")
        }
    }
}
