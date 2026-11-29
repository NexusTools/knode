package com.nexustools.knode.conformance

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("ProcessConformance")
val processConformanceSpec = jestSuite("ProcessConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeProcess.removeAllListeners("beforeExit")
        KNodeProcess.removeAllListeners("exit")
        KNodeModuleRegistry.clear()
    }

    describe("process edge cases mirrored from test-process-*.js") {
        it("exposes version, versions, platform, arch, pid, env mutations, hrtime, uptime, and memoryUsage") {
            expect(KNodeProcess.version).toMatch(Regex("^v\\d+\\.\\d+\\.\\d+"))
            expect(KNodeProcess.versions["node"]).toBeNotNull()
            expect(KNodeProcess.platform.isNotBlank()).toBe(true)
            expect(KNodeProcess.arch.isNotBlank()).toBe(true)
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.ppid).toBeGreaterThanOrEqual(0)
            expect(KNodeProcess.cwd().isNotBlank()).toBe(true)

            val envKey = "KNODE_PROCESS_CONF_TEST"
            KNodeProcess.env[envKey] = "value-123"
            expect(KNodeProcess.env[envKey]).toBe("value-123")
            expect(KNodeProcess.env.remove(envKey)).toBe("value-123")
            expect(KNodeProcess.env[envKey]).toBeNull()

            val t0 = KNodeProcess.hrtime()
            val delta = KNodeProcess.hrtime(t0)
            expect(delta).toBeGreaterThanOrEqual(0L)
            expect(KNodeProcess.uptimeSeconds()).toBeGreaterThanOrEqual(0.0)
            expect(KNodeProcess.memoryUsage().rss).toBeGreaterThanOrEqual(0L)

            expect(KNodeProcess.getBuiltinModule(KNodeModuleId.PATH.specifier)).toBeNotNull()
            expect(KNodeProcess.getBuiltinModule("node:does_not_exist")).toBeNull()
        }

        it("executes nextTick callbacks before Promise microtasks and timers on KNodeEventLoop") {
            val order = mutableListOf<String>()
            val loop = KNodeEventLoop()
            loop.withCurrent {
                loop.setTimeout(0L) { order.add("timer") }
                loop.setImmediate { order.add("immediate") }
                loop.enqueueMicrotask { order.add("microtask") }
                loop.nextTick { order.add("nextTick") }
            }
            loop.runAsync()

            val tickIdx = order.indexOf("nextTick")
            val microIdx = order.indexOf("microtask")
            expect(tickIdx).toBeGreaterThanOrEqual(0)
            expect(microIdx).toBeGreaterThan(tickIdx)
            expect(order).toContain("timer")
            expect(order).toContain("immediate")
        }
    }
}
