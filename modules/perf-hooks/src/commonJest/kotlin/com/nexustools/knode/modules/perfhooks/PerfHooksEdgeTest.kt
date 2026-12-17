package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("PerfHooksEdge")
val perfHooksEdgeSuite = jestSuite("PerfHooksEdge") {
    describe("EventLoopDelayMonitor validation, percentiles, reset, dispose, and provider") {
        it("validates resolution/percentile bounds, empty percentiles, and disable/dispose transitions") {
            expect(KNodePerfHooksModuleProvider.moduleId).toBe(KNodeModuleId.PERF_HOOKS)
            expect(KNodePerfHooksModuleProvider.create()).toBe(KNodePerfHooks)

            expect { EventLoopDelayMonitor(resolutionMs = 0) }.toThrow(KNodeException::class)

            val loop = KNodeEventLoop()
            val monitor = EventLoopDelayMonitor(resolutionMs = 5, loop = loop)
            expect(monitor.disable()).toBe(false)
            expect(monitor.percentile(50.0)).toBe(0L)
            expect(monitor.stddev).toBe(0.0)
            expect(monitor.min).toBe(0L)
            expect(monitor.max).toBe(0L)
            expect(monitor.mean).toBe(0.0)

            expect { monitor.percentile(Double.NaN) }.toThrow(KNodeException::class)
            expect { monitor.percentile(0.0) }.toThrow(KNodeException::class)
            expect { monitor.percentile(101.0) }.toThrow(KNodeException::class)

            expect(monitor.enable()).toBe(true)
            expect(monitor.enable()).toBe(false)
            monitor.reset()
            expect(monitor.disable()).toBe(true)
            expect(monitor.disable()).toBe(false)

            monitor.dispose()
            expect(monitor.isDisposed).toBe(true)
            expect(monitor.enable()).toBe(false)
        }
    }
}
