package com.nexustools.knode.js

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop

@JestSuite("KNodeJsScopedLoopTimers")
val knodeJsScopedLoopTimersSuite = jestSuite("KNodeJsScopedLoopTimers") {
    describe("KNodeJsScopedLoopTimers") {
        it("routesSystemTimersThroughScopedEventLoop") {
            val scopedLoop = KNodeEventLoop()
            val scopedEvents = mutableListOf<String>()
            scopedLoop.withCurrent {
                val immScoped = setImmediate { scopedEvents.add("scoped-imm") }
                expect(immScoped.isCancelled).toBe(false)
                val cancelledImm = setImmediate { scopedEvents.add("scoped-cancelled-imm") }
                clearImmediate(cancelledImm)
                setTimeout(1L) {
                    scopedEvents.add("scoped-timeout")
                }
            }
            scopedLoop.run()
            expect(scopedEvents.contains("scoped-cancelled-imm")).toBe(false)
            expect(scopedEvents.contains("scoped-imm")).toBe(true)
            expect(scopedEvents.contains("scoped-timeout")).toBe(true)
        }
    }
}
