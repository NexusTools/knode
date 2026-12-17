package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:os` entry point delegating to the registered Node.js or Web implementation.
 */
actual object KNodeOs : KNodeOsModule {
    private fun delegate(): KNodeOsModule {
        val loaded = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.OS)
        if (loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.OS)
        }
        return loaded as KNodeOsModule
    }

    override val eol: String
        get() = delegate().eol
    override val devNull: String
        get() = delegate().devNull

    override fun arch(): String = delegate().arch()
    override fun platform(): String = delegate().platform()
    override fun type(): String = delegate().type()
    override fun release(): String = delegate().release()
    override fun version(): String = delegate().version()
    override fun machine(): String = delegate().machine()
    override fun endianness(): KNodeByteOrder = delegate().endianness()
    override fun hostname(): String = delegate().hostname()
    override fun homedir(): String = delegate().homedir()
    override fun tmpdir(): String = delegate().tmpdir()
    override fun freemem(): Long = delegate().freemem()
    override fun totalmem(): Long = delegate().totalmem()
    override fun uptime(): Double = delegate().uptime()
    override fun loadavg(): List<Double> = delegate().loadavg()
    override fun cpus(): List<KNodeCpuInfo> = delegate().cpus()
    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> = delegate().networkInterfaces()
    override fun userInfo(): KNodeUserInfo = delegate().userInfo()
    override fun getPriority(pid: Int): Int = delegate().getPriority(pid)
    override fun setPriority(pid: Int, priority: Int) = delegate().setPriority(pid, priority)
}
