package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodePerfHooksTest {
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

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun performanceMarksMeasuresAndObserverBatchingWork() {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val perf = Performance { loop }
        val observed = mutableListOf<KNodePerformanceEntry>()
        val observer = KNodePerfHooks.createObserver(perf) { batch ->
            observed.addAll(batch)
        }
        observer.observe(listOf("mark", "measure"))

        loop.withCurrent {
            perf.mark("start")
            clock.advanceMs(25)
            perf.mark("end")
            val m = perf.measure("span", "start", "end")
            assertEquals(25.0, m.duration)
        }
        loop.run()

        assertEquals(3, observed.size)
        assertEquals(listOf("start", "end", "span"), observed.map { it.name })
        assertEquals(1, perf.getEntriesByType("measure").size)
        assertEquals(2, perf.getEntriesByName("start", null).size + perf.getEntriesByName("end", null).size)

        assertFailsWith<KNodeException> {
            perf.measure("bad", "missing-mark")
        }

        observer.disconnect()
        perf.clearMarks("start")
        perf.clearMeasures()
        assertEquals(1, perf.getEntries().size)

        KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
        assertSame(KNodePerfHooks, KNode.perfHooks)
        assertSame(KNodePerfHooks, KNode.require(KNodeModuleId.PERF_HOOKS.specifier))
    }

    @Test
    fun eventLoopDelayMonitorTracksStatsAndPercentiles() {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val monitor = EventLoopDelayMonitor(resolutionMs = 10, loop = loop)

        assertTrue(monitor.enable())
        clock.advanceMs(14)
        loop.runOnce()
        clock.advanceMs(20)
        loop.runOnce()
        assertTrue(monitor.disable())

        assertTrue(monitor.max >= 4_000_000L)
        assertTrue(monitor.mean > 0.0)
        assertTrue(monitor.percentile(99.0) >= monitor.min)
        monitor.reset()
        assertEquals(0L, monitor.max)
        monitor.dispose()
    }
}
