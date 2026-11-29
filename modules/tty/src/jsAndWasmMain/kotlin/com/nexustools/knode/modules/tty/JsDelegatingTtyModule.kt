package com.nexustools.knode.modules.tty

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingTtyModule : KNodeTtyModule {
    private fun delegate(): KNodeTtyModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.TTY)
        if (loaded === KNodeTty || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.TTY)
        }
        return loaded as KNodeTtyModule
    }

    override fun isatty(fd: Int): Boolean = delegate().isatty(fd)
    override fun createReadStream(fd: Int): KNodeTtyReadStream = delegate().createReadStream(fd)
    override fun createWriteStream(fd: Int): KNodeTtyWriteStream = delegate().createWriteStream(fd)
}
