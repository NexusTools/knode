package com.nexustools.knode.modules.timers

import com.nexustools.knode.KNode
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeTimersTest {
    private class ManualClockHook : KNodeEventLoopHook {
        var nowMs: Long = 0L
        var nowNanos: Long = 0L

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
    fun timeoutIntervalImmediateAndClearWorkOnEventLoop() {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val events = mutableListOf<String>()

        loop.withCurrent {
            KNodeTimers.setImmediate { events.add("imm") }
            val cancelled = KNodeTimers.setTimeout(5) { events.add("cancelled") }
            KNodeTimers.clearTimeout(cancelled)

            var count = 0
            lateinit var intervalHandle: com.nexustools.knode.loop.KNodeTimerHandle
            intervalHandle = KNodeTimers.setInterval(10) {
                count++
                events.add("tick-$count")
                if (count >= 2) {
                    KNodeTimers.clearInterval(intervalHandle)
                }
            }
        }

        loop.runOnce()
        assertEquals(listOf("imm"), events)

        clock.advanceMs(10)
        loop.runOnce()
        assertEquals(listOf("imm", "tick-1"), events)

        clock.advanceMs(10)
        loop.run()
        assertEquals(listOf("imm", "tick-1", "tick-2"), events)
    }

    @Test
    fun timersPromisesSupportValuesAbortSignalAndScheduler() {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        var resolvedVal: String? = null
        var waited = false
        var abortReason: Throwable? = null

        val controller = KNodeAbortController()
        loop.withCurrent {
            KNodeTimers.promises.setTimeout(5, "done", eventLoop = loop).then {
                resolvedVal = it
            }
            KNodeTimers.promises.scheduler.wait(5, eventLoop = loop).then {
                waited = true
            }
            KNodeTimers.setTimeoutPromise(50, signal = controller.signal).catchError { err ->
                abortReason = err
            }
            controller.abort(KNodeAbortError("cancelled"))
        }

        clock.advanceMs(10)
        loop.run()

        assertEquals("done", resolvedVal)
        assertTrue(waited)
        assertIs<KNodeAbortError>(abortReason)

        KNodeModuleRegistry.registerProvider(KNodeTimersModuleProvider)
        assertSame(KNodeTimers, KNode.timers)
        assertSame(KNodeTimers, KNode.require(KNodeModuleId.TIMERS.specifier))
    }
}
