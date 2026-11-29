package com.nexustools.knode.loop

import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KNodeEventLoopTest {
    private class VirtualClockHook : KNodeEventLoopHook {
        var nowMillis: Long = 1000L
        var nowNanos: Long = 1_000_000_000L
        val wakeUps = mutableListOf<Long>()

        override val defaultDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                block.run()
            }
        }

        override fun currentTimeMillis(): Long = nowMillis

        override fun monotonicNanos(): Long = nowNanos

        override fun wakeUp() {
            wakeUps.add(nowNanos)
        }

        fun advanceMs(ms: Long) {
            nowMillis += ms
            nowNanos += ms * 1_000_000L
        }
    }

    @Test
    fun sixPhaseOrderingRunsNextTickMicrotaskTimerThenImmediate() {
        val loop = KNodeEventLoop()
        val order = mutableListOf<String>()

        loop.withCurrent {
            loop.setImmediate {
                order.add("immediate-1")
                loop.setImmediate {
                    order.add("immediate-next-tick-loop")
                }
            }
            loop.setTimeout(0L) {
                order.add("timer-0")
                loop.nextTick { order.add("timer-nextTick") }
                KNodePromise.resolve(Unit, loop).then { order.add("timer-microtask") }
            }
            KNodePromise.resolve(Unit, loop).then {
                order.add("microtask-1")
                loop.nextTick { order.add("nextTick-from-microtask") }
            }
            loop.nextTick {
                order.add("nextTick-1")
                loop.nextTick { order.add("nextTick-2") }
            }
        }

        loop.run()

        assertEquals(
            listOf(
                "nextTick-1",
                "nextTick-2",
                "microtask-1",
                "nextTick-from-microtask",
                "timer-0",
                "timer-nextTick",
                "timer-microtask",
                "immediate-1",
                "immediate-next-tick-loop"
            ),
            order
        )
    }

    @Test
    fun timersSupportRefUnrefRefreshAndBeforeExitLifecycle() {
        val clock = VirtualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val events = mutableListOf<String>()

        val unrefTimer = loop.setTimeout(50L) {
            events.add("unref-should-not-keep-alive")
        }.unref()
        assertFalse(unrefTimer.isRef)

        val cancelled = loop.setTimeout(0L) {
            events.add("cancelled")
        }
        cancelled.cancel()
        assertTrue(cancelled.isCancelled)

        var refreshedHandle: KNodeTimerHandle? = null
        refreshedHandle = loop.setTimeout(10L) {
            events.add("timer-fired")
        }
        clock.advanceMs(5L)
        refreshedHandle.refresh()
        assertTrue(refreshedHandle.isRef)

        var beforeExitCount = 0
        loop.onBeforeExit {
            beforeExitCount++
            events.add("beforeExit-$beforeExitCount")
            if (beforeExitCount == 1) {
                loop.nextTick { events.add("rescheduled-in-beforeExit") }
            }
        }
        loop.onExit { code ->
            events.add("exit-$code")
        }

        // Tick 1: clock at +5ms, refreshed timer due at +15ms -> not due yet
        assertTrue(loop.runOnce())
        assertEquals(emptyList(), events)

        // Advance past refreshed deadline (+10ms -> +15ms total)
        clock.advanceMs(10L)
        assertFalse(loop.runOnce())
        assertEquals(listOf("timer-fired"), events)

        // Verify unref'd timer does not block exit on full run()
        events.clear()
        val code = loop.run()
        assertEquals(0, code)
        assertEquals(
            listOf("beforeExit-1", "rescheduled-in-beforeExit", "beforeExit-2", "exit-0"),
            events
        )
    }

    @Test
    fun customCallbackDispatcherReceivesDispatchedCallbacks() {
        val dispatched = mutableListOf<String>()
        val customDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                dispatched.add("custom-dispatch")
                block.run()
            }
        }
        val loop = KNodeEventLoop(callbackDispatcher = customDispatcher)
        loop.dispatchCallback {
            dispatched.add("ran")
        }
        assertEquals(listOf("custom-dispatch", "ran"), dispatched)
    }
}
