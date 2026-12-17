@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.dns

import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.EINTR
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.open
import platform.posix.posix_errno
import platform.posix.read

internal actual fun randomDnsQueryId(): Int {
    val fd = open("/dev/urandom", O_RDONLY)
    if (fd < 0) throw PosixErrnoTranslator.toSystemException("open")
    val bytes = ByteArray(2)
    try {
        while (true) {
            var off = 0
            bytes.usePinned { pin ->
                while (off < 2) {
                    val n = read(fd, pin.addressOf(off), (2 - off).convert()).toInt()
                    if (n < 0) {
                        if (posix_errno() == EINTR) continue
                        throw PosixErrnoTranslator.toSystemException("read")
                    }
                    if (n == 0) throw PosixErrnoTranslator.toSystemException("read")
                    off += n
                }
            }
            val id = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
            if (id != 0) return id
        }
    } finally {
        close(fd)
    }
}
