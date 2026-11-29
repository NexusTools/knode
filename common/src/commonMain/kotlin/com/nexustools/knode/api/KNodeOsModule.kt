package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:os` module contract exposing host system, CPU, memory, and network details.
 */
interface KNodeOsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.OS

    val eol: String
    val devNull: String

    fun arch(): String
    fun platform(): String
    fun type(): String
    fun release(): String
    fun version(): String
    fun machine(): String
    fun endianness(): KNodeByteOrder
    fun hostname(): String
    fun homedir(): String
    fun tmpdir(): String
    fun freemem(): Long
    fun totalmem(): Long
    fun uptime(): Double
    fun loadavg(): List<Double>
    fun cpus(): List<KNodeCpuInfo>
    fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>>
    fun userInfo(): KNodeUserInfo
    fun getPriority(pid: Int = 0): Int
    fun setPriority(pid: Int = 0, priority: Int)
}
