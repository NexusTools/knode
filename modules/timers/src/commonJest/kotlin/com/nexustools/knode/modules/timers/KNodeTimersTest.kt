package com.nexustools.knode.modules.timers

import com.nexustools.knode.KNode
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext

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

@JestSuite("KNodeTimers")
val knodeTimersSuite = jestSuite("KNodeTimers") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    it("timeout, interval, immediate, and clear work on event loop") {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val events = mutableListOf<String>()

        loop.withCurrent {
            KNodeTimers.setImmediate { events.add("imm") }
            val cancelledImm = KNodeTimers.setImmediate { events.add("cancelled-imm") }
            KNodeTimers.clearImmediate(cancelledImm)

            val cancelled = KNodeTimers.setTimeout(5) { events.add("cancelled") }
            KNodeTimers.clearTimeout(cancelled)

            var count = 0
            lateinit var intervalHandle: KNodeTimerHandle
            intervalHandle = KNodeTimers.setInterval(10) {
                count++
                events.add("tick-$count")
                if (count >= 2) {
                    KNodeTimers.clearInterval(intervalHandle)
                }
            }
        }

        loop.runOnce()
        expect(events).toEqual(listOf("imm"))

        clock.advanceMs(10)
        loop.runOnce()
        expect(events).toEqual(listOf("imm", "tick-1"))

        clock.advanceMs(10)
        loop.run()
        expect(events).toEqual(listOf("imm", "tick-1", "tick-2"))
    }

    it("timers promises support values, AbortSignal, and scheduler wait/yield") {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        var resolvedVal: String? = null
        var immediateVal: String? = null
        var waited = false
        var yielded = false
        var abortReason: Throwable? = null
        var preAbortedTimeoutErr: Throwable? = null
        var preAbortedImmediateErr: Throwable? = null
        var liveAbortedImmediateErr: Throwable? = null

        val preAborted = KNodeAbortController().apply { abort(KNodeAbortError("pre-aborted")) }
        val controller = KNodeAbortController()
        val immController = KNodeAbortController()
        loop.withCurrent {
            KNodeTimers.promises.setTimeout(5, "done", KNodeTimersPromiseOptions(ref = false), eventLoop = loop).then {
                resolvedVal = it
            }
            KNodeTimers.promises.setImmediate("imm-done", KNodeTimersPromiseOptions(ref = false), eventLoop = loop).then {
                immediateVal = it
            }
            KNodeTimers.promises.scheduler.wait(5, eventLoop = loop).then {
                waited = true
            }
            KNodeTimers.promises.scheduler.yield(eventLoop = loop).then {
                yielded = true
            }
            KNodeTimers.setTimeoutPromise(50, signal = controller.signal).catchError { err ->
                abortReason = err
            }
            KNodeTimers.setTimeoutPromise(50, signal = preAborted.signal).catchError { err ->
                preAbortedTimeoutErr = err
            }
            KNodeTimers.setImmediatePromise(signal = preAborted.signal).catchError { err ->
                preAbortedImmediateErr = err
            }
            KNodeTimers.setImmediatePromise(signal = immController.signal).catchError { err ->
                liveAbortedImmediateErr = err
            }
            controller.abort(KNodeAbortError("cancelled"))
            immController.abort(KNodeAbortError("imm-cancelled"))
        }

        clock.advanceMs(10)
        loop.run()

        expect(resolvedVal).toBe("done")
        expect(immediateVal).toBe("imm-done")
        expect(waited).toBe(true)
        expect(yielded).toBe(true)
        expect(abortReason).toBeInstanceOf(KNodeAbortError::class)
        expect(preAbortedTimeoutErr).toBeInstanceOf(KNodeAbortError::class)
        expect(preAbortedImmediateErr).toBeInstanceOf(KNodeAbortError::class)
        expect(liveAbortedImmediateErr).toBeInstanceOf(KNodeAbortError::class)

        KNodeModuleRegistry.registerProvider(KNodeTimersModuleProvider)
        expect(KNode.timers).toBe(KNodeTimers)
        expect(KNode.require(KNodeModuleId.TIMERS.specifier)).toBe(KNodeTimers)
    }

    it("KNodeTimersInterval supports buffered ticks, next/close, asFlow, and AbortSignal") {
        val clock = ManualClockHook()
        val loop = KNodeEventLoop(hook = clock)
        val interval = KNodeTimersPromises.setInterval(10, "tick", KNodeTimersPromiseOptions(ref = false), loop)

        // Trigger two buffered ticks before calling next()
        clock.advanceMs(10)
        loop.runOnce()
        clock.advanceMs(10)
        loop.runOnce()

        var step1: KNodeTimersIntervalResult<String>? = null
        var step2: KNodeTimersIntervalResult<String>? = null
        var step3AfterClose: KNodeTimersIntervalResult<String>? = null
        loop.withCurrent {
            interval.next().then { step1 = it }
            interval.next().then { step2 = it }
            val waitingNext = interval.next().then { step3AfterClose = it }
            interval.close()
            waitingNext
        }
        loop.run()

        expect(step1?.done).toBe(false)
        expect(step1?.value).toBe("tick")
        expect(step2?.done).toBe(false)
        expect(step3AfterClose?.done).toBe(true)
        expect(interval.isDisposed).toBe(true)

        // Pre-aborted interval rejects next()
        val preCtrl = KNodeAbortController().apply { abort(KNodeAbortError("interval-pre-abort")) }
        val preInterval = KNodeTimersPromises.setInterval(10, preCtrl.signal.let { KNodeTimersPromiseOptions(signal = it) }, loop)
        var preErr: Throwable? = null
        loop.withCurrent {
            preInterval.next().catchError { preErr = it; KNodeTimersIntervalResult(null, true) }
        }
        loop.run()
        expect(preErr).toBeInstanceOf(KNodeAbortError::class)

        // Live abort cancels waiting next()
        val liveCtrl = KNodeAbortController()
        val liveInterval = KNodeTimersPromises.setInterval(10, "v", KNodeTimersPromiseOptions(signal = liveCtrl.signal), loop)
        var liveErr: Throwable? = null
        loop.withCurrent {
            liveInterval.next().catchError { liveErr = it; KNodeTimersIntervalResult(null, true) }
            liveCtrl.abort(KNodeAbortError("interval-live-abort"))
        }
        loop.run()
        expect(liveErr).toBeInstanceOf(KNodeAbortError::class)

        // Closing with pending waiter still disposes AbortSignal listener
        val closeCtrl = KNodeAbortController()
        val closeWithWaiterInterval = KNodeTimersPromises.setInterval(
            10,
            "v",
            KNodeTimersPromiseOptions(ref = false, signal = closeCtrl.signal),
            loop
        )
        var closeStep: KNodeTimersIntervalResult<String>? = null
        var closeNextErr: Throwable? = null
        loop.withCurrent {
            closeWithWaiterInterval.next()
                .then { closeStep = it }
                .catchError { closeNextErr = it; KNodeTimersIntervalResult(null, true) }
            closeWithWaiterInterval.close()
        }
        loop.run()
        expect(closeStep?.done).toBe(true)
        expect(closeNextErr).toBeNull()
        closeCtrl.abort(KNodeAbortError("after-close-abort"))
        loop.withCurrent {
            var postCloseStep: KNodeTimersIntervalResult<String>? = null
            closeWithWaiterInterval.next().then { postCloseStep = it }
            loop.run()
            expect(postCloseStep?.done).toBe(true)
        }

        // asFlow collects on auto-pumped default loop
        val collected = withTimeout(10_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val flowInterval = KNodeTimersPromises.setInterval(5L, "item", eventLoop = KNodeEventLoop.default)
                    flowInterval.asFlow().take(3).toList()
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }
        expect(collected).toEqual(listOf("item", "item", "item"))
    }

    it("promises.setTimeout(15).await() resolves cleanly on KNodeEventLoop.default without manual loop.run()") {
        val (unitRes, valueRes) = withTimeout(10_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val unitOutcome = KNodeTimers.promises.setTimeout(15).await()
                    val valOutcome = KNodeTimers.promises.setTimeout(15, "auto-pumped").await()
                    unitOutcome to valOutcome
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }

        expect(unitRes).toBe(Unit)
        expect(valueRes).toBe("auto-pumped")
    }
}
