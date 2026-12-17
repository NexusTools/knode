@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import kotlin.js.ExperimentalWasmJsInterop

internal var cachedNodeOs: NodeOsExternal? = null

internal inline fun nodeOsRaw(): NodeOsExternal =
    cachedNodeOs ?: loadNodeBuiltin<NodeOsExternal>("node:os").also { cachedNodeOs = it }

internal fun nodeOsLoadavg(raw: NodeOsExternal): List<Double> {
    val arr = raw.loadavg() ?: return listOf(0.0, 0.0, 0.0)
    val len = jsArrayLength(arr)
    return List(len) { i -> jsAsDouble(jsArrayGet(arr, i)) ?: 0.0 }
}

internal fun nodeOsNetworkInterfaces(raw: NodeOsExternal): Map<String, List<KNodeNetworkInterfaceInfo>> {
    val obj = raw.networkInterfaces() ?: return emptyMap()
    val keys = jsObjectKeys(obj)
    val out = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
    for (ifaceName in keys) {
        val arr = jsGetProp(obj, ifaceName) ?: continue
        val len = jsArrayLength(arr)
        val list = List(len) { i ->
            val info = castJsAny<NodeNetworkInterfaceInfoExternal>(jsArrayGet(arr, i)!!)
            KNodeNetworkInterfaceInfo(
                address = info.address ?: "",
                netmask = info.netmask ?: "",
                family = info.family ?: "",
                mac = info.mac ?: "",
                internal = info.isInternal,
                cidr = info.cidr,
                scopeid = jsAsInt(info.scopeid)
            )
        }
        out[ifaceName] = list
    }
    return out
}

internal fun nodeOsUserInfo(raw: NodeOsExternal): KNodeUserInfo {
    val obj = raw.userInfo() ?: return KNodeUserInfo(uid = -1, gid = -1, username = "", homedir = "", shell = null)
    return KNodeUserInfo(
        uid = jsAsInt(obj.uid) ?: -1,
        gid = jsAsInt(obj.gid) ?: -1,
        username = obj.username ?: "",
        homedir = obj.homedir ?: "",
        shell = obj.shell
    )
}

/**
 * 1:1 lazy wrapper over Node.js `node:os`.
 */
class NodeJsOsModule : KNodeOsModule {
    override val eol: String
        get() = nodeOsRaw().EOL ?: "\n"

    override val devNull: String
        get() = nodeOsRaw().devNull ?: "/dev/null"

    override fun arch(): String = nodeOsRaw().arch()

    override fun platform(): String = nodeOsRaw().platform()

    override fun type(): String = nodeOsRaw().type()

    override fun release(): String = nodeOsRaw().release()

    override fun version(): String = nodeOsRaw().version()

    override fun machine(): String = nodeOsRaw().machine()

    override fun endianness(): KNodeByteOrder =
        if (nodeOsRaw().endianness() == "BE") KNodeByteOrder.BIG_ENDIAN else KNodeByteOrder.LITTLE_ENDIAN

    override fun hostname(): String = nodeOsRaw().hostname()

    override fun homedir(): String = nodeOsRaw().homedir()

    override fun tmpdir(): String = nodeOsRaw().tmpdir()

    override fun freemem(): Long = nodeOsRaw().freemem().toLong()

    override fun totalmem(): Long = nodeOsRaw().totalmem().toLong()

    override fun uptime(): Double = nodeOsRaw().uptime()

    override fun loadavg(): List<Double> = nodeOsLoadavg(nodeOsRaw())

    override fun cpus(): List<KNodeCpuInfo> = osCpusFast(nodeOsRaw())

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> =
        nodeOsNetworkInterfaces(nodeOsRaw())

    override fun userInfo(): KNodeUserInfo = nodeOsUserInfo(nodeOsRaw())

    override fun getPriority(pid: Int): Int =
        mapNodeError { nodeOsRaw().getPriority(pid) }

    override fun setPriority(pid: Int, priority: Int) {
        mapNodeError { nodeOsRaw().setPriority(pid, priority) }
    }
}
