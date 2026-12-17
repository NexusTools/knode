package com.nexustools.knode.modules.os

import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeCpuInfo
import com.nexustools.knode.model.KNodeCpuTimes
import com.nexustools.knode.model.KNodeNetworkInterfaceInfo
import com.nexustools.knode.model.KNodeUserInfo
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeOsModule : KNodeOsModule {
    var lastSetPriority: Pair<Int, Int>? = null
    override val eol: String = "\r\n"
    override val devNull: String = "NUL"
    override fun arch(): String = "fake-arch"
    override fun platform(): String = "fake-plat"
    override fun type(): String = "FakeOS"
    override fun release(): String = "1.0"
    override fun version(): String = "FakeOS 1.0"
    override fun machine(): String = "fake-mach"
    override fun endianness(): KNodeByteOrder = KNodeByteOrder.BIG_ENDIAN
    override fun hostname(): String = "fake-host"
    override fun homedir(): String = "/fake-home"
    override fun tmpdir(): String = "/fake-tmp"
    override fun freemem(): Long = 1024L
    override fun totalmem(): Long = 2048L
    override fun uptime(): Double = 42.5
    override fun loadavg(): List<Double> = listOf(0.1, 0.2, 0.3)
    override fun cpus(): List<KNodeCpuInfo> = listOf(KNodeCpuInfo("fake", 1000, KNodeCpuTimes(1, 2, 3, 4, 5)))
    override fun networkInterfaces(): Map<String, List<KNodeNetworkInterfaceInfo>> = emptyMap()
    override fun userInfo(): KNodeUserInfo = KNodeUserInfo(1, 2, "fake-user", "/fake-home", "/bin/sh")
    override fun getPriority(pid: Int): Int = pid + 5
    override fun setPriority(pid: Int, priority: Int) {
        lastSetPriority = pid to priority
    }
}

@JestSuite("OsJsDelegation")
val osJsDelegationSuite = jestSuite("OsJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("OsJsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect { KNodeOs.eol }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerProvider(KNodeOsModuleProvider)
            expect { KNodeOs.platform() }.toThrow(KNodeModuleNotEnabledException::class)

            val fake = FakeOsModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.OS, fake)
            expect(KNodeOs.eol).toBe("\r\n")
            expect(KNodeOs.devNull).toBe("NUL")
            expect(KNodeOs.arch()).toBe("fake-arch")
            expect(KNodeOs.platform()).toBe("fake-plat")
            expect(KNodeOs.type()).toBe("FakeOS")
            expect(KNodeOs.release()).toBe("1.0")
            expect(KNodeOs.version()).toBe("FakeOS 1.0")
            expect(KNodeOs.machine()).toBe("fake-mach")
            expect(KNodeOs.endianness()).toBe(KNodeByteOrder.BIG_ENDIAN)
            expect(KNodeOs.hostname()).toBe("fake-host")
            expect(KNodeOs.homedir()).toBe("/fake-home")
            expect(KNodeOs.tmpdir()).toBe("/fake-tmp")
            expect(KNodeOs.freemem()).toBe(1024L)
            expect(KNodeOs.totalmem()).toBe(2048L)
            expect(KNodeOs.uptime()).toBe(42.5)
            expect(KNodeOs.loadavg()).toEqual(listOf(0.1, 0.2, 0.3))
            expect(KNodeOs.cpus().size).toBe(1)
            expect(KNodeOs.networkInterfaces()).toEqual(emptyMap<String, List<KNodeNetworkInterfaceInfo>>())
            expect(KNodeOs.userInfo().username).toBe("fake-user")
            expect(KNodeOs.getPriority(10)).toBe(15)
            KNodeOs.setPriority(10, -5)
            expect(fake.lastSetPriority).toBe(10 to -5)
        }
    }
}
