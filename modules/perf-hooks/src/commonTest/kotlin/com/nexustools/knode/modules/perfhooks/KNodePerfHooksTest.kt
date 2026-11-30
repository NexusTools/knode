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
import kotlin.test.assertFalse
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
        assertEquals(10_000.0, perf.timeOrigin)
        assertEquals(0.0, perf.now())

        val observed = mutableListOf<KNodePerformanceEntry>()
        val observer = KNodePerfHooks.createObserver(perf) { batch ->
            observed.addAll(batch)
        }
        assertFailsWith<KNodeException> {
            observer.observe(emptyList())
        }
        observer.observe(listOf("mark", "measure"))

        loop.withCurrent {
            perf.mark("start")
            clock.advanceMs(25)
            perf.mark("end")
            val m = perf.measure("span", "start", "end")
            assertEquals(25.0, m.duration)
            // Measure with null startMark (from 0) and null endMark (to now)
            val fromOrigin = perf.measure("from-origin", null, null)
            assertEquals(25.0, fromOrigin.duration)
        }
        loop.run()

        assertEquals(4, observed.size)
        assertEquals(listOf("start", "end", "span", "from-origin"), observed.map { it.name })
        assertEquals(2, perf.getEntriesByType("measure").size)
        assertEquals(1, perf.getEntriesByName("span", "measure").size)
        assertEquals(0, perf.getEntriesByName("span", "mark").size)

        assertFailsWith<KNodeException> {
            perf.measure("bad", "missing-mark")
        }
        assertFailsWith<KNodeException> {
            perf.measure("bad2", "start", "missing-end")
        }

        // Disconnecting clears pending entries and prevents further callbacks
        perf.mark("before-disconnect")
        observer.disconnect()
        assertTrue(observer.isDisposed)
        loop.run()
        assertEquals(4, observed.size)
        observer.dispose()

        perf.clearMarks("start")
        perf.clearMeasures("span")
        assertEquals(1, perf.getEntriesByType("measure").size)
        perf.clearMarks()
        perf.clearMeasures()
        assertEquals(0, perf.getEntries().size)

        KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
        assertSame(KNodePerfHooks, KNode.perfHooks)
        assertSame(KNodePerfHooks, KNode.require(KNodeModuleId.PERF_HOOKS.specifier))
        assertTrue(KNodePerfHooks.performance.now() >= 0.0)
    }

    @Test
    fun eventLoopDelayMonitorTracksStatsPercentilesAndErrorBounds() {
        assertFailsWith<KNodeException> { EventLoopDelayMonitor(resolutionMs = 0) }

        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val monitor = EventLoopDelayMonitor(resolutionMs = 10, loop = loop)
        KNodePerfHooks.monitorEventLoopDelay(resolutionMs = 10).dispose()

        assertEquals(0L, monitor.percentile(50.0))
        assertEquals(0.0, monitor.stddev)

        assertTrue(monitor.enable())
        assertFalse(monitor.enable()) // already enabled
        clock.advanceMs(14)
        loop.runOnce()
        clock.advanceMs(22)
        loop.runOnce()
        assertTrue(monitor.disable())
        assertFalse(monitor.disable()) // already disabled

        assertTrue(monitor.min >= 4_000_000L)
        assertTrue(monitor.max >= 12_000_000L)
        assertTrue(monitor.mean > 0.0)
        assertTrue(monitor.stddev > 0.0)
        assertTrue(monitor.percentile(99.0) >= monitor.min)

        assertFailsWith<KNodeException> { monitor.percentile(0.0) }
        assertFailsWith<KNodeException> { monitor.percentile(101.0) }
        assertFailsWith<KNodeException> { monitor.percentile(Double.NaN) }

        monitor.reset()
        assertEquals(0L, monitor.max)
        assertEquals(0L, monitor.min)
        assertEquals(0.0, monitor.mean)
        monitor.dispose()
        assertTrue(monitor.isDisposed)
        assertFalse(monitor.enable())
    }
}
