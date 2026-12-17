@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 Web `navigator` / `performance` / `location` implementation for `node:os`.
 */
class WebOsModule : KNodeOsModule {
    override val eol: String = "\n"
    override val devNull: String = "/dev/null"

    override fun arch(): String = WebPlatformBridge.currentArch()

    override fun platform(): String = "browser"

    override fun type(): String = "Browser"

    override fun release(): String = WebPlatformBridge.navigatorPlatform()

    override fun version(): String = WebPlatformBridge.userAgent()

    override fun machine(): String = WebPlatformBridge.navigatorPlatform()

    override fun endianness(): KNodeByteOrder =
        if (WebPlatformBridge.detectEndiannessBig()) KNodeByteOrder.BIG_ENDIAN else KNodeByteOrder.LITTLE_ENDIAN

    override fun hostname(): String = WebPlatformBridge.locationHostname() ?: "localhost"

    override fun homedir(): String = "/"

    override fun tmpdir(): String = "/tmp"

    override fun freemem(): Long {
        val mem = WebPlatformBridge.performanceMemoryInfo()
        if (mem != null) return (mem.first - mem.second).coerceAtLeast(0L)
        throw KNodeUnsupportedCapabilityException("os.freemem (performance.memory unavailable in this browser)")
    }

    override fun totalmem(): Long {
        val gb = WebPlatformBridge.deviceMemoryGb()
        if (gb != null) return (gb * 1024.0 * 1024.0 * 1024.0).toLong()
        val mem = WebPlatformBridge.performanceMemoryInfo()
        if (mem != null) return mem.first
        throw KNodeUnsupportedCapabilityException("os.totalmem (navigator.deviceMemory unavailable in this browser)")
    }

    override fun uptime(): Double = WebPlatformBridge.performanceNow() / 1000.0

    override fun loadavg(): List<Double> = listOf(0.0, 0.0, 0.0)

    override fun cpus(): List<KNodeCpuInfo> {
        val count = WebPlatformBridge.hardwareConcurrency().coerceAtLeast(1)
        val model = WebPlatformBridge.userAgent()
        val times = KNodeCpuTimes(user = 0L, nice = 0L, sys = 0L, idle = 0L, irq = 0L)
        return List(count) { KNodeCpuInfo(model = model, speed = 0, times = times) }
    }

    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> =
        throw KNodeUnsupportedCapabilityException("os.networkInterfaces is not exposed in browser environments")

    override fun userInfo(): KNodeUserInfo =
        throw KNodeUnsupportedCapabilityException("os.userInfo is not exposed in browser environments")

    override fun getPriority(pid: Int): Int =
        throw KNodeUnsupportedCapabilityException("os.getPriority is not supported in browser environments")

    override fun setPriority(pid: Int, priority: Int) {
        throw KNodeUnsupportedCapabilityException("os.setPriority is not supported in browser environments")
    }
}
