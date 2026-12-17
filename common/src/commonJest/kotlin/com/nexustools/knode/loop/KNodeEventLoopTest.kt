package com.nexustools.knode.loop

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.time.TimeSource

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

@JestSuite("KNodeEventLoop")
val knodeEventLoopSuite = jestSuite("KNodeEventLoop") {
    describe("KNodeEventLoop") {
        it("sixPhaseOrderingRunsNextTickMicrotaskTimerThenImmediate") {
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

            expect(order).toEqual(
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
                )
            )
        }

        it("timersSupportRefUnrefRefreshAndBeforeExitLifecycle") {
            val clock = VirtualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val events = mutableListOf<String>()

            val unrefTimer = loop.setTimeout(50L) {
                events.add("unref-should-not-keep-alive")
            }.unref()
            expect(unrefTimer.isRef).toBe(false)

            val cancelled = loop.setTimeout(0L) {
                events.add("cancelled")
            }
            cancelled.cancel()
            expect(cancelled.isCancelled).toBe(true)

            var refreshedHandle: KNodeTimerHandle? = null
            refreshedHandle = loop.setTimeout(10L) {
                events.add("timer-fired")
            }
            clock.advanceMs(5L)
            refreshedHandle.refresh()
            expect(refreshedHandle.isRef).toBe(true)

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
            expect(loop.runOnce()).toBe(true)
            expect(events).toEqual(emptyList<String>())

            // Advance past refreshed deadline (+10ms -> +15ms total)
            clock.advanceMs(10L)
            expect(loop.runOnce()).toBe(false)
            expect(events).toEqual(listOf("timer-fired"))

            // Verify unref'd timer does not block exit on full run()
            events.clear()
            val code = loop.run()
            expect(code).toBe(0)
            expect(events).toEqual(
                listOf("beforeExit-1", "rescheduled-in-beforeExit", "beforeExit-2", "exit-0")
            )
        }

        it("customCallbackDispatcherReceivesDispatchedCallbacks") {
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
            expect(dispatched).toEqual(listOf("custom-dispatch", "ran"))
        }

        it("autoPumpDrainsTimersNextTickMicrotasksAndPendingCallbacksWithoutRun") {
            val prev = KNodeEventLoop.setCurrent(null)
            try {
                val clock = VirtualClockHook()
                val dispatcher = QueuedTestDispatcher()
                val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
                val trace = mutableListOf<String>()
                var lifecycleEvents = 0

                loop.onBeforeExit { lifecycleEvents++ }
                loop.onExit { lifecycleEvents++ }

                expect(loop.isAutoPumpEnabled).toBe(true)
                expect(loop.isAutoPumping).toBe(false)

                loop.setTimeout(0L) { trace.add("timer") }
                loop.enqueuePendingCallback { trace.add("pending") }
                KNodePromise.resolve(Unit, loop).then { trace.add("microtask") }
                loop.nextTick { trace.add("nextTick") }

                expect(loop.isAutoPumping).toBe(true)
                expect(dispatcher.pendingCount).toBeGreaterThan(0)

                dispatcher.drainAll()

                expect(trace).toEqual(listOf("nextTick", "microtask", "timer", "pending"))
                expect(lifecycleEvents).toBe(0)
                expect(loop.isAutoPumping).toBe(false)
                expect(loop.isRunning).toBe(false)
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }

        it("withCurrentDefersAutoPumpUntilExitSoLateListenersAttach") {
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
                    expect(loop.isAutoPumping).toBe(false)
                    expect(dispatcher.pendingCount).toBe(0)
                }
                expect(loop.isAutoPumping).toBe(false)
                expect(dispatcher.pendingCount).toBe(0)
                lateErrorHookRegistered = true
            }

            expect(loop.isAutoPumping).toBe(true)
            expect(dispatcher.pendingCount).toBe(1)

            dispatcher.drainAll()

            expect(trace).toEqual(listOf("nextTick:registered=true", "timer:registered=true"))
            expect(loop.isAutoPumping).toBe(false)
        }

        it("runHandsOffCleanlyFromAutoPumpingAndExitsWithZero") {
            val clock = VirtualClockHook()
            val dispatcher = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
            val trace = mutableListOf<String>()

            loop.onExit { code -> trace.add("exit-$code") }
            loop.nextTick { trace.add("nextTick") }
            loop.setTimeout(0L) { trace.add("timer") }

            expect(loop.isAutoPumping).toBe(true)
            expect(dispatcher.pendingCount).toBe(1)

            val exitCode = loop.run()

            expect(exitCode).toBe(0)
            expect(trace).toEqual(listOf("nextTick", "timer", "exit-0"))
            expect(loop.isAutoPumping).toBe(false)
            expect(loop.isRunning).toBe(false)

            // Draining stale queued pump runnable must not execute duplicate ticks.
            dispatcher.drainAll()
            expect(trace).toEqual(listOf("nextTick", "timer", "exit-0"))
        }

        it("stopDoesNotPermanentlyWedgeFutureAutoPumping") {
            val clock = VirtualClockHook()
            val dispatcher = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
            val trace = mutableListOf<String>()

            loop.nextTick {
                trace.add("first")
                loop.stop(0)
            }
            expect(loop.isAutoPumping).toBe(true)
            dispatcher.drainAll()
            expect(trace).toEqual(listOf("first"))
            expect(loop.isAutoPumping).toBe(false)

            loop.nextTick {
                trace.add("second")
            }
            expect(loop.isAutoPumping).toBe(true)
            dispatcher.drainAll()
            expect(trace).toEqual(listOf("first", "second"))
            expect(loop.isAutoPumping).toBe(false)
        }

        it("unhandledExceptionInTickDoesNotPermanentlyWedgeAutoPump") {
            val clock = VirtualClockHook()
            val dispatcher = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = true)
            val trace = mutableListOf<String>()

            loop.nextTick {
                trace.add("before-throw")
                throw IllegalStateException("boom")
            }
            expect(loop.isAutoPumping).toBe(true)

            dispatcher.drainAll()
            expect(trace).toEqual(listOf("before-throw"))
            expect(loop.isAutoPumping).toBe(false)

            loop.nextTick {
                trace.add("recovered")
            }
            expect(loop.isAutoPumping).toBe(true)
            dispatcher.drainAll()
            expect(trace).toEqual(listOf("before-throw", "recovered"))
            expect(loop.isAutoPumping).toBe(false)
        }

        it("allSixPhasesIntervalsPollWatchersImmediatesAndRefCountingWork") {
            val clock = VirtualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val phases = mutableListOf<KNodeEventLoopPhase?>()
            expect(loop.currentPhase).toBeNull()
            expect(loop.isAlive).toBe(false)
            expect(loop.nextTimerDelayMs()).toBeNull()

            var intervalCount = 0
            lateinit var intervalHandle: KNodeTimerHandle
            intervalHandle = loop.setInterval(10L) {
                phases.add(loop.currentPhase)
                intervalCount++
                if (intervalCount >= 2) {
                    intervalHandle.cancel()
                }
            }
            expect(loop.nextTimerDelayMs()).toBe(10L)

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
            expect(unrefImm.isRef).toBe(false)
            unrefImm.ref()
            expect(unrefImm.isRef).toBe(true)
            val cancelledImm = loop.setImmediate { phases.add(KNodeEventLoopPhase.CLOSE_CALLBACKS) }
            cancelledImm.cancel()
            expect(cancelledImm.isCancelled).toBe(true)
            loop.setImmediate { phases.add(loop.currentPhase) }
            loop.enqueueCloseCallback { phases.add(loop.currentPhase) }

            expect(loop.addRef()).toBe(1)
            expect(loop.isAlive).toBe(true)
            expect(loop.removeRef()).toBe(0)

            // First tick: timer not due yet, remaining phases + watcher run
            clock.advanceMs(5L)
            expect(loop.runOnce()).toBe(true)
            // Advance to fire interval #1
            clock.advanceMs(5L)
            expect(loop.runOnce()).toBe(true)
            // Advance to fire interval #2 which cancels itself
            clock.advanceMs(10L)
            expect(loop.runOnce()).toBe(false)
            watcherDisp.dispose()

            expect(intervalCount).toBe(2)
            expect(phases).toContain(KNodeEventLoopPhase.TIMERS)
            expect(phases).toContain(KNodeEventLoopPhase.PENDING_CALLBACKS)
            expect(phases).toContain(KNodeEventLoopPhase.IDLE_PREPARE)
            expect(phases).toContain(KNodeEventLoopPhase.POLL)
            expect(phases).toContain(KNodeEventLoopPhase.CHECK)
            expect(phases).toContain(KNodeEventLoopPhase.CLOSE_CALLBACKS)
            expect(loop.currentPhase).toBeNull()
        }

        it("uncaughtExceptionHandlerSetAutoPumpEnabledAndStopExitCodeWork") {
            val clock = VirtualClockHook()
            val dispatcher = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = false)
            val caught = mutableListOf<String>()

            loop.nextTick { throw IllegalArgumentException("unhandled-no-handler") }
            expect { loop.drainMicrotasks() }.toThrow(IllegalArgumentException::class)

            loop.uncaughtExceptionHandler = { err -> caught.add(err.message ?: "") }
            loop.nextTick { throw IllegalStateException("handled-cb") }
            loop.addPollWatcher { throw IllegalStateException("handled-watcher") }
            loop.runOnce()
            expect(caught).toEqual(listOf("handled-cb", "handled-watcher"))

            loop.setAutoPumpEnabled(true)
            expect(loop.isAutoPumpEnabled).toBe(true)
            loop.nextTick { caught.add("pumped") }
            expect(loop.isAutoPumping).toBe(true)
            val otherDisp = QueuedTestDispatcher()
            loop.callbackDispatcher = otherDisp
            dispatcher.drainAll()
            otherDisp.drainAll()
            expect(caught).toContain("pumped")
            loop.setAutoPumpEnabled(false)
            expect(loop.isAutoPumpEnabled).toBe(false)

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
            expect(code).toBe(7)
            expect(exitObserved).toBe(7)
            expect(caught).toContain("reentrant")
            beforeDisp.dispose()
            exitDisp.dispose()

            val prev = KNodeEventLoop.setCurrent(loop)
            expect(KNodeEventLoop.currentOrNull()).toBe(loop)
            KNodeEventLoop.setCurrent(prev)
        }

        it("timerRefreshReArmsFiredTimerRefRestoresKeepAliveAndCancellingDuringTickWorks") {
            val clock = VirtualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val fired = mutableListOf<String>()

            // Negative delay clamps to 0; interval <= 0 clamps to 1ms
            val negTimer = loop.setTimeout(-5L) { fired.add("neg") }
            expect(negTimer.delayMs).toBe(0L)
            val clampedInterval = loop.setInterval(0L) { fired.add("int") }
            expect(clampedInterval.delayMs).toBe(1L)
            clampedInterval.cancel()
            expect(loop.runOnce()).toBe(false)
            expect(fired).toEqual(listOf("neg"))
            fired.clear()

            // unref -> ref restores keep-alive
            val t = loop.setTimeout(10L) { fired.add("t") }.unref()
            expect(t.isRef).toBe(false)
            expect(loop.nextTimerDelayMs()).toBeNull()
            t.ref()
            expect(t.isRef).toBe(true)
            expect(loop.nextTimerDelayMs()).toBe(10L)

            clock.advanceMs(10L)
            expect(loop.runOnce()).toBe(false)
            expect(fired).toEqual(listOf("t"))

            // Refresh already-fired one-shot timer re-arms it
            t.refresh()
            expect(loop.isAlive).toBe(true)
            clock.advanceMs(10L)
            expect(loop.runOnce()).toBe(false)
            expect(fired).toEqual(listOf("t", "t"))

            // Refresh on cancelled timer does not re-arm
            val c = loop.setTimeout(0L) { fired.add("c-should-not-run") }
            c.cancel()
            c.refresh()
            expect(loop.isAlive).toBe(false)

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
            expect(fired).toEqual(listOf("t", "t", "first"))
        }

        it("dispatchCallbackInsideRunningLoopSetAutoPumpAndRemoveRefClampWork") {
            val clock = VirtualClockHook()
            val dispatcher = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = dispatcher, autoPump = false)
            val trace = mutableListOf<String>()

            // removeRef when already 0 stays 0
            expect(loop.removeRef()).toBe(0)

            // setCurrent(null) clears thread/js current loop so current() falls back to default
            val prev = KNodeEventLoop.setCurrent(null)
            try {
                expect(KNodeEventLoop.current()).toBe(KNodeEventLoop.default)
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }

            // dispatchCallback outside running loop drains nextTick/microtasks
            loop.dispatchCallback {
                trace.add("outside")
                loop.nextTick { trace.add("outside-nextTick") }
            }
            dispatcher.drainAll()
            expect(trace).toEqual(listOf("outside", "outside-nextTick"))

            // dispatchCallback while loop is running
            loop.setImmediate {
                loop.dispatchCallback { trace.add("inside") }
                dispatcher.drainAll()
                loop.stop(3)
            }
            expect(loop.run()).toBe(3)
            expect(trace).toContain("inside")

            // setAutoPumpEnabled(false) while AUTO_PUMPING with active external ref
            loop.setAutoPumpEnabled(true)
            loop.setAutoPumpEnabled(true) // idempotent when already enabled
            loop.addRef()
            expect(loop.isAutoPumping).toBe(true)
            loop.setAutoPumpEnabled(false)
            expect(loop.isAutoPumping).toBe(false)
            expect(loop.removeRef()).toBe(0)
            dispatcher.drainAll()

            // runOnce() with autoPumpEnabled=true and stop() prevents auto-pump restart
            loop.setAutoPumpEnabled(true)
            loop.withCurrent {
                loop.nextTick { loop.stop(0) }
            }
            loop.runOnce()
            expect(loop.isAutoPumping).toBe(false)
            loop.setAutoPumpEnabled(false)
        }

        it("runAsyncReleasesForegroundWhileParkedSoSynchronousRunOnceDoesNotDeadlock") {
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
            expect(loop.isRunning).toBe(false)
            loop.nextTick { trace.add("sync-nextTick") }
            expect(loop.runOnce()).toBe(true)
            expect(trace).toEqual(listOf("sync-nextTick"))

            expect(loop.removeRef()).toBe(0)
            loop.stop(0)
            // Wake the suspended runAsync() coroutine (or verify synchronous tick sees stop) without blocking.
            loop.nextTick { trace.add("after-stop") }
            expect(runAsyncResult == null || runAsyncResult?.isSuccess == true).toBe(true)
        }

        it("autoPumpDrivesPendingCallbacksNextTickMicrotasksAndTimersWithDefaultDispatcher") {
            val prev = KNodeEventLoop.setCurrent(null)
            val loop = KNodeEventLoop(autoPump = true)
            val done = CompletableDeferred<List<String>>()
            val lock = KNodePlatformLock()
            val events = mutableListOf<String>()

            try {
                loop.enqueuePendingCallback {
                    lock.withLock { events.add("pending") }
                    loop.nextTick { lock.withLock { events.add("nextTick") } }
                    loop.enqueueMicrotask { lock.withLock { events.add("microtask") } }
                    loop.setTimeout(15L) {
                        val snapshot = lock.withLock {
                            events.add("timeout")
                            events.toList()
                        }
                        done.complete(snapshot)
                    }
                }

                val observed = withTimeout(5_000L) { done.await() }
                expect(observed).toEqual(listOf("pending", "nextTick", "microtask", "timeout"))
            } finally {
                loop.setAutoPumpEnabled(false)
                loop.stop(0)
                KNodeEventLoop.setCurrent(prev)
            }
        }

        it("platformLockSupportsReentrantAcquisitionExceptionSafetyAndConcurrentContention") {
            val lock = KNodePlatformLock()
            val nested = lock.withLock {
                lock.withLock {
                    lock.withLock { 42 }
                }
            }
            expect(nested).toBe(42)

            expect {
                lock.withLock {
                    lock.withLock {
                        throw IllegalStateException("expected")
                    }
                }
            }.toThrow(IllegalStateException::class)

            var sharedCounter = 0
            coroutineScope {
                repeat(8) {
                    launch(Dispatchers.Default) {
                        repeat(250) {
                            lock.withLock {
                                sharedCounter++
                            }
                        }
                    }
                }
            }
            expect(sharedCounter).toBe(2_000)
        }

        it("platformWaitSignalSupportsStickyAndTimedWakeAndImmediateForegroundHandoff") {
            val signal = KNodePlatformWaitSignal()
            signal.awaitMillis(0L)
            val supportsBlockingWait = try {
                signal.awaitMillis(1L)
                true
            } catch (_: KNodeUnsupportedCapabilityException) {
                false
            }
            if (!supportsBlockingWait) {
                expect { signal.awaitMillis(-1L) }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            // Sticky signal returns immediately once, then resets.
            signal.signal()
            val stickyMark = TimeSource.Monotonic.markNow()
            signal.awaitMillis(-1L)
            expect(stickyMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
            signal.awaitMillis(5L)

            // Cross-dispatcher timed and indefinite wakes unblock promptly.
            coroutineScope {
                val timedDone = CompletableDeferred<Unit>()
                val timedJob = launch(Dispatchers.Default) {
                    signal.awaitMillis(5_000L)
                    timedDone.complete(Unit)
                }
                delay(15L)
                val wakeMark = TimeSource.Monotonic.markNow()
                signal.signal()
                withTimeout(2_000L) { timedDone.await() }
                expect(wakeMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
                timedJob.join()

                val indefiniteDone = CompletableDeferred<Unit>()
                val indefiniteJob = launch(Dispatchers.Default) {
                    signal.awaitMillis(-1L)
                    indefiniteDone.complete(Unit)
                }
                delay(15L)
                val indefiniteWakeMark = TimeSource.Monotonic.markNow()
                signal.signal()
                withTimeout(2_000L) { indefiniteDone.await() }
                expect(indefiniteWakeMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
                indefiniteJob.join()
            }

            // Immediate foreground handoff while auto-pump is in-flight.
            val prev = KNodeEventLoop.setCurrent(null)
            val loop = KNodeEventLoop(autoPump = true)
            try {
                val pumpEntered = CompletableDeferred<Unit>()
                val gateSignal = KNodePlatformWaitSignal()
                var ranCallback = false
                loop.enqueuePendingCallback {
                    ranCallback = true
                    pumpEntered.complete(Unit)
                    gateSignal.awaitMillis(20L)
                }
                withTimeout(2_000L) { pumpEntered.await() }
                val handoffMark = TimeSource.Monotonic.markNow()
                val exitCode = loop.run()
                expect(exitCode).toBe(0)
                expect(ranCallback).toBe(true)
                expect(handoffMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
            } finally {
                loop.setAutoPumpEnabled(false)
                loop.stop(0)
                KNodeEventLoop.setCurrent(prev)
            }
        }

        it("minHeapOrdersCancelsRefreshesTimersAndRunUntilPumpsOrTimesOut") {
            val clock = VirtualClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val fired = mutableListOf<String>()

            // Insert out-of-order deadlines and equal deadlines to exercise heap sift-up/down and FIFO tie-break
            val t30 = loop.setTimeout(30L) { fired.add("t30") }
            val t10a = loop.setTimeout(10L) { fired.add("t10a") }
            val t20 = loop.setTimeout(20L) { fired.add("t20") }
            val t10b = loop.setTimeout(10L) { fired.add("t10b") }
            val t25 = loop.setTimeout(25L) { fired.add("t25") }
            val t5 = loop.setTimeout(5L) { fired.add("t5") }

            // Cancel middle and last elements; unref earliest ref'd element while later element is ref'd
            t20.cancel()
            t5.unref()
            expect(loop.nextTimerDelayMs()).toBe(10L) // skips unref'd t5, finds t10a

            // Refresh t30 -> 40ms (siftDown) and t25 -> 2ms (siftUp)
            t30.refresh()
            clock.advanceMs(2L)
            t25.unref().refresh() // remains unref'd

            clock.advanceMs(30L)
            loop.run()
            expect(fired).toEqual(listOf("t5", "t10a", "t10b", "t25", "t30"))

            // Direct monotonic clock increases monotonically
            val m1 = knodeMonotonicNanos()
            val m2 = knodeMonotonicNanos()
            expect(m2).toBeGreaterThanOrEqual(m1)

            // runUntil already-satisfied condition returns immediately without running queued work
            var ranTick = false
            loop.nextTick { ranTick = true }
            expect(loop.runUntil(timeoutMs = 100L) { true }).toBe(true)
            expect(ranTick).toBe(false)

            // runUntil(0L) runs tick and returns false when condition remains false, true when satisfied
            expect(loop.runUntil(timeoutMs = 0L) { false }).toBe(false)
            expect(ranTick).toBe(true)

            var reached = false
            loop.nextTick { reached = true }
            expect(loop.runUntil(timeoutMs = 0L) { reached }).toBe(true)

            // runUntil with stop() exits early and returns condition()
            var stopCond = false
            loop.nextTick { loop.stop(0) }
            expect(loop.runUntil(timeoutMs = -1L) { stopCond }).toBe(false)

            // Test real-clock blocking waitSignal parking & cross-thread wake in runUntil on JVM/Native
            val realLoop = KNodeEventLoop()
            val sig = KNodePlatformWaitSignal()
            val canPark = try {
                sig.awaitMillis(1L)
                true
            } catch (_: KNodeUnsupportedCapabilityException) {
                false
            }
            if (canPark) {
                // Timeout expiry returns false
                expect(realLoop.runUntil(timeoutMs = 10L) { false }).toBe(false)

                // Cross-thread wakeup wakes parked runUntil promptly
                var wokeCondition = false
                coroutineScope {
                    val driverJob = launch(Dispatchers.Default) {
                        delay(10L)
                        realLoop.nextTick {
                            wokeCondition = true
                        }
                    }
                    expect(realLoop.runUntil(timeoutMs = 2_000L) { wokeCondition }).toBe(true)
                    driverJob.join()
                }
                // runUntil with default timeoutMs=-1L (line 498) and bounded timeoutMs > pollWaitMs (line 506)
                var rt1 = false
                realLoop.setTimeout(10L) { rt1 = true }
                expect(realLoop.runUntil { rt1 }).toBe(true)
                var rt2 = false
                realLoop.setTimeout(10L) { rt2 = true }
                expect(realLoop.runUntil(timeoutMs = 500L) { rt2 }).toBe(true)
            }
        }

        it("coversDefaultArgsAutoPumpTransitionsDispatcherFailureAndListenerDisposables") {
            val clock = VirtualClockHook()
            val disp = QueuedTestDispatcher()
            val loop = KNodeEventLoop(hook = clock, callbackDispatcher = disp, autoPump = false)

            // Default-arg setTimeout, stop, runUntil, double listener dispose, and pollWatcher remove
            var defaultFired = false
            loop.setTimeout { defaultFired = true }
            loop.runUntil { defaultFired }
            expect(defaultFired).toBe(true)

            val beforeDisp = loop.onBeforeExit { }
            beforeDisp.dispose()
            beforeDisp.dispose()
            val exitDisp = loop.onExit { }
            exitDisp.dispose()
            exitDisp.dispose()

            loop.stop()

            // setAutoPumpEnabled(true) when work already exists while idle (lines 200-202, 216)
            var t1Fired = false
            loop.setTimeout(0L) { t1Fired = true }
            loop.setAutoPumpEnabled(true)
            disp.drainAll()
            expect(t1Fired).toBe(true)
            expect(loop.isAutoPumping).toBe(false)

            // stop() during runOnce with future timer leaves runner IDLE with autoPumpEnabled=true;
            // calling setAutoPumpEnabled(true) again hits lines 191-195
            var t2Fired = false
            loop.nextTick { loop.stop(0) }
            loop.setTimeout(50L) { t2Fired = true }
            loop.runOnce()
            expect(loop.isAutoPumping).toBe(false)
            clock.advanceMs(50L)
            loop.setAutoPumpEnabled(true)
            disp.drainAll()
            expect(t2Fired).toBe(true)

            // Changing callbackDispatcher while idle with future work launches pump (lines 152-153, 158)
            var t3Fired = false
            val disp2 = QueuedTestDispatcher()
            loop.nextTick { loop.stop(0) }
            loop.setTimeout(50L) { t3Fired = true }
            loop.runOnce()
            clock.advanceMs(50L)
            loop.callbackDispatcher = disp2
            disp2.drainAll()
            expect(t3Fired).toBe(true)

            // runOnce() without stop(0) while autoPump=true & work remains restarts auto-pump (lines 889-891, 896)
            var t4Fired = false
            loop.setTimeout(50L) { t4Fired = true }
            // Wait until runOnce returns (it launches pump onto disp2 immediately)
            loop.runOnce()
            clock.advanceMs(50L)
            disp2.drainAll()
            expect(t4Fired).toBe(true)

            // Cancelling timer before queued auto-pump runs hits canRunTick=false (lines 696-698)
            val disp3 = QueuedTestDispatcher()
            val cancelLoop = KNodeEventLoop(hook = clock, callbackDispatcher = disp3, autoPump = true)
            val cancelledTimer = cancelLoop.setTimeout(50L) { }
            expect(cancelLoop.isAutoPumping).toBe(true)
            cancelledTimer.cancel()
            disp3.drainAll()
            expect(cancelLoop.isAutoPumping).toBe(false)

            // Dispatcher throwing synchronously during launchAutoPump (with & without uncaughtExceptionHandler)
            val throwingDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    throw IllegalStateException("dispatch-rejected")
                }
            }
            val caughtDispatchErrs = mutableListOf<Throwable>()
            val errLoop = KNodeEventLoop(hook = clock, callbackDispatcher = throwingDispatcher, autoPump = false)
            errLoop.uncaughtExceptionHandler = { caughtDispatchErrs.add(it) }
            errLoop.setTimeout(0L) { }
            errLoop.setAutoPumpEnabled(true)
            expect(caughtDispatchErrs.isNotEmpty()).toBe(true)
            expect(
                caughtDispatchErrs.all { err ->
                    err.message?.contains("dispatch-rejected") == true ||
                        err.cause?.message == "dispatch-rejected"
                }
            ).toBe(true)

            val rethrowLoop = KNodeEventLoop(hook = clock, callbackDispatcher = throwingDispatcher, autoPump = false)
            rethrowLoop.setTimeout(0L) { }
            expect { rethrowLoop.setAutoPumpEnabled(true) }.toThrow("dispatch-rejected")
        }

        it("supportsReentrantRunUntilInsideRunOnceRunAndOuterRunUntilWithoutDeadlock") {
            val loop = KNodeEventLoop()
            var runOnceInnerDone = false
            var runOnceOuterPhaseBefore: KNodeEventLoopPhase? = null
            var runOnceOuterPhaseAfter: KNodeEventLoopPhase? = null
            var runOnceResult = false
            loop.enqueuePendingCallback {
                runOnceOuterPhaseBefore = loop.currentPhase
                loop.setTimeout(5L) { runOnceInnerDone = true }
                runOnceResult = loop.runUntil(2_000L) { runOnceInnerDone }
                runOnceOuterPhaseAfter = loop.currentPhase
            }
            loop.runOnce()
            expect(runOnceResult).toBe(true)
            expect(runOnceInnerDone).toBe(true)
            expect(runOnceOuterPhaseBefore).toBe(KNodeEventLoopPhase.PENDING_CALLBACKS)
            expect(runOnceOuterPhaseAfter).toBe(KNodeEventLoopPhase.PENDING_CALLBACKS)

            var runInnerDone = false
            var runOuterDone = false
            loop.setTimeout(1L) {
                loop.enqueuePendingCallback { runInnerDone = true }
                expect(loop.runUntil(2_000L) { runInnerDone }).toBe(true)
                runOuterDone = true
            }
            loop.run()
            expect(runInnerDone).toBe(true)
            expect(runOuterDone).toBe(true)

            var outerCond = false
            var nestedTimeoutResult = true
            var nestedResolvedResult = false
            loop.setTimeout(1L) {
                var resolved = false
                loop.nextTick { resolved = true }
                nestedResolvedResult = loop.runUntil(2_000L) { resolved }
                nestedTimeoutResult = loop.runUntil(20L) { false }
                outerCond = true
            }
            expect(loop.runUntil(2_000L) { outerCond }).toBe(true)
            expect(nestedResolvedResult).toBe(true)
            expect(nestedTimeoutResult).toBe(false)
        }
    }
}
