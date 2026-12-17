package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodeEventLoopDelayMonitor
import com.nexustools.knode.api.KNodePerfHooksModule
import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakePerfHooksModule : KNodePerfHooksModule {
    private val fakePerf = Performance()
    var observerCalls = 0
    var monitorCalls = 0

    override val performance: KNodePerformance get() = fakePerf
    override fun createObserver(callback: (List<KNodePerformanceEntry>) -> Unit): KNodePerformanceObserver {
        observerCalls++
        return PerformanceObserver(fakePerf, callback)
    }
    override fun monitorEventLoopDelay(resolutionMs: Int): KNodeEventLoopDelayMonitor {
        monitorCalls++
        return EventLoopDelayMonitor(resolutionMs, KNodeEventLoop.current())
    }
}

@JestSuite("PerfHooksJsDelegation")
val perfHooksJsDelegationSuite = jestSuite("PerfHooksJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("PerfHooksJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodePerfHooks.performance.now() >= 0.0).toBe(true)
            val customPerf = Performance()
            val obs = KNodePerfHooks.createObserver(customPerf) {}
            obs.disconnect()

            KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
            expect(KNodePerfHooks.performance.now() >= 0.0).toBe(true)

            val fake = FakePerfHooksModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.PERF_HOOKS, fake)
            expect(KNodePerfHooks.performance).toBe(fake.performance)
            KNodePerfHooks.createObserver {}.disconnect()
            KNodePerfHooks.monitorEventLoopDelay(10).disable()
            expect(fake.observerCalls).toBe(1)
            expect(fake.monitorCalls).toBe(1)
        }
    }
}
