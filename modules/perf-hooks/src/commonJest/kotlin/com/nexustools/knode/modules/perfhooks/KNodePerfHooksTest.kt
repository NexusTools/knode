package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable

private class ManualClockHook : KNodeEventLoopHook {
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

@JestSuite("KNodePerfHooks")
val knodePerfHooksSuite = jestSuite("KNodePerfHooks") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodePerfHooks") {
        it("performanceMarksMeasuresAndObserverBatchingWork") {
            val clock = ManualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val perf = Performance { loop }
            expect(perf.timeOrigin).toBe(10_000.0)
            expect(perf.now()).toBe(0.0)

            val observed = mutableListOf<KNodePerformanceEntry>()
            val observer = KNodePerfHooks.createObserver(perf) { batch ->
                observed.addAll(batch)
            }
            expect {
                observer.observe(emptyList())
            }.toThrow(KNodeException::class)
            observer.observe(listOf("mark", "measure"))

            loop.withCurrent {
                perf.mark("start")
                clock.advanceMs(25)
                perf.mark("end")
                val m = perf.measure("span", "start", "end")
                expect(m.duration).toBe(25.0)
                // Measure with null startMark (from 0) and null endMark (to now)
                val fromOrigin = perf.measure("from-origin", null, null)
                expect(fromOrigin.duration).toBe(25.0)
            }
            loop.run()

            expect(observed.size).toBe(4)
            expect(observed.map { it.name }).toEqual(listOf("start", "end", "span", "from-origin"))
            expect(perf.getEntriesByType("measure").size).toBe(2)
            expect(perf.getEntriesByName("span", "measure").size).toBe(1)
            expect(perf.getEntriesByName("span", "mark").size).toBe(0)

            expect {
                perf.measure("bad", "missing-mark")
            }.toThrow(KNodeException::class)
            expect {
                perf.measure("bad2", "start", "missing-end")
            }.toThrow(KNodeException::class)

            // Disconnecting clears pending entries and prevents further callbacks
            perf.mark("before-disconnect")
            observer.disconnect()
            expect(observer.isDisposed).toBe(true)
            loop.run()
            expect(observed.size).toBe(4)
            observer.dispose()

            perf.clearMarks("start")
            perf.clearMeasures("span")
            expect(perf.getEntriesByType("measure").size).toBe(1)
            perf.clearMarks()
            perf.clearMeasures()
            expect(perf.getEntries().size).toBe(0)

            KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
            expect(KNode.perfHooks).toBe(KNodePerfHooks)
            expect(KNode.require(KNodeModuleId.PERF_HOOKS.specifier)).toBe(KNodePerfHooks)
            expect(KNodePerfHooks.performance.now() >= 0.0).toBe(true)
        }

        it("eventLoopDelayMonitorTracksStatsPercentilesAndErrorBounds") {
            expect { EventLoopDelayMonitor(resolutionMs = 0) }.toThrow(KNodeException::class)

            val clock = ManualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val monitor = EventLoopDelayMonitor(resolutionMs = 10, loop = loop)
            KNodePerfHooks.monitorEventLoopDelay(resolutionMs = 10).dispose()

            expect(monitor.percentile(50.0)).toBe(0L)
            expect(monitor.stddev).toBe(0.0)

            expect(monitor.enable()).toBe(true)
            expect(monitor.enable()).toBe(false) // already enabled
            clock.advanceMs(14)
            loop.runOnce()
            clock.advanceMs(22)
            loop.runOnce()
            expect(monitor.disable()).toBe(true)
            expect(monitor.disable()).toBe(false) // already disabled

            expect(monitor.min >= 4_000_000L).toBe(true)
            expect(monitor.max >= 12_000_000L).toBe(true)
            expect(monitor.mean > 0.0).toBe(true)
            expect(monitor.stddev > 0.0).toBe(true)
            expect(monitor.percentile(99.0) >= monitor.min).toBe(true)

            expect { monitor.percentile(0.0) }.toThrow(KNodeException::class)
            expect { monitor.percentile(101.0) }.toThrow(KNodeException::class)
            expect { monitor.percentile(Double.NaN) }.toThrow(KNodeException::class)

            monitor.reset()
            expect(monitor.max).toBe(0L)
            expect(monitor.min).toBe(0L)
            expect(monitor.mean).toBe(0.0)
            expect(monitor.percentile(50.0)).toBe(0L)

            // HDR histogram tracks multi-magnitude delays accurately after reset
            expect(monitor.enable()).toBe(true)
            repeat(50) { idx ->
                val advance = if (idx < 45) 11L else 35L
                clock.advanceMs(advance)
                loop.runOnce()
            }
            expect(monitor.disable()).toBe(true)
            val p50 = monitor.percentile(50.0)
            val p99 = monitor.percentile(99.0)
            expect(p50 >= monitor.min).toBe(true)
            expect(p50 <= p99).toBe(true)
            expect(p99 <= monitor.max).toBe(true)
            expect(p99 > p50).toBe(true)

            monitor.dispose()
            expect(monitor.isDisposed).toBe(true)
            expect(monitor.enable()).toBe(false)
        }
    }
}
