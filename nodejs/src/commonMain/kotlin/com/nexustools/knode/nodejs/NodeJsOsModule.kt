@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo

/**
 * 1:1 lazy wrapper over Node.js `node:os`.
 */
class NodeJsOsModule : KNodeOsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:os")
    }

    override val eol: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawModule, "EOL")) ?: "\n"

    override val devNull: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawModule, "devNull")) ?: "/dev/null"

    override fun arch(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "arch")) ?: ""

    override fun platform(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "platform")) ?: ""

    override fun type(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "type")) ?: ""

    override fun release(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "release")) ?: ""

    override fun version(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "version")) ?: ""

    override fun machine(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "machine")) ?: ""

    override fun endianness(): KNodeByteOrder {
        val raw = NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "endianness")) ?: "LE"
        return if (raw == "BE") KNodeByteOrder.BIG_ENDIAN else KNodeByteOrder.LITTLE_ENDIAN
    }

    override fun hostname(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "hostname")) ?: ""

    override fun homedir(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "homedir")) ?: ""

    override fun tmpdir(): String =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(rawModule, "tmpdir")) ?: ""

    override fun freemem(): Long =
        NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(rawModule, "freemem"))?.toLong() ?: 0L

    override fun totalmem(): Long =
        NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(rawModule, "totalmem"))?.toLong() ?: 0L

    override fun uptime(): Double =
        NodeJsModuleBridge.asDouble(NodeJsModuleBridge.call0(rawModule, "uptime")) ?: 0.0

    override fun loadavg(): List<Double> {
        val arr = NodeJsModuleBridge.call0(rawModule, "loadavg") ?: return listOf(0.0, 0.0, 0.0)
        val len = NodeJsModuleBridge.arrayLength(arr)
        return List(len) { i -> NodeJsModuleBridge.asDouble(NodeJsModuleBridge.arrayGet(arr, i)) ?: 0.0 }
    }

    override fun cpus(): List<KNodeCpuInfo> {
        val arr = NodeJsModuleBridge.call0(rawModule, "cpus") ?: return emptyList()
        val len = NodeJsModuleBridge.arrayLength(arr)
        return List(len) { i ->
            val entry = NodeJsModuleBridge.arrayGet(arr, i) ?: NodeJsModuleBridge.newObject()
            val timesObj = NodeJsModuleBridge.getProp(entry, "times") ?: NodeJsModuleBridge.newObject()
            KNodeCpuInfo(
                model = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(entry, "model")) ?: "",
                speed = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(entry, "speed")) ?: 0,
                times = KNodeCpuTimes(
                    user = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(timesObj, "user"))?.toLong() ?: 0L,
                    nice = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(timesObj, "nice"))?.toLong() ?: 0L,
                    sys = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(timesObj, "sys"))?.toLong() ?: 0L,
                    idle = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(timesObj, "idle"))?.toLong() ?: 0L,
                    irq = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(timesObj, "irq"))?.toLong() ?: 0L
                )
            )
        }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> {
        val obj = NodeJsModuleBridge.call0(rawModule, "networkInterfaces") ?: return emptyMap()
        val keys = NodeJsModuleBridge.objectKeys(obj)
        val out = linkedMapOf<String, List<KNodeNetworkInterfaceInfo>>()
        for (ifaceName in keys) {
            val arr = NodeJsModuleBridge.getProp(obj, ifaceName) ?: continue
            val len = NodeJsModuleBridge.arrayLength(arr)
            val list = List(len) { i ->
                val info = NodeJsModuleBridge.arrayGet(arr, i) ?: NodeJsModuleBridge.newObject()
                KNodeNetworkInterfaceInfo(
                    address = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "address")) ?: "",
                    netmask = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "netmask")) ?: "",
                    family = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "family")) ?: "",
                    mac = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "mac")) ?: "",
                    internal = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(info, "internal")) ?: false,
                    cidr = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "cidr")),
                    scopeid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(info, "scopeid"))
                )
            }
            out[ifaceName] = list
        }
        return out
    }

    override fun userInfo(): KNodeUserInfo {
        val obj = NodeJsModuleBridge.call0(rawModule, "userInfo") ?: NodeJsModuleBridge.newObject()
        return KNodeUserInfo(
            uid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "uid")) ?: -1,
            gid = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "gid")) ?: -1,
            username = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "username")) ?: "",
            homedir = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "homedir")) ?: "",
            shell = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "shell"))
        )
    }

    override fun getPriority(pid: Int): Int =
        NodeJsModuleBridge.asInt(
            NodeJsModuleBridge.call1(rawModule, "getPriority", NodeJsModuleBridge.fromInt(pid))
        ) ?: 0

    override fun setPriority(pid: Int, priority: Int) {
        NodeJsModuleBridge.call2(
            rawModule,
            "setPriority",
            NodeJsModuleBridge.fromInt(pid),
            NodeJsModuleBridge.fromInt(priority)
        )
    }
}
