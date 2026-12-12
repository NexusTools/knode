package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeDiagnosticsChannel")
val knodeDiagnosticsChannelSuite = jestSuite("KNodeDiagnosticsChannel") {
    describe("KNodeDiagnosticsChannel") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("channelPublishSubscribeAndUnsubscribeWork") {
            val received = mutableListOf<Pair<Any?, String>>()
            val handler: (Any?, String) -> Unit = { msg, name -> received.add(msg to name) }
            val ch = KNodeDiagnosticsChannelApi.channel("http:request")
            expect(KNodeDiagnosticsChannelApi.channel("http:request")).toBe(ch)
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("http:request")).toBe(false)
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("unregistered:channel")).toBe(false)
            expect(KNodeDiagnosticsChannelApi.unsubscribe("unregistered:channel", handler)).toBe(false)

            // Publishing with zero subscribers is a clean no-op
            ch.publish("ignored")
            expect(received.size).toBe(0)

            val disp = KNodeDiagnosticsChannelApi.subscribe("http:request", handler)
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("http:request")).toBe(true)
            ch.publish(mapOf("method" to "GET"))
            expect(received.size).toBe(1)
            expect(received[0].second).toBe("http:request")

            expect(KNodeDiagnosticsChannelApi.unsubscribe("http:request", handler)).toBe(true)
            expect(KNodeDiagnosticsChannelApi.unsubscribe("http:request", handler)).toBe(false)
            expect(KNodeDiagnosticsChannelApi.hasSubscribers("http:request")).toBe(false)
            disp.dispose()
            expect(disp.isDisposed).toBe(true)

            // Dispose removes subscription directly
            val disp2 = ch.subscribe(handler)
            expect(ch.hasSubscribers).toBe(true)
            disp2.dispose()
            disp2.dispose() // idempotent
            expect(ch.hasSubscribers).toBe(false)

            KNodeModuleRegistry.registerProvider(KNodeDiagnosticsChannelModuleProvider)
            expect(KNode.diagnosticsChannel).toBe(KNodeDiagnosticsChannelApi)
            expect(KNode.require(KNodeModuleId.DIAGNOSTICS_CHANNEL.specifier)).toBe(KNodeDiagnosticsChannelApi)
        }

        it("tracingChannelTracesSyncAndPromiseExecutionsIncludingErrors") {
            val tc = KNodeDiagnosticsChannelApi.tracingChannel("db.query") as TracingChannel
            expect(tc.hasSubscribers).toBe(false)
            // Fast path when no subscribers
            expect(tc.traceSync({ 7 }, linkedMapOf("sql" to "FAST"))).toBe(7)

            val traceLog = mutableListOf<String>()
            val sub = tc.subscribe(
                onStart = { ctx -> traceLog.add("start:${ctx["sql"]}") },
                onEnd = { ctx -> traceLog.add("end:${ctx["result"] ?: ctx["error"]?.let { "err" }}") },
                onAsyncStart = { ctx -> traceLog.add("asyncStart:${ctx["result"] ?: "err"}") },
                onAsyncEnd = { ctx -> traceLog.add("asyncEnd:${ctx["result"] ?: "err"}") },
                onError = { ctx -> traceLog.add("error:${(ctx["error"] as? Throwable)?.message}") }
            )
            expect(tc.hasSubscribers).toBe(true)

            try {
                val res = tc.traceSync({ 42 }, linkedMapOf("sql" to "SELECT 1"))
                expect(res).toBe(42)

                expect {
                    tc.traceSync({ error("db down") }, linkedMapOf("sql" to "SELECT 2"))
                }.toThrow(IllegalStateException::class)

                // Synchronous throw inside tracePromise factory
                expect {
                    tc.tracePromise<Int>({ throw IllegalArgumentException("sync-fn-err") }, linkedMapOf("sql" to "SYNC_THROW"))
                }.toThrow(IllegalArgumentException::class)

                val loop = KNodeEventLoop()
                var asyncVal = 0
                var rejectedMsg: String? = null
                loop.withCurrent {
                    tc.tracePromise({ KNodePromise.resolve(99, loop) }, linkedMapOf("sql" to "SELECT 3"))
                        .then { asyncVal = it }
                    tc.tracePromise({ KNodePromise.reject<Int>(IllegalStateException("async-fail"), loop) }, linkedMapOf("sql" to "SELECT 4"))
                        .catchError { err -> rejectedMsg = err.message; 0 }
                }
                loop.run()
                expect(asyncVal).toBe(99)
                expect(rejectedMsg).toBe("async-fail")

                expect(traceLog).toContain("start:SELECT 1")
                expect(traceLog).toContain("end:42")
                expect(traceLog).toContain("error:db down")
                expect(traceLog).toContain("error:sync-fn-err")
                expect(traceLog).toContain("asyncStart:99")
                expect(traceLog).toContain("asyncEnd:99")
                expect(traceLog).toContain("error:async-fail")
            } finally {
                sub.dispose()
                sub.dispose() // idempotent
                expect(tc.hasSubscribers).toBe(false)
            }
        }
    }
}
