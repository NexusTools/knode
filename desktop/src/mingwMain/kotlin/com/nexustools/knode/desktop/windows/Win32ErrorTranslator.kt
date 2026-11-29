@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.exception.KNodeSystemException
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.ERROR_BROKEN_PIPE
import platform.windows.ERROR_DIRECTORY
import platform.windows.ERROR_DIR_NOT_EMPTY
import platform.windows.ERROR_FILE_EXISTS
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_INVALID_HANDLE
import platform.windows.ERROR_INVALID_PARAMETER
import platform.windows.ERROR_NOT_ENOUGH_MEMORY
import platform.windows.ERROR_PATH_NOT_FOUND
import platform.windows.ERROR_SHARING_VIOLATION
import platform.windows.ERROR_TOO_MANY_OPEN_FILES
import platform.windows.FORMAT_MESSAGE_FROM_SYSTEM
import platform.windows.FORMAT_MESSAGE_IGNORE_INSERTS
import platform.windows.FormatMessageW
import platform.windows.GetLastError
import platform.windows.WSAEADDRINUSE
import platform.windows.WSAECONNREFUSED
import platform.windows.WSAETIMEDOUT

/**
 * Translates Win32 `GetLastError()` and Winsock `WSAGetLastError()` codes into
 * canonical Node.js errno string codes (`ENOENT`, `EACCES`, etc.) and [KNodeSystemException]s.
 */
object Win32ErrorTranslator {
    private const val ERROR_PIPE_BUSY = 231
    private const val ERROR_NO_DATA = 232
    private const val ERROR_ENVVAR_NOT_FOUND = 203
    private const val ERROR_PRIVILEGE_NOT_HELD = 1314
    private const val WSAEACCES = 10013
    private const val WSAEFAULT = 10014
    private const val WSAEINVAL = 10022
    private const val WSAEMFILE = 10024
    private const val WSAEWOULDBLOCK = 10035
    private const val WSAEINPROGRESS = 10036
    private const val WSAEADDRNOTAVAIL = 10049
    private const val WSAENETUNREACH = 10051
    private const val WSAECONNABORTED = 10053
    private const val WSAECONNRESET = 10054
    private const val WSAENOBUFS = 10055
    private const val WSAEISCONN = 10056
    private const val WSAENOTCONN = 10057
    private const val WSAEHOSTUNREACH = 10065

    fun translate(win32Error: UInt): String = translate(win32Error.toInt())

    fun translate(win32Error: Int): String = when (win32Error) {
        0 -> "OK"
        ERROR_FILE_NOT_FOUND, ERROR_PATH_NOT_FOUND, ERROR_ENVVAR_NOT_FOUND -> "ENOENT"
        ERROR_TOO_MANY_OPEN_FILES, WSAEMFILE -> "EMFILE"
        ERROR_ACCESS_DENIED, ERROR_SHARING_VIOLATION, ERROR_PRIVILEGE_NOT_HELD, WSAEACCES -> "EACCES"
        ERROR_INVALID_HANDLE -> "EBADF"
        ERROR_NOT_ENOUGH_MEMORY, WSAENOBUFS -> "ENOMEM"
        ERROR_INVALID_PARAMETER, WSAEINVAL -> "EINVAL"
        ERROR_BROKEN_PIPE, ERROR_NO_DATA -> "EPIPE"
        ERROR_PIPE_BUSY -> "EBUSY"
        ERROR_DIR_NOT_EMPTY -> "ENOTEMPTY"
        ERROR_FILE_EXISTS, ERROR_ALREADY_EXISTS -> "EEXIST"
        ERROR_DIRECTORY -> "ENOTDIR"
        WSAEFAULT -> "EFAULT"
        WSAEWOULDBLOCK -> "EAGAIN"
        WSAEINPROGRESS -> "EINPROGRESS"
        WSAEADDRINUSE -> "EADDRINUSE"
        WSAEADDRNOTAVAIL -> "EADDRNOTAVAIL"
        WSAENETUNREACH -> "ENETUNREACH"
        WSAECONNABORTED -> "ECONNABORTED"
        WSAECONNRESET -> "ECONNRESET"
        WSAEISCONN -> "EISCONN"
        WSAENOTCONN -> "ENOTCONN"
        WSAETIMEDOUT -> "ETIMEDOUT"
        WSAECONNREFUSED -> "ECONNREFUSED"
        WSAEHOSTUNREACH -> "EHOSTUNREACH"
        else -> "WIN32_$win32Error"
    }

    fun formatMessage(win32Error: UInt): String {
        return memScoped {
            val buf = allocArray<UShortVar>(512)
            val len = FormatMessageW(
                dwFlags = (FORMAT_MESSAGE_FROM_SYSTEM or FORMAT_MESSAGE_IGNORE_INSERTS).toUInt(),
                lpSource = null,
                dwMessageId = win32Error,
                dwLanguageId = 0u,
                lpBuffer = buf,
                nSize = 512u,
                Arguments = null
            )
            if (len > 0u) {
                buf.toKString().trimEnd('\r', '\n', ' ')
            } else {
                "Win32 error $win32Error"
            }
        }
    }

    fun toSystemException(
        syscall: String,
        win32Error: UInt = GetLastError(),
        path: String? = null,
        dest: String? = null
    ): KNodeSystemException {
        val code = translate(win32Error)
        val osMsg = formatMessage(win32Error)
        val pathPart = if (path != null) ", '$path'" else ""
        val destPart = if (dest != null) " -> '$dest'" else ""
        return KNodeSystemException(
            code = code,
            errno = -win32Error.toInt(),
            syscall = syscall,
            path = path,
            dest = dest,
            message = "$code: $osMsg, $syscall$pathPart$destPart"
        )
    }
}
