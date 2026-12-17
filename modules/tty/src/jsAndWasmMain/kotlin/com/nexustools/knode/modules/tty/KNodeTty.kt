package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:tty` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeTty : KNodeTtyModule {
    private inline fun target(): KNodeTtyModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.TTY) as KNodeTtyModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("tty")
        return resolved
    }

    override fun isatty(fd: Int): Boolean = target().isatty(fd)
    override fun createReadStream(fd: Int): KNodeTtyReadStream = target().createReadStream(fd)
    override fun createWriteStream(fd: Int): KNodeTtyWriteStream = target().createWriteStream(fd)
}
