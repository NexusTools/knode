package com.nexustools.knode.modules.util

import com.nexustools.knode.exception.KNodeException

/**
 * Canonical libuv/POSIX negative system error table used by `util.getSystemErrorName`
 * and `util.getSystemErrorMap`.
 */
object UtilSystemErrors {
    private val systemErrorTable: Map<Int, Pair<String, String>> = linkedMapOf(
        -1 to ("EPERM" to "operation not permitted"),
        -2 to ("ENOENT" to "no such file or directory"),
        -3 to ("ESRCH" to "no such process"),
        -4 to ("EINTR" to "interrupted system call"),
        -5 to ("EIO" to "i/o error"),
        -6 to ("ENXIO" to "no such device or address"),
        -7 to ("E2BIG" to "argument list too long"),
        -9 to ("EBADF" to "bad file descriptor"),
        -11 to ("EAGAIN" to "resource temporarily unavailable"),
        -12 to ("ENOMEM" to "not enough memory"),
        -13 to ("EACCES" to "permission denied"),
        -14 to ("EFAULT" to "bad address in system call argument"),
        -16 to ("EBUSY" to "resource busy or locked"),
        -17 to ("EEXIST" to "file already exists"),
        -18 to ("EXDEV" to "cross-device link not permitted"),
        -19 to ("ENODEV" to "no such device"),
        -20 to ("ENOTDIR" to "not a directory"),
        -21 to ("EISDIR" to "illegal operation on a directory"),
        -22 to ("EINVAL" to "invalid argument"),
        -23 to ("ENFILE" to "file table overflow"),
        -24 to ("EMFILE" to "too many open files"),
        -25 to ("ENOTTY" to "inappropriate ioctl for device"),
        -26 to ("ETXTBSY" to "text file is busy"),
        -27 to ("EFBIG" to "file too large"),
        -28 to ("ENOSPC" to "no space left on device"),
        -29 to ("ESPIPE" to "invalid seek"),
        -30 to ("EROFS" to "read-only file system"),
        -31 to ("EMLINK" to "too many links"),
        -32 to ("EPIPE" to "broken pipe"),
        -34 to ("ERANGE" to "result too large"),
        -36 to ("ENAMETOOLONG" to "name too long"),
        -39 to ("ENOTEMPTY" to "directory not empty"),
        -40 to ("ELOOP" to "too many symbolic links encountered"),
        -71 to ("EPROTO" to "protocol error"),
        -75 to ("EOVERFLOW" to "value too large for defined data type"),
        -88 to ("ENOTSOCK" to "socket operation on non-socket"),
        -89 to ("EDESTADDRREQ" to "destination address required"),
        -90 to ("EMSGSIZE" to "message too long"),
        -91 to ("EPROTOTYPE" to "protocol wrong type for socket"),
        -92 to ("ENOPROTOOPT" to "protocol not available"),
        -93 to ("EPROTONOSUPPORT" to "protocol not supported"),
        -95 to ("ENOTSUP" to "operation not supported on socket"),
        -97 to ("EAFNOSUPPORT" to "address family not supported by protocol family"),
        -98 to ("EADDRINUSE" to "address already in use"),
        -99 to ("EADDRNOTAVAIL" to "address not available"),
        -100 to ("ENETDOWN" to "network is down"),
        -101 to ("ENETUNREACH" to "network is unreachable"),
        -102 to ("ENETRESET" to "network dropped connection on reset"),
        -103 to ("ECONNABORTED" to "software caused connection abort"),
        -104 to ("ECONNRESET" to "connection reset by peer"),
        -105 to ("ENOBUFS" to "no buffer space available"),
        -106 to ("EISCONN" to "socket is already connected"),
        -107 to ("ENOTCONN" to "socket is not connected"),
        -108 to ("ESHUTDOWN" to "cannot send after transport endpoint shutdown"),
        -110 to ("ETIMEDOUT" to "connection timed out"),
        -111 to ("ECONNREFUSED" to "connection refused"),
        -112 to ("EHOSTDOWN" to "host is down"),
        -113 to ("EHOSTUNREACH" to "host is unreachable"),
        -114 to ("EALREADY" to "connection already in progress"),
        -115 to ("EINPROGRESS" to "operation now in progress"),
        -125 to ("ECANCELED" to "operation canceled"),
        -3008 to ("ENOTFOUND" to "getaddrinfo ENOTFOUND")
    )

    fun getSystemErrorName(err: Int): String {
        if (err >= 0) {
            throw KNodeException(
                message = "The value of \"err\" is out of range. It must be a negative integer. Received $err",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        return systemErrorTable[err]?.first
            ?: "Unknown system error $err"
    }

    fun getSystemErrorMap(): Map<Int, Pair<String, String>> = systemErrorTable.toMap()
}
