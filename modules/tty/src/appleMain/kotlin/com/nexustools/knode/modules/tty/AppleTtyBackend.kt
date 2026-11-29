@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodeProcess
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.launch
import platform.posix.ECHO
import platform.posix.ICANON
import platform.posix.ICRNL
import platform.posix.ISIG
import platform.posix.IXON
import platform.posix.OPOST
import platform.posix.TCSANOW
import platform.posix.TIOCGWINSZ
import platform.posix.ioctl
import platform.posix.isatty
import platform.posix.posix_errno
import platform.posix.read
import platform.posix.strerror
import platform.posix.tcgetattr
import platform.posix.tcsetattr
import platform.posix.termios
import platform.posix.winsize
import platform.posix.write

internal class AppleTtyBackend : TtyPlatformBackend {
    override fun isatty(fd: Int): Boolean =
        fd >= 0 && platform.posix.isatty(fd) != 0

    override fun getWindowSize(fd: Int): Pair<Int, Int> {
        memScoped {
            val ws = alloc<winsize>()
            if (ioctl(fd, TIOCGWINSZ.convert(), ws.ptr) == 0 && ws.ws_col.toInt() > 0 && ws.ws_row.toInt() > 0) {
                return ws.ws_col.toInt() to ws.ws_row.toInt()
            }
        }
        val cols = KNodeProcess.env["COLUMNS"]?.toIntOrNull()?.takeIf { it > 0 } ?: 80
        val rows = KNodeProcess.env["LINES"]?.toIntOrNull()?.takeIf { it > 0 } ?: 24
        return cols to rows
    }

    override fun setRawMode(fd: Int, mode: Boolean) {
        if (!isatty(fd)) {
            throw KNodeSystemException(code = "ENOTTY", errno = -25, syscall = "tcgetattr", message = "ENOTTY: not a tty fd=$fd")
        }
        memScoped {
            val tio = alloc<termios>()
            if (tcgetattr(fd, tio.ptr) != 0) {
                val err = posix_errno()
                throw KNodeSystemException("ERRNO_$err", -err, "tcgetattr", message = strerror(err)?.toKString() ?: "tcgetattr failed")
            }
            if (mode) {
                tio.c_iflag = tio.c_iflag and (IXON or ICRNL).inv().toULong()
                tio.c_oflag = tio.c_oflag and OPOST.inv().toULong()
                tio.c_lflag = tio.c_lflag and (ECHO or ICANON or ISIG).inv().toULong()
            } else {
                tio.c_iflag = tio.c_iflag or (IXON or ICRNL).toULong()
                tio.c_oflag = tio.c_oflag or OPOST.toULong()
                tio.c_lflag = tio.c_lflag or (ECHO or ICANON or ISIG).toULong()
            }
            if (tcsetattr(fd, TCSANOW, tio.ptr) != 0) {
                val err = posix_errno()
                throw KNodeSystemException("ERRNO_$err", -err, "tcsetattr", message = strerror(err)?.toKString() ?: "tcsetattr failed")
            }
        }
    }

    override fun writeToFd(fd: Int, data: ByteArray) {
        if (data.isEmpty()) return
        var off = 0
        data.usePinned { pinned ->
            while (off < data.size) {
                val n = write(fd, pinned.addressOf(off), (data.size - off).convert()).toInt()
                if (n < 0) {
                    val err = posix_errno()
                    throw KNodeSystemException("ERRNO_$err", -err, "write", message = strerror(err)?.toKString() ?: "write failed")
                }
                off += n
            }
        }
    }

    override fun startReadFd(fd: Int, onChunk: (ByteArray?) -> Unit): KNodeDisposable? {
        var cancelled = false
        val job = KNodeIoDispatcher.shared.scope.launch {
            val buf = ByteArray(4096)
            while (!cancelled) {
                val n = buf.usePinned { pinned ->
                    read(fd, pinned.addressOf(0), buf.size.convert()).toInt()
                }
                if (n <= 0) {
                    onChunk(null)
                    break
                }
                onChunk(buf.copyOf(n))
            }
        }
        return object : KNodeDisposable {
            override val isDisposed: Boolean get() = cancelled
            override fun dispose() {
                cancelled = true
                job.cancel()
            }
        }
    }
}
