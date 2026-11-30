package com.nexustools.knode.loop

import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    private class QueuedTestDispatcher : CoroutineDispatcher() {
        private val pending = ArrayDeque<Runnable>()

        val pendingCount: Int
            get() = pending.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            pending.addLast(block)
        }

        fun drainAll() {
            while (pending.isNotEmpty()) {
                pending.removeFirst().run()
            }
        }
    }

    @Test
    fun autoPumpDrainsTimersNextTickMicrotasksAndPendingCallbacksWithoutRun() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
        val trace = mutableListOf<String>()
        var lifecycleEvents = 0

        loop.onBeforeExit { lifecycleEvents++ }
        loop.onExit { lifecycleEvents++ }

        assertTrue(loop.isAutoPumpEnabled)
        assertFalse(loop.isAutoPumping)

        loop.setTimeout(0L) { trace.add("timer") }
        loop.enqueuePendingCallback { trace.add("pending") }
        KNodePromise.resolve(Unit, loop).then { trace.add("microtask") }
        loop.nextTick { trace.add("nextTick") }

        assertTrue(loop.isAutoPumping)
        assertTrue(dispatcher.pendingCount > 0)

        dispatcher.drainAll()

        assertEquals(listOf("nextTick", "microtask", "timer", "pending"), trace)
        assertEquals(0, lifecycleEvents)
        assertFalse(loop.isAutoPumping)
        assertFalse(loop.isRunning)
    }

    @Test
    fun withCurrentDefersAutoPumpUntilExitSoLateListenersAttach() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
        val trace = mutableListOf<String>()
        var lateErrorHookRegistered = false

        loop.withCurrent {
            loop.nextTick {
                trace.add("nextTick:registered=$lateErrorHookRegistered")
            }
            loop.setTimeout(0L) {
                trace.add("timer:registered=$lateErrorHookRegistered")
            }
            loop.withCurrent {
                assertFalse(loop.isAutoPumping)
                assertEquals(0, dispatcher.pendingCount)
            }
            assertFalse(loop.isAutoPumping)
            assertEquals(0, dispatcher.pendingCount)
            lateErrorHookRegistered = true
        }

        assertTrue(loop.isAutoPumping)
        assertEquals(1, dispatcher.pendingCount)

        dispatcher.drainAll()

        assertEquals(listOf("nextTick:registered=true", "timer:registered=true"), trace)
        assertFalse(loop.isAutoPumping)
    }

    @Test
    fun runHandsOffCleanlyFromAutoPumpingAndExitsWithZero() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
        val trace = mutableListOf<String>()

        loop.onExit { code -> trace.add("exit-$code") }
        loop.nextTick { trace.add("nextTick") }
        loop.setTimeout(0L) { trace.add("timer") }

        assertTrue(loop.isAutoPumping)
        assertEquals(1, dispatcher.pendingCount)

        val exitCode = loop.run()

        assertEquals(0, exitCode)
        assertEquals(listOf("nextTick", "timer", "exit-0"), trace)
        assertFalse(loop.isAutoPumping)
        assertFalse(loop.isRunning)

        // Draining stale queued pump runnable must not execute duplicate ticks.
        dispatcher.drainAll()
        assertEquals(listOf("nextTick", "timer", "exit-0"), trace)
    }

    @Test
    fun stopDoesNotPermanentlyWedgeFutureAutoPumping() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
        val trace = mutableListOf<String>()

        loop.nextTick {
            trace.add("first")
            loop.stop(0)
        }
        assertTrue(loop.isAutoPumping)
        dispatcher.drainAll()
        assertEquals(listOf("first"), trace)
        assertFalse(loop.isAutoPumping)

        loop.nextTick {
            trace.add("second")
        }
        assertTrue(loop.isAutoPumping)
        dispatcher.drainAll()
        assertEquals(listOf("first", "second"), trace)
        assertFalse(loop.isAutoPumping)
    }

    @Test
    fun unhandledExceptionInTickDoesNotPermanentlyWedgeAutoPump() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
        val trace = mutableListOf<String>()

        loop.nextTick {
            trace.add("before-throw")
            throw IllegalStateException("boom")
        }
        assertTrue(loop.isAutoPumping)

        dispatcher.drainAll()
        assertEquals(listOf("before-throw"), trace)
        assertFalse(loop.isAutoPumping)

        loop.nextTick {
            trace.add("recovered")
        }
        assertTrue(loop.isAutoPumping)
        dispatcher.drainAll()
        assertEquals(listOf("before-throw", "recovered"), trace)
        assertFalse(loop.isAutoPumping)
    }

    @Test
    fun allSixPhasesIntervalsPollWatchersImmediatesAndRefCountingWork() {
        val clock = VirtualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val phases = mutableListOf<KNodeEventLoopPhase?>()
        assertNull(loop.currentPhase)
        assertFalse(loop.isAlive)
        assertNull(loop.nextTimerDelayMs())

        var intervalCount = 0
        lateinit var intervalHandle: KNodeTimerHandle
        intervalHandle = loop.setInterval(10L) {
            phases.add(loop.currentPhase)
            intervalCount++
            if (intervalCount >= 2) {
                intervalHandle.cancel()
            }
        }
        assertEquals(10L, loop.nextTimerDelayMs())

        loop.enqueuePendingCallback { phases.add(loop.currentPhase) }
        loop.enqueueIdlePrepare { phases.add(loop.currentPhase) }
        loop.enqueuePollCallback { phases.add(loop.currentPhase) }
        var pollRuns = 0
        val watcherDisp = loop.addPollWatcher {
            pollRuns++
            phases.add(loop.currentPhase)
            pollRuns < 2
        }
        val unrefImm = loop.setImmediate { }.unref()
        assertFalse(unrefImm.isRef)
        unrefImm.ref()
        assertTrue(unrefImm.isRef)
        val cancelledImm = loop.setImmediate { phases.add(KNodeEventLoopPhase.CLOSE_CALLBACKS) }
        cancelledImm.cancel()
        assertTrue(cancelledImm.isCancelled)
        loop.setImmediate { phases.add(loop.currentPhase) }
        loop.enqueueCloseCallback { phases.add(loop.currentPhase) }

        assertEquals(1, loop.addRef())
        assertTrue(loop.isAlive)
        assertEquals(0, loop.removeRef())

        // First tick: timer not due yet, remaining phases + watcher run
        clock.advanceMs(5L)
        assertTrue(loop.runOnce())
        // Advance to fire interval #1
        clock.advanceMs(5L)
        assertTrue(loop.runOnce())
        // Advance to fire interval #2 which cancels itself
        clock.advanceMs(10L)
        assertFalse(loop.runOnce())
        watcherDisp.dispose()

        assertEquals(2, intervalCount)
        assertTrue(phases.contains(KNodeEventLoopPhase.TIMERS))
        assertTrue(phases.contains(KNodeEventLoopPhase.PENDING_CALLBACKS))
        assertTrue(phases.contains(KNodeEventLoopPhase.IDLE_PREPARE))
        assertTrue(phases.contains(KNodeEventLoopPhase.POLL))
        assertTrue(phases.contains(KNodeEventLoopPhase.CHECK))
        assertTrue(phases.contains(KNodeEventLoopPhase.CLOSE_CALLBACKS))
        assertNull(loop.currentPhase)
    }

    @Test
    fun uncaughtExceptionHandlerSetAutoPumpEnabledAndStopExitCodeWork() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = false)
        val caught = mutableListOf<String>()

        loop.nextTick { throw IllegalArgumentException("unhandled-no-handler") }
        assertFailsWith<IllegalArgumentException> { loop.drainMicrotasks() }

        loop.uncaughtExceptionHandler = { err -> caught.add(err.message ?: "") }
        loop.nextTick { throw IllegalStateException("handled-cb") }
        loop.addPollWatcher { throw IllegalStateException("handled-watcher") }
        loop.runOnce()
        assertEquals(listOf("handled-cb", "handled-watcher"), caught)

        loop.setAutoPumpEnabled(true)
        assertTrue(loop.isAutoPumpEnabled)
        loop.nextTick { caught.add("pumped") }
        assertTrue(loop.isAutoPumping)
        val otherDisp = QueuedTestDispatcher()
        loop.callbackDispatcher = otherDisp
        dispatcher.drainAll()
        otherDisp.drainAll()
        assertTrue(caught.contains("pumped"))
        loop.setAutoPumpEnabled(false)
        assertFalse(loop.isAutoPumpEnabled)

        var exitObserved = -1
        val beforeDisp = loop.onBeforeExit { exitObserved = it }
        val exitDisp = loop.onExit { exitObserved = it }
        loop.setImmediate {
            // Reentrant runOnce inside tick
            loop.nextTick { caught.add("reentrant") }
            loop.runOnce()
            loop.stop(7)
        }
        val code = loop.run()
        assertEquals(7, code)
        assertEquals(7, exitObserved)
        assertTrue(caught.contains("reentrant"))
        beforeDisp.dispose()
        exitDisp.dispose()

        val prev = KNodeEventLoop.setCurrent(loop)
        assertSame(loop, KNodeEventLoop.currentOrNull())
        KNodeEventLoop.setCurrent(prev)
    }

    @Test
    fun timerRefreshReArmsFiredTimerRefRestoresKeepAliveAndCancellingDuringTickWorks() {
        val clock = VirtualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val fired = mutableListOf<String>()

        // Negative delay clamps to 0; interval <= 0 clamps to 1ms
        val negTimer = loop.setTimeout(-5L) { fired.add("neg") }
        assertEquals(0L, negTimer.delayMs)
        val clampedInterval = loop.setInterval(0L) { fired.add("int") }
        assertEquals(1L, clampedInterval.delayMs)
        clampedInterval.cancel()
        assertFalse(loop.runOnce())
        assertEquals(listOf("neg"), fired)
        fired.clear()

        // unref -> ref restores keep-alive
        val t = loop.setTimeout(10L) { fired.add("t") }.unref()
        assertFalse(t.isRef)
        assertNull(loop.nextTimerDelayMs())
        t.ref()
        assertTrue(t.isRef)
        assertEquals(10L, loop.nextTimerDelayMs())

        clock.advanceMs(10L)
        assertFalse(loop.runOnce())
        assertEquals(listOf("t"), fired)

        // Refresh already-fired one-shot timer re-arms it
        t.refresh()
        assertTrue(loop.isAlive)
        clock.advanceMs(10L)
        assertFalse(loop.runOnce())
        assertEquals(listOf("t", "t"), fired)

        // Refresh on cancelled timer does not re-arm
        val c = loop.setTimeout(0L) { fired.add("c-should-not-run") }
        c.cancel()
        c.refresh()
        assertFalse(loop.isAlive)

        // Two due timers where first cancels second during TIMERS phase
        lateinit var second: KNodeTimerHandle
        loop.setTimeout(0L) {
            fired.add("first")
            second.cancel()
        }
        second = loop.setTimeout(0L) {
            fired.add("second-cancelled")
        }
        loop.run()
        assertEquals(listOf("t", "t", "first"), fired)
    }

    @Test
    fun dispatchCallbackInsideRunningLoopSetAutoPumpAndRemoveRefClampWork() {
        val clock = VirtualClockHook()
        val dispatcher = QueuedTestDispatcher()
        val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = false)
        val trace = mutableListOf<String>()

        // removeRef when already 0 stays 0
        assertEquals(0, loop.removeRef())

        // setCurrent(null) clears thread/js current loop so current() falls back to default
        val prev = KNodeEventLoop.setCurrent(null)
        try {
            assertSame(KNodeEventLoop.default, KNodeEventLoop.current())
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }

        // dispatchCallback outside running loop drains nextTick/microtasks
        loop.dispatchCallback {
            trace.add("outside")
            loop.nextTick { trace.add("outside-nextTick") }
        }
        dispatcher.drainAll()
        assertEquals(listOf("outside", "outside-nextTick"), trace)

        // dispatchCallback while loop is running
        loop.setImmediate {
            loop.dispatchCallback { trace.add("inside") }
            dispatcher.drainAll()
            loop.stop(3)
        }
        assertEquals(3, loop.run())
        assertTrue(trace.contains("inside"))

        // setAutoPumpEnabled(false) while AUTO_PUMPING with active external ref
        loop.setAutoPumpEnabled(true)
        loop.setAutoPumpEnabled(true) // idempotent when already enabled
        loop.addRef()
        assertTrue(loop.isAutoPumping)
        loop.setAutoPumpEnabled(false)
        assertFalse(loop.isAutoPumping)
        assertEquals(0, loop.removeRef())
        dispatcher.drainAll()

        // runOnce() with autoPumpEnabled=true and stop() prevents auto-pump restart
        loop.setAutoPumpEnabled(true)
        loop.withCurrent {
            loop.nextTick { loop.stop(0) }
        }
        loop.runOnce()
        assertFalse(loop.isAutoPumping)
        loop.setAutoPumpEnabled(false)
    }

    @Test
    fun runAsyncReleasesForegroundWhileParkedSoSynchronousRunOnceDoesNotDeadlock() {
        val clock = VirtualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val trace = mutableListOf<String>()
        var runAsyncResult: Result<Int>? = null

        loop.addRef()
        val driver: suspend () -> Int = { loop.runAsync() }
        driver.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
            runAsyncResult = result
        })

        // runAsync() ran its initial tick and is now parked on asyncWakeChannel; it must not block runOnce().
        assertFalse(loop.isRunning)
        loop.nextTick { trace.add("sync-nextTick") }
        assertTrue(loop.runOnce())
        assertEquals(listOf("sync-nextTick"), trace)

        assertEquals(0, loop.removeRef())
        loop.stop(0)
        // Wake the suspended runAsync() coroutine (or verify synchronous tick sees stop) without blocking.
        loop.nextTick { trace.add("after-stop") }
        assertTrue(runAsyncResult == null || runAsyncResult.isSuccess)
    }
}
