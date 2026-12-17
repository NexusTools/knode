@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import kotlin.js.ExperimentalWasmJsInterop

/**
 * Direct facade over Node.js `node:os`.
 */
object NodeJsDirectOs {
    val eol: String
        get() = nodeOsRaw().EOL ?: "\n"

    val devNull: String
        get() = nodeOsRaw().devNull ?: "/dev/null"

    fun arch(): String = nodeOsRaw().arch()

    fun platform(): String = nodeOsRaw().platform()

    fun type(): String = nodeOsRaw().type()

    fun release(): String = nodeOsRaw().release()

    fun version(): String = nodeOsRaw().version()

    fun machine(): String = nodeOsRaw().machine()

    fun endianness(): KNodeByteOrder =
        if (nodeOsRaw().endianness() == "BE") KNodeByteOrder.BIG_ENDIAN else KNodeByteOrder.LITTLE_ENDIAN

    fun hostname(): String = nodeOsRaw().hostname()

    fun homedir(): String = nodeOsRaw().homedir()

    fun tmpdir(): String = nodeOsRaw().tmpdir()

    fun freemem(): Long = nodeOsRaw().freemem().toLong()

    fun totalmem(): Long = nodeOsRaw().totalmem().toLong()

    fun uptime(): Double = nodeOsRaw().uptime()

    fun loadavg(): List<Double> = nodeOsLoadavg(nodeOsRaw())

    fun cpus(): List<KNodeCpuInfo> = osCpusFast(nodeOsRaw())

    fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> =
        nodeOsNetworkInterfaces(nodeOsRaw())

    fun userInfo(): KNodeUserInfo = nodeOsUserInfo(nodeOsRaw())
}
