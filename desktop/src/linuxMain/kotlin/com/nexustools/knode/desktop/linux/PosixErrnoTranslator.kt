@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.exception.KNodeSystemException
import kotlinx.cinterop.toKString
import platform.posix.EACCES
import platform.posix.EADDRINUSE
import platform.posix.EADDRNOTAVAIL
import platform.posix.EAFNOSUPPORT
import platform.posix.EAGAIN
import platform.posix.EBADF
import platform.posix.EBUSY
import platform.posix.ECONNABORTED
import platform.posix.ECONNREFUSED
import platform.posix.ECONNRESET
import platform.posix.EEXIST
import platform.posix.EFAULT
import platform.posix.EHOSTUNREACH
import platform.posix.EINPROGRESS
import platform.posix.EINTR
import platform.posix.EINVAL
import platform.posix.EIO
import platform.posix.EISCONN
import platform.posix.EISDIR
import platform.posix.ELOOP
import platform.posix.EMFILE
import platform.posix.ENAMETOOLONG
import platform.posix.ENETUNREACH
import platform.posix.ENFILE
import platform.posix.ENOBUFS
import platform.posix.ENOENT
import platform.posix.ENOMEM
import platform.posix.ENOSPC
import platform.posix.ENOTCONN
import platform.posix.ENOTDIR
import platform.posix.ENOTEMPTY
import platform.posix.EOPNOTSUPP
import platform.posix.EPERM
import platform.posix.EPIPE
import platform.posix.EROFS
import platform.posix.ESRCH
import platform.posix.ETIMEDOUT
import platform.posix.EWOULDBLOCK
import platform.posix.EXDEV
import platform.posix.posix_errno
import platform.posix.strerror

/**
 * Translates Linux POSIX `errno` values into canonical Node.js errno string codes
 * and [KNodeSystemException] diagnostics.
 */
object PosixErrnoTranslator {
    fun translate(err: Int): String = when (err) {
        EPERM -> "EPERM"
        ENOENT -> "ENOENT"
        ESRCH -> "ESRCH"
        EINTR -> "EINTR"
        EIO -> "EIO"
        EBADF -> "EBADF"
        EAGAIN -> "EAGAIN"
        ENOMEM -> "ENOMEM"
        EACCES -> "EACCES"
        EFAULT -> "EFAULT"
        EBUSY -> "EBUSY"
        EEXIST -> "EEXIST"
        EXDEV -> "EXDEV"
        ENOTDIR -> "ENOTDIR"
        EISDIR -> "EISDIR"
        EINVAL -> "EINVAL"
        ENFILE -> "ENFILE"
        EMFILE -> "EMFILE"
        ENOSPC -> "ENOSPC"
        EROFS -> "EROFS"
        EPIPE -> "EPIPE"
        ENAMETOOLONG -> "ENAMETOOLONG"
        ENOTEMPTY -> "ENOTEMPTY"
        ELOOP -> "ELOOP"
        EOPNOTSUPP -> "ENOTSUP"
        EAFNOSUPPORT -> "EAFNOSUPPORT"
        EADDRINUSE -> "EADDRINUSE"
        EADDRNOTAVAIL -> "EADDRNOTAVAIL"
        ENETUNREACH -> "ENETUNREACH"
        ECONNABORTED -> "ECONNABORTED"
        ECONNRESET -> "ECONNRESET"
        ENOBUFS -> "ENOBUFS"
        EISCONN -> "EISCONN"
        ENOTCONN -> "ENOTCONN"
        ETIMEDOUT -> "ETIMEDOUT"
        ECONNREFUSED -> "ECONNREFUSED"
        EHOSTUNREACH -> "EHOSTUNREACH"
        EINPROGRESS -> "EINPROGRESS"
        else -> if (err == EWOULDBLOCK) "EAGAIN" else "ERRNO_$err"
    }

    fun toSystemException(
        syscall: String,
        err: Int = posix_errno(),
        path: String? = null,
        dest: String? = null
    ): KNodeSystemException {
        val code = translate(err)
        val osMsg = strerror(err)?.toKString() ?: "errno=$err"
        val pathPart = if (path != null) ", '$path'" else ""
        val destPart = if (dest != null) " -> '$dest'" else ""
        return KNodeSystemException(
            code = code,
            errno = -err,
            syscall = syscall,
            path = path,
            dest = dest,
            message = "$code: $osMsg, $syscall$pathPart$destPart"
        )
    }
}
