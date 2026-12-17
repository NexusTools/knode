package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream

/**
 * Built-in `node:tty` module implementation providing TTY detection and terminal streams.
 */
actual object KNodeTty : KNodeTtyModule {
    override fun isatty(fd: Int): Boolean {
        if (fd < 0) return false
        return PlatformTty.isatty(fd)
    }

    override fun createReadStream(fd: Int): KNodeTtyReadStream =
        NativeTtyReadStream(fd)

    override fun createWriteStream(fd: Int): KNodeTtyWriteStream =
        NativeTtyWriteStream(fd)
}
