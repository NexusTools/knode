package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("DiagnosticsChannelConformance")
val diagnosticsChannelConformanceSpec = jestSuite("DiagnosticsChannelConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:diagnostics_channel edge cases mirrored from test-diagnostics-channel-*.js") {
        it("tracks channel subscribers, publishes messages, and unsubscribes cleanly") {
            val dc = KNode.diagnosticsChannel
            expect(KNode.require(KNodeModuleId.DIAGNOSTICS_CHANNEL.specifier)).toBe(dc)

            val chName = "knode:conf:ch"
            val ch = dc.channel(chName)
            expect(ch.name).toBe(chName)
            expect(ch.hasSubscribers).toBe(false)
            expect(dc.hasSubscribers(chName)).toBe(false)

            val seen = mutableListOf<Pair<Any?, String>>()
            val disp = ch.subscribe { msg, name -> seen.add(msg to name) }
            expect(ch.hasSubscribers).toBe(true)
            expect(dc.hasSubscribers(chName)).toBe(true)

            ch.publish(mapOf("id" to 101))
            expect(seen).toHaveLength(1)
            expect(seen[0].second).toBe(chName)

            disp.dispose()
            expect(ch.hasSubscribers).toBe(false)
            ch.publish("after-dispose")
            expect(seen).toHaveLength(1)
        }

        it("traces sync, throwing, and promise operations via tracingChannel") {
            val tc = KNode.diagnosticsChannel.tracingChannel("knode.conf.trace")
            val events = mutableListOf<String>()
            val sub = tc.subscribe(
                onStart = { ctx -> events.add("start:${ctx["op"]}") },
                onEnd = { ctx -> events.add("end:${ctx["result"] ?: "err"}") },
                onAsyncStart = { ctx -> events.add("asyncStart:${ctx["result"]}") },
                onAsyncEnd = { ctx -> events.add("asyncEnd:${ctx["result"]}") },
                onError = { ctx -> events.add("error:${(ctx["error"] as? Throwable)?.message}") }
            )

            try {
                val syncVal = tc.traceSync({ 21 * 2 }, linkedMapOf("op" to "mul"))
                expect(syncVal).toBe(42)

                expect {
                    tc.traceSync({ error("boom-sync") }, linkedMapOf("op" to "fail"))
                }.toThrow("boom-sync")

                val asyncRes = ConformanceLoopHelper.awaitPromise { loop ->
                    tc.tracePromise({ KNodePromise.resolve(88, loop) }, linkedMapOf("op" to "promise"))
                }
                expect(asyncRes).toBe(88)

                expect(events).toContain("start:mul")
                expect(events).toContain("end:42")
                expect(events).toContain("error:boom-sync")
                expect(events).toContain("asyncStart:88")
                expect(events).toContain("asyncEnd:88")
            } finally {
                sub.dispose()
            }
        }
    }
}
