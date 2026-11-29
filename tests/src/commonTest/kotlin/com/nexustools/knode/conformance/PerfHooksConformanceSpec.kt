package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.modules.perfhooks.EventLoopDelayMonitor
import com.nexustools.knode.modules.perfhooks.KNodePerfHooks
import com.nexustools.knode.modules.perfhooks.Performance
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

private class DeterministicClockHook : KNodeEventLoopHook {
    var nowMs: Long = 10_000L
    var nowNanos: Long = 5_000_000L

    override val defaultDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            block.run()
        }
    }

    override fun currentTimeMillis(): Long = nowMs
    override fun monotonicNanos(): Long = nowNanos
    override fun wakeUp() {}

    fun advanceMs(ms: Long) {
        nowMs += ms
        nowNanos += ms * 1_000_000L
    }
}

@JestSuite("PerfHooksConformance")
val perfHooksConformanceSpec = jestSuite("PerfHooksConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:perf_hooks edge cases mirrored from test-performance-*.js") {
        it("records performance marks, measures, observer batches, and clearMarks/clearMeasures") {
            expect(KNode.require(KNodeModuleId.PERF_HOOKS.specifier)).toBe(KNode.perfHooks)
            expect(KNode.perfHooks.performance.now()).toBeGreaterThanOrEqual(0.0)
            expect(KNode.perfHooks.performance.timeOrigin).toBeGreaterThan(0.0)

            val clock = DeterministicClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val perf = Performance { loop }
            val observed = mutableListOf<KNodePerformanceEntry>()
            val observer = KNodePerfHooks.createObserver(perf) { batch ->
                observed.addAll(batch)
            }
            observer.observe(listOf("mark", "measure"))

            loop.withCurrent {
                perf.mark("t0")
                clock.advanceMs(35)
                perf.mark("t1")
                val m = perf.measure("elapsed", "t0", "t1")
                expect(m.duration).toBe(35.0)
            }
            loop.runAsync()

            expect(observed.map { it.name }).toEqual(listOf("t0", "t1", "elapsed"))
            expect(perf.getEntriesByType("measure")).toHaveLength(1)
            expect { perf.measure("bad", "missing-mark") }.toThrow(KNodeException::class)

            observer.disconnect()
            perf.clearMarks("t0")
            perf.clearMeasures()
            expect(perf.getEntries()).toHaveLength(1)
        }

        it("tracks event loop delay histogram percentiles, min, max, and reset") {
            val clock = DeterministicClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val monitor = EventLoopDelayMonitor(resolutionMs = 10, loop = loop)

            expect(monitor.enable()).toBe(true)
            clock.advanceMs(15)
            loop.runOnce()
            clock.advanceMs(25)
            loop.runOnce()
            expect(monitor.disable()).toBe(true)

            expect(monitor.max).toBeGreaterThanOrEqual(5_000_000L)
            expect(monitor.mean).toBeGreaterThan(0.0)
            expect(monitor.percentile(99.0)).toBeGreaterThanOrEqual(monitor.min)
            monitor.reset()
            expect(monitor.max).toBe(0L)
            monitor.dispose()
        }
    }
}
