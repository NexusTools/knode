package com.nexustools.knode.api

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:tty` module contract for terminal streams and TTY detection.
 */
interface KNodeTtyModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.TTY

    fun isatty(fd: Int): Boolean
    fun createReadStream(fd: Int): KNodeTtyReadStream
    fun createWriteStream(fd: Int): KNodeTtyWriteStream
}
