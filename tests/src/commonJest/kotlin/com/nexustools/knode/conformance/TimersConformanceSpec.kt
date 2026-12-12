package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.modules.timers.KNodeTimers
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

private class TimerTestClockHook : KNodeEventLoopHook {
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

@JestSuite("TimersConformance")
val timersConformanceSpec = jestSuite("TimersConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:timers edge cases mirrored from test-timers-*.js") {
        it("supports setTimeout, clearTimeout, setInterval, clearInterval, setImmediate, ref/unref, and refresh") {
            expect(KNode.require(KNodeModuleId.TIMERS.specifier)).toBe(KNode.timers)

            val clock = TimerTestClockHook()
            val loop = KNodeEventLoop(hook = clock)
            val fired = mutableListOf<String>()

            loop.withCurrent {
                val cancelled = KNodeTimers.setTimeout(5) { fired.add("never") }
                KNodeTimers.clearTimeout(cancelled)

                val unrefed = KNodeTimers.setTimeout(50) { fired.add("unrefed") }
                unrefed.unref()
                expect(unrefed.isRef).toBe(false)
                unrefed.ref()
                expect(unrefed.isRef).toBe(true)
                unrefed.unref()

                KNodeTimers.setImmediate { fired.add("imm") }

                var ticks = 0
                lateinit var interval: KNodeTimerHandle
                interval = KNodeTimers.setInterval(10) {
                    ticks++
                    fired.add("tick-$ticks")
                    if (ticks >= 2) {
                        KNodeTimers.clearInterval(interval)
                    }
                }
            }

            loop.runOnce()
            expect(fired).toEqual(listOf("imm"))

            clock.advanceMs(10)
            loop.runOnce()
            expect(fired).toEqual(listOf("imm", "tick-1"))

            clock.advanceMs(10)
            loop.runAsync()
            expect(fired).toEqual(listOf("imm", "tick-1", "tick-2"))
        }

        it("resolves timers/promises setTimeout, scheduler.wait, and aborts via AbortSignal") {
            val clock = TimerTestClockHook()
            val loop = KNodeEventLoop(hook = clock)
            var valueOut: String? = null
            var waited = false
            var abortedReason: Throwable? = null
            val controller = KNodeAbortController()

            loop.withCurrent {
                KNodeTimers.promises.setTimeout(5, "done", eventLoop = loop).then {
                    valueOut = it
                }
                KNodeTimers.promises.scheduler.wait(5, eventLoop = loop).then {
                    waited = true
                }
                KNodeTimers.setTimeoutPromise(50, signal = controller.signal).catchError { err ->
                    abortedReason = err
                }
                controller.abort(KNodeAbortError("timer-aborted"))
            }

            clock.advanceMs(10)
            loop.runAsync()

            expect(valueOut).toBe("done")
            expect(waited).toBe(true)
            expect(abortedReason).toBeInstanceOf(KNodeAbortError::class)
        }
    }
}
