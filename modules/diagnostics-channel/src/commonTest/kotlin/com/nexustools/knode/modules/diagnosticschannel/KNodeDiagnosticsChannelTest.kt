package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.KNode
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeDiagnosticsChannelTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun channelPublishSubscribeAndUnsubscribeWork() {
        val received = mutableListOf<Pair<Any?, String>>()
        val handler: (Any?, String) -> Unit = { msg, name -> received.add(msg to name) }
        val ch = KNodeDiagnosticsChannelApi.channel("http:request")
        assertFalse(KNodeDiagnosticsChannelApi.hasSubscribers("http:request"))

        val disp = KNodeDiagnosticsChannelApi.subscribe("http:request", handler)
        assertTrue(KNodeDiagnosticsChannelApi.hasSubscribers("http:request"))
        ch.publish(mapOf("method" to "GET"))
        assertEquals(1, received.size)
        assertEquals("http:request", received[0].second)

        assertTrue(KNodeDiagnosticsChannelApi.unsubscribe("http:request", handler))
        assertFalse(KNodeDiagnosticsChannelApi.hasSubscribers("http:request"))
        disp.dispose()

        KNodeModuleRegistry.registerProvider(KNodeDiagnosticsChannelModuleProvider)
        assertSame(KNodeDiagnosticsChannelApi, KNode.diagnosticsChannel)
        assertSame(KNodeDiagnosticsChannelApi, KNode.require(KNodeModuleId.DIAGNOSTICS_CHANNEL.specifier))
    }

    @Test
    fun tracingChannelTracesSyncAndPromiseExecutions() {
        val tc = KNodeDiagnosticsChannelApi.tracingChannel("db.query")
        val traceLog = mutableListOf<String>()
        val sub = tc.subscribe(
            onStart = { ctx -> traceLog.add("start:${ctx["sql"]}") },
            onEnd = { ctx -> traceLog.add("end:${ctx["result"] ?: ctx["error"]?.let { "err" }}") },
            onAsyncStart = { ctx -> traceLog.add("asyncStart:${ctx["result"]}") },
            onAsyncEnd = { ctx -> traceLog.add("asyncEnd:${ctx["result"]}") },
            onError = { ctx -> traceLog.add("error:${(ctx["error"] as? Throwable)?.message}") }
        )

        try {
            val res = tc.traceSync({ 42 }, linkedMapOf("sql" to "SELECT 1"))
            assertEquals(42, res)

            assertFailsWith<IllegalStateException> {
                tc.traceSync({ error("db down") }, linkedMapOf("sql" to "SELECT 2"))
            }

            val loop = KNodeEventLoop()
            var asyncVal = 0
            loop.withCurrent {
                tc.tracePromise({ KNodePromise.resolve(99, loop) }, linkedMapOf("sql" to "SELECT 3"))
                    .then { asyncVal = it }
            }
            loop.run()
            assertEquals(99, asyncVal)

            assertTrue(traceLog.contains("start:SELECT 1"))
            assertTrue(traceLog.contains("end:42"))
            assertTrue(traceLog.contains("error:db down"))
            assertTrue(traceLog.contains("asyncStart:99"))
            assertTrue(traceLog.contains("asyncEnd:99"))
        } finally {
            sub.dispose()
        }
    }
}
