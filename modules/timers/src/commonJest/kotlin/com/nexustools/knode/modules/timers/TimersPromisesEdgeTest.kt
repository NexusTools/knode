package com.nexustools.knode.modules.timers

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch

@JestSuite("TimersPromisesEdge")
val timersPromisesEdgeSuite = jestSuite("TimersPromisesEdge") {
    describe("KNodeTimersPromises, KNodeTimersInterval, KNodeTimersScheduler, and Provider") {
        it("covers setImmediate, pre-aborted/active-aborted signals, ref=false, interval flow, and scheduler") {
            expect(KNodeTimersModuleProvider.moduleId).toBe(KNodeModuleId.TIMERS)
            expect(KNodeTimersModuleProvider.create()).toBe(KNodeTimers)

            val loop = KNodeEventLoop()
            val preAborted = KNodeAbortController()
            preAborted.abort(KNodeAbortError("pre"))
            var preTimeoutRejected = false
            var preImmRejected = false
            var preIntRejected = false
            var immVal: String? = null
            var yieldDone = false
            var unitTimeoutDone = false
            var immAborted = false

            loop.withCurrent {
                KNodeTimersPromises.setTimeout(10, "x", KNodeTimersPromiseOptions(signal = preAborted.signal), loop)
                    .catchError { preTimeoutRejected = it is KNodeAbortError; "rejected" }
                KNodeTimersPromises.setImmediate("x", KNodeTimersPromiseOptions(signal = preAborted.signal), loop)
                    .catchError { preImmRejected = it is KNodeAbortError; "rejected" }
                val preInt = KNodeTimersPromises.setInterval(5, "v", KNodeTimersPromiseOptions(signal = preAborted.signal), loop)
                expect(preInt.isDisposed).toBe(true)
                preInt.next().catchError { preIntRejected = it is KNodeAbortError; KNodeTimersIntervalResult(null, true) }

                // ref=false does not keep loop alive; Unit setTimeout resolves cleanly
                val unrefLoop = KNodeEventLoop()
                var unreffedRan = false
                KNodeTimersPromises.setTimeout(5_000, "unreffed", KNodeTimersPromiseOptions(ref = false), unrefLoop)
                    .then { unreffedRan = true }
                unrefLoop.run()
                expect(unreffedRan).toBe(false)

                KNodeTimersPromises.setImmediate("imm-ok", KNodeTimersPromiseOptions(ref = false), loop).then { immVal = it }
                KNodeTimersPromises.scheduler.yield(loop).then { yieldDone = true }
                KNodeTimersPromises.setTimeout(1, KNodeTimersPromiseOptions(), loop).then { unitTimeoutDone = true }

                // Active abort on setImmediate
                val activeImmCtl = KNodeAbortController()
                KNodeTimersPromises.setImmediate(KNodeTimersPromiseOptions(signal = activeImmCtl.signal), loop).catchError {
                    immAborted = it is KNodeAbortError
                }
                activeImmCtl.abort(KNodeAbortError("imm-abort"))
            }
            loop.runAsync()
            expect(preTimeoutRejected).toBe(true)
            expect(preImmRejected).toBe(true)
            expect(preIntRejected).toBe(true)
            expect(immVal).toBe("imm-ok")
            expect(yieldDone).toBe(true)
            expect(unitTimeoutDone).toBe(true)
            expect(immAborted).toBe(true)

            // KNodeTimersInterval asFlow().take(2) + dispose() + closed next()
            val intervalLoop = KNodeEventLoop()
            val interval = KNodeTimersPromises.setInterval(1, "tick", KNodeTimersPromiseOptions(), intervalLoop)
            val flowValues = coroutineScope {
                val pump = launch { intervalLoop.runAsync() }
                try {
                    interval.asFlow().take(2).toList()
                } finally {
                    interval.dispose()
                    intervalLoop.stop()
                    pump.cancel()
                }
            }
            expect(flowValues).toEqual(listOf("tick", "tick"))
            expect(interval.isDisposed).toBe(true)
            expect(interval.next().await().done).toBe(true)
        }
    }
}
