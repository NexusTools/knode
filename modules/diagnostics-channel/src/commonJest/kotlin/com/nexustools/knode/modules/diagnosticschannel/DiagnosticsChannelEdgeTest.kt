package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("DiagnosticsChannelEdge")
val diagnosticsChannelEdgeSuite = jestSuite("DiagnosticsChannelEdge") {
    describe("TracingChannel and DiagnosticsChannelModuleProvider") {
        it("exercises TracingChannel fast-path, sync error, promise sync/async failure, and disposal") {
            expect(KNodeDiagnosticsChannelModuleProvider.moduleId).toBe(KNodeModuleId.DIAGNOSTICS_CHANNEL)
            expect(KNodeDiagnosticsChannelModuleProvider.create()).toBe(KNodeDiagnosticsChannelApi)

            val tc = TracingChannel("edge.trace")
            expect(tc.hasSubscribers).toBe(false)
            expect(tc.traceSync({ 7 }, mutableMapOf())).toBe(7)
            expect(tc.tracePromise({ KNodePromise.resolve(9) }, mutableMapOf()).await()).toBe(9)

            val events = mutableListOf<String>()
            val disp = tc.subscribe(
                onStart = { events.add("start") },
                onEnd = { events.add("end") },
                onAsyncStart = { events.add("asyncStart") },
                onAsyncEnd = { events.add("asyncEnd") },
                onError = { events.add("error:${(it["error"] as? Throwable)?.message}") }
            )
            expect(tc.hasSubscribers).toBe(true)

            expect {
                tc.traceSync({ throw IllegalStateException("sync-err") }, mutableMapOf())
            }.toThrow(IllegalStateException::class)

            expect {
                tc.tracePromise<Int>({ throw IllegalStateException("promise-fn-err") }, mutableMapOf())
            }.toThrow(IllegalStateException::class)

            expect.suspending {
                tc.tracePromise({ KNodePromise.reject<Int>(IllegalStateException("async-err")) }, mutableMapOf()).await()
            }.rejects.toThrow()

            disp.dispose()
            disp.dispose()
            expect(disp.isDisposed).toBe(true)
            expect(tc.hasSubscribers).toBe(false)
            expect(events).toContain("error:sync-err")
            expect(events).toContain("error:promise-fn-err")
            expect(events).toContain("error:async-err")
        }
    }
}
